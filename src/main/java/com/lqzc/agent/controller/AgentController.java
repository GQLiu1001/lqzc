package com.lqzc.agent.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lqzc.agent.core.AgentRunner;
import com.lqzc.agent.memory.AgentMemoryStore;
import com.lqzc.agent.model.AgentContext;
import com.lqzc.agent.model.AgentEvent;
import com.lqzc.agent.model.AgentMessage;
import com.lqzc.agent.model.AgentRole;
import com.lqzc.agent.model.AgentRunTrace;
import com.lqzc.agent.tool.AgentToolRegistry;
import com.lqzc.common.Result;
import com.lqzc.utils.UserContextHolder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 原生 Java 21 统一 Agent HTTP / SSE 入口。
 * <p>
 * 路由层实现第一道安全边界隔离：
 * <ul>
 *   <li>{@code /mall/agent/**} 由 {@code MallInterceptor} 鉴权，强制绑定 {@link AgentRole#MALL_CUSTOMER}
 *       与 {@code UserContextHolder.getCustomerId()}；</li>
 *   <li>{@code /agent/**} 由 {@code ConsulInterceptor} 鉴权，强制绑定 {@link AgentRole#ADMIN_OPERATOR}
 *       与 {@code UserContextHolder.getUserId()}。</li>
 * </ul>
 * 两个入口共享同一套 {@link AgentRunner} 内核，没有任何身份参数从请求体读取。
 */
@Slf4j
@Tag(name = "Java 原生统一 Agent 接口")
@RestController
@ConditionalOnProperty(prefix = "lqzc.agent", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentController {

    private final AgentRunner agentRunner;
    private final AgentMemoryStore memoryStore;
    private final AgentToolRegistry toolRegistry;
    /** Java 21 虚拟线程专用于长连接 SSE 调度，避免与 FlexPool 工具并行线程池相互阻塞导致饥饿死锁 */
    private final ExecutorService sseExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final ObjectMapper objectMapper;

    public AgentController(
            AgentRunner agentRunner,
            AgentMemoryStore memoryStore,
            AgentToolRegistry toolRegistry,
            ObjectMapper objectMapper
    ) {
        this.agentRunner = agentRunner;
        this.memoryStore = memoryStore;
        this.toolRegistry = toolRegistry;
        this.objectMapper = objectMapper;
    }

    // ==================== C 端商城客服入口（MallInterceptor 鉴权） ====================

    @Operation(summary = "商城客服 Agent 流式对话（SSE）")
    @PostMapping(value = "/mall/agent/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter mallChatStream(@RequestBody ChatReq req) {
        AgentContext ctx = buildCustomerContext(req.getSessionId());
        return streamRun(req.getMessage(), ctx);
    }

    @Operation(summary = "商城客服 Agent 审批决策恢复（SSE）")
    @PostMapping(value = "/mall/agent/approvals/{approvalId}/decision", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter mallApprovalDecision(@PathVariable String approvalId, @RequestBody ApprovalDecisionReq req) {
        AgentContext ctx = buildCustomerContext(req.getSessionId());
        return streamResume(approvalId, req.isApproved(), req.getComment(), ctx);
    }

    @Operation(summary = "商城客服 Agent 历史消息")
    @GetMapping("/mall/agent/sessions/{sessionId}/messages")
    public Result<List<AgentMessage>> mallSessionMessages(@PathVariable String sessionId) {
        Long customerId = UserContextHolder.getCustomerId();
        return Result.success(memoryStore.getHistory(AgentRole.MALL_CUSTOMER, customerId, sessionId));
    }

    // ==================== B 端管理台 / 店员入口（ConsulInterceptor 鉴权） ====================

    @Operation(summary = "后台管理 Agent 流式对话（SSE）")
    @PostMapping(value = "/agent/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter adminChatStream(@RequestBody ChatReq req) {
        AgentContext ctx = buildAdminContext(req.getSessionId());
        return streamRun(req.getMessage(), ctx);
    }

    @Operation(summary = "后台管理 Agent 审批决策恢复（SSE）")
    @PostMapping(value = "/agent/approvals/{approvalId}/decision", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter adminApprovalDecision(@PathVariable String approvalId, @RequestBody ApprovalDecisionReq req) {
        AgentContext ctx = buildAdminContext(req.getSessionId());
        return streamResume(approvalId, req.isApproved(), req.getComment(), ctx);
    }

    @Operation(summary = "后台管理 Agent 历史消息")
    @GetMapping("/agent/sessions/{sessionId}/messages")
    public Result<List<AgentMessage>> adminSessionMessages(@PathVariable String sessionId) {
        Long userId = UserContextHolder.getUserId();
        return Result.success(memoryStore.getHistory(AgentRole.ADMIN_OPERATOR, userId, sessionId));
    }

    @Operation(summary = "查询当前角色已授权工具列表")
    @GetMapping("/agent/tools")
    public Result<List<Map<String, Object>>> adminAuthorizedTools() {
        List<Map<String, Object>> list = toolRegistry.listForRole(AgentRole.ADMIN_OPERATOR).stream()
                .map(t -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", t.name());
                    m.put("description", t.description());
                    m.put("access_mode", t.accessMode().name());
                    return m;
                })
                .toList();
        return Result.success(list);
    }

    @Operation(summary = "查询最近 Agent 执行 Trace（全链路可观测）")
    @GetMapping("/agent/traces")
    public Result<List<AgentRunTrace>> recentTraces(@RequestParam(defaultValue = "20") Integer limit) {
        return Result.success(memoryStore.listRecentTraces(limit == null ? 20 : limit));
    }

    // ==================== SSE 异步执行辅助 ====================

    private SseEmitter streamRun(String message, AgentContext ctx) {
        SseEmitter emitter = new SseEmitter(180_000L);
        if (message == null || message.isBlank()) {
            sendEvent(emitter, AgentEvent.error("消息内容不能为空"));
            emitter.complete();
            return emitter;
        }
        sseExecutor.execute(() -> {
            try {
                agentRunner.run(message.trim(), ctx, event -> sendEvent(emitter, event));
                emitter.complete();
            } catch (Exception e) {
                log.error("[AgentController] SSE 对话异常 runId={}", ctx.runId(), e);
                sendEvent(emitter, AgentEvent.error(e.getMessage() == null ? "服务异常" : e.getMessage()));
                emitter.complete();
            }
        });
        return emitter;
    }

    private SseEmitter streamResume(String approvalId, boolean approved, String comment, AgentContext ctx) {
        SseEmitter emitter = new SseEmitter(180_000L);
        sseExecutor.execute(() -> {
            try {
                agentRunner.resumeApproval(approvalId, approved, comment, ctx, event -> sendEvent(emitter, event));
                emitter.complete();
            } catch (Exception e) {
                log.error("[AgentController] SSE 审批恢复异常 approvalId={}", approvalId, e);
                sendEvent(emitter, AgentEvent.error(e.getMessage() == null ? "审批恢复异常" : e.getMessage()));
                emitter.complete();
            }
        });
        return emitter;
    }

    private void sendEvent(SseEmitter emitter, AgentEvent event) {
        try {
            String json = objectMapper.writeValueAsString(event);
            emitter.send(SseEmitter.event().name(event.type()).data(json));
        } catch (IOException e) {
            log.debug("[AgentController] 客户端已断开 SSE 连接: {}", e.getMessage());
        }
    }

    private AgentContext buildCustomerContext(String sessionId) {
        Long customerId = UserContextHolder.getCustomerId();
        String sid = (sessionId == null || sessionId.isBlank()) ? newSessionId("mall") : sessionId.trim();
        return new AgentContext(AgentRole.MALL_CUSTOMER, customerId, null, sid, newRunId());
    }

    private AgentContext buildAdminContext(String sessionId) {
        Long userId = UserContextHolder.getUserId();
        Long roleId = UserContextHolder.getUserRoleId();
        String sid = (sessionId == null || sessionId.isBlank()) ? newSessionId("admin") : sessionId.trim();
        return new AgentContext(AgentRole.ADMIN_OPERATOR, userId, roleId, sid, newRunId());
    }

    private String newSessionId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private String newRunId() {
        return "RUN-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    }

    @Data
    public static class ChatReq {
        private String sessionId;
        private String message;
    }

    @Data
    public static class ApprovalDecisionReq {
        private String sessionId;
        private boolean approved;
        private String comment;
    }
}
