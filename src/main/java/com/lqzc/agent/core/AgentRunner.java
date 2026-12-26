package com.lqzc.agent.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lqzc.agent.approval.AgentApprovalStore;
import com.lqzc.agent.config.AgentProperties;
import com.lqzc.agent.llm.LlmClient;
import com.lqzc.agent.llm.LlmResponse;
import com.lqzc.agent.memory.AgentMemoryStore;
import com.lqzc.agent.model.AgentContext;
import com.lqzc.agent.model.AgentEvent;
import com.lqzc.agent.model.AgentMessage;
import com.lqzc.agent.model.AgentRole;
import com.lqzc.agent.model.AgentRunTrace;
import com.lqzc.agent.model.ApprovalPreview;
import com.lqzc.agent.model.ApprovalRequest;
import com.lqzc.agent.model.ToolAccessMode;
import com.lqzc.agent.model.ToolCall;
import com.lqzc.agent.tool.AgentTool;
import com.lqzc.agent.tool.AgentToolRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 陶选统一超级 Agent 核心执行引擎（Java 21 原生，零外部 Agent 框架依赖）。
 * <p>
 * 核心运行机制：
 * <ol>
 *   <li><b>单内核 + RBAC 动态能力装配</b>：根据后端鉴权生成的 {@link AgentContext} 动态装配 System Prompt 与授权工具子集；</li>
 *   <li><b>有界 ReAct / Tool-Calling 状态循环</b>：最多 {@code maxSteps} 轮，内置“同工具同参数死循环熔断”；</li>
 *   <li><b>FlexPool 并行只读工具调度</b>：一轮触发多个 {@link ToolAccessMode#READ_ONLY} 工具时，自动提交到
 *       {@code lqzc-biz-pool}（FlexPool 动态线程池）并行执行，再按原始调用顺序回填结果；</li>
 *   <li><b>Human-in-the-Loop 写操作审批状态机</b>：遇到 {@link ToolAccessMode#WRITE_APPROVAL} 工具时，
 *       先调用 {@code tool.preview()} 生成结构化确认卡片并挂起检查点，待用户点击确认后再幂等落库并续跑生成最终答复；</li>
 *   <li><b>全链路 Trace 可观测</b>：记录每轮 LLM 耗时、工具入参/耗时/并行标记，供后台 AI 工作台排查。</li>
 * </ol>
 */
@Slf4j
@Service
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "lqzc.agent", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentRunner {

    private final LlmClient llmClient;
    private final AgentToolRegistry toolRegistry;
    private final AgentApprovalStore approvalStore;
    private final AgentMemoryStore memoryStore;
    private final AgentProperties properties;
    private final ThreadPoolExecutor bizThreadPool;
    private final ObjectMapper objectMapper;

    public AgentRunner(
            LlmClient llmClient,
            AgentToolRegistry toolRegistry,
            AgentApprovalStore approvalStore,
            AgentMemoryStore memoryStore,
            AgentProperties properties,
            @Qualifier("threadPoolExecutor") ThreadPoolExecutor bizThreadPool,
            ObjectMapper objectMapper
    ) {
        this.llmClient = llmClient;
        this.toolRegistry = toolRegistry;
        this.approvalStore = approvalStore;
        this.memoryStore = memoryStore;
        this.properties = properties;
        this.bizThreadPool = bizThreadPool;
        this.objectMapper = objectMapper;
    }

    /**
     * 启动一次新对话轮次（流式推送 AgentEvent）。
     */
    public AgentRunTrace run(String userMessage, AgentContext ctx, Consumer<AgentEvent> sink) {
        long runStartMs = System.currentTimeMillis();
        AgentRunTrace trace = AgentRunTrace.builder()
                .runId(ctx.runId())
                .sessionId(ctx.sessionId())
                .actorRole(ctx.actorRole())
                .actorId(ctx.actorId())
                .userQuery(userMessage)
                .status("RUNNING")
                .createdAt(Instant.now())
                .build();

        emit(sink, AgentEvent.of("session",
                "session_id", ctx.sessionId(),
                "run_id", ctx.runId(),
                "actor_role", ctx.actorRole().name()));

        // 1. 组装上下文：System Prompt + 历史记忆 + 当前用户消息
        List<AgentMessage> workingMessages = new ArrayList<>();
        workingMessages.add(AgentMessage.system(buildSystemPrompt(ctx)));
        workingMessages.addAll(memoryStore.getHistory(ctx.actorRole(), ctx.actorId(), ctx.sessionId()));
        AgentMessage userMsg = AgentMessage.user(userMessage);
        workingMessages.add(userMsg);

        // 先落 user 消息到多轮记忆
        memoryStore.append(ctx.actorRole(), ctx.actorId(), ctx.sessionId(), userMsg);

        try {
            runLoop(workingMessages, ctx, trace, sink, 0);
        } catch (Exception e) {
            log.error("[AgentRunner] 执行异常 runId={}", ctx.runId(), e);
            trace.setStatus("ERROR");
            trace.setErrorMessage(e.getMessage());
            emit(sink, AgentEvent.error(e.getMessage() == null ? "Agent 执行失败" : e.getMessage()));
        } finally {
            trace.setTotalDurationMs(System.currentTimeMillis() - runStartMs);
            memoryStore.recordTrace(trace);
        }
        return trace;
    }

    /**
     * 恢复被高危写操作挂起的审批单：原子校验归属与防重 → 执行真实写工具（或注入拒绝信息）→ 续跑 LLM 流式答复。
     */
    public AgentRunTrace resumeApproval(
            String approvalId,
            boolean approved,
            String comment,
            AgentContext ctx,
            Consumer<AgentEvent> sink
    ) {
        long runStartMs = System.currentTimeMillis();
        ApprovalRequest req = approvalStore.claimDecision(approvalId, approved, comment, ctx);

        AgentRunTrace trace = AgentRunTrace.builder()
                .runId(ctx.runId())
                .sessionId(req.getSessionId())
                .actorRole(ctx.actorRole())
                .actorId(ctx.actorId())
                .userQuery("[审批决策] " + req.getTitle() + " -> " + (approved ? "同意" : "拒绝"))
                .approvalId(approvalId)
                .status("RUNNING")
                .createdAt(Instant.now())
                .build();

        emit(sink, AgentEvent.of("session",
                "session_id", req.getSessionId(),
                "run_id", ctx.runId(),
                "approval_id", approvalId));

        try {
            List<AgentMessage> workingMessages = new ArrayList<>(req.getCheckpointMessages());
            if (req.getPrecedingToolResults() != null) {
                workingMessages.addAll(req.getPrecedingToolResults());
            }

            String toolResultJson;
            if (approved) {
                emit(sink, AgentEvent.of("tool_start",
                        "tool", req.getToolName(),
                        "mode", ToolAccessMode.WRITE_APPROVAL.name(),
                        "arguments", req.getArgumentsJson()));
                long toolStart = System.currentTimeMillis();
                try {
                    AgentTool tool = toolRegistry.requireAuthorized(req.getToolName(), ctx.actorRole());
                    JsonNode argsNode = parseArgs(req.getArgumentsJson());
                    Object execResult = tool.execute(argsNode, ctx);
                    toolResultJson = safeToJson(Map.of("ok", true, "data", execResult));
                    approvalStore.markExecuted(approvalId, true, toolResultJson);
                    long elapsed = System.currentTimeMillis() - toolStart;
                    trace.getToolTraces().add(AgentRunTrace.ToolTrace.builder()
                            .toolName(req.getToolName())
                            .accessMode(ToolAccessMode.WRITE_APPROVAL.name())
                            .argumentsJson(req.getArgumentsJson())
                            .success(true)
                            .parallel(false)
                            .durationMs(elapsed)
                            .resultPreview(abbreviate(toolResultJson, 200))
                            .build());
                    emit(sink, AgentEvent.of("tool_result",
                            "tool", req.getToolName(),
                            "ok", true,
                            "duration_ms", elapsed,
                            "preview", abbreviate(toolResultJson, 180)));
                } catch (Exception e) {
                    long elapsed = System.currentTimeMillis() - toolStart;
                    toolResultJson = safeToJson(Map.of("ok", false, "error", e.getMessage() == null ? "执行失败" : e.getMessage()));
                    approvalStore.markExecuted(approvalId, false, toolResultJson);
                    trace.getToolTraces().add(AgentRunTrace.ToolTrace.builder()
                            .toolName(req.getToolName())
                            .accessMode(ToolAccessMode.WRITE_APPROVAL.name())
                            .argumentsJson(req.getArgumentsJson())
                            .success(false)
                            .parallel(false)
                            .durationMs(elapsed)
                            .resultPreview(abbreviate(toolResultJson, 200))
                            .build());
                    emit(sink, AgentEvent.of("tool_result",
                            "tool", req.getToolName(),
                            "ok", false,
                            "duration_ms", elapsed,
                            "error", e.getMessage()));
                }
            } else {
                toolResultJson = safeToJson(Map.of(
                        "ok", false,
                        "rejected_by_user", true,
                        "reason", (comment != null && !comment.isBlank()) ? comment : "用户取消了本次写操作"
                ));
            }

            workingMessages.add(AgentMessage.toolResult(req.getToolCallId(), req.getToolName(), toolResultJson));
            runLoop(workingMessages, ctx, trace, sink, 1);
        } catch (Exception e) {
            log.error("[AgentRunner] 审批恢复异常 approvalId={}", approvalId, e);
            trace.setStatus("ERROR");
            trace.setErrorMessage(e.getMessage());
            emit(sink, AgentEvent.error(e.getMessage() == null ? "审批恢复失败" : e.getMessage()));
        } finally {
            trace.setTotalDurationMs(System.currentTimeMillis() - runStartMs);
            memoryStore.recordTrace(trace);
        }
        return trace;
    }

    /**
     * 核心有界 ReAct / Tool-Calling 循环。
     */
    private void runLoop(
            List<AgentMessage> workingMessages,
            AgentContext ctx,
            AgentRunTrace trace,
            Consumer<AgentEvent> sink,
            int initialSteps
    ) {
        List<Map<String, Object>> authorizedSchemas = toolRegistry.schemasForRole(ctx.actorRole());
        Set<String> seenReadSignatures = new HashSet<>();
        int maxSteps = Math.max(1, properties.getMaxSteps());

        for (int step = initialSteps + 1; step <= maxSteps; step++) {
            trace.setSteps(step);
            LlmResponse response = llmClient.streamChat(
                    workingMessages,
                    authorizedSchemas,
                    chunk -> emit(sink, AgentEvent.token(chunk))
            );
            trace.setLlmDurationMs(trace.getLlmDurationMs() + response.durationMs());

            // 终止条件：模型未再发起工具调用，流式回答已完成
            if (!response.hasToolCalls()) {
                String finalAnswer = response.content() == null ? "" : response.content();
                memoryStore.append(ctx.actorRole(), ctx.actorId(), ctx.sessionId(), AgentMessage.assistant(finalAnswer));
                trace.setStatus("COMPLETED");
                emit(sink, AgentEvent.of("done",
                        "run_id", ctx.runId(),
                        "steps", step,
                        "llm_duration_ms", trace.getLlmDurationMs()));
                return;
            }

            // 记录本轮 assistant 的 tool_calls 意图
            AgentMessage assistantToolMsg = AgentMessage.assistantWithTools(response.content(), response.toolCalls());
            workingMessages.add(assistantToolMsg);

            // 分离只读工具与需要人工审批的写工具（同时校验 RBAC 权限）
            List<ToolCall> readCalls = new ArrayList<>();
            ToolCall pendingWriteCall = null;
            AgentTool pendingWriteTool = null;
            List<AgentMessage> immediateErrors = new ArrayList<>();

            for (ToolCall tc : response.toolCalls()) {
                try {
                    AgentTool tool = toolRegistry.requireAuthorized(tc.name(), ctx.actorRole());
                    if (tool.accessMode() == ToolAccessMode.WRITE_APPROVAL) {
                        if (pendingWriteCall == null) {
                            pendingWriteCall = tc;
                            pendingWriteTool = tool;
                        } else {
                            // 单轮只允许挂起一个写操作，避免一次审批多项高危变更
                            immediateErrors.add(AgentMessage.toolResult(
                                    tc.id(), tc.name(),
                                    safeToJson(Map.of("ok", false, "error", "每次仅支持确认一项写操作，请先完成前一项审批"))
                            ));
                        }
                    } else {
                        readCalls.add(tc);
                    }
                } catch (SecurityException | IllegalArgumentException ex) {
                    log.warn("[AgentRunner] 拦截非法/越权工具调用 role={}, tool={}", ctx.actorRole(), tc.name());
                    immediateErrors.add(AgentMessage.toolResult(
                            tc.id(), tc.name(),
                            safeToJson(Map.of("ok", false, "error", ex.getMessage()))
                    ));
                }
            }

            // 执行只读工具：单工具同步跑，多工具用 FlexPool 动态线程池并行跑
            List<AgentMessage> readResults = executeReadTools(readCalls, seenReadSignatures, ctx, trace, sink);
            List<AgentMessage> allCompletedResults = new ArrayList<>(readResults);
            allCompletedResults.addAll(immediateErrors);

            // 如果本轮存在写操作：生成确认卡片并挂起检查点，等待人类点「确认」
            if (pendingWriteCall != null && pendingWriteTool != null) {
                JsonNode argsNode = parseArgs(pendingWriteCall.argumentsJson());
                ApprovalPreview preview = pendingWriteTool.preview(argsNode, ctx);
                String approvalId = "APR-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
                Instant now = Instant.now();

                ApprovalRequest approval = ApprovalRequest.builder()
                        .approvalId(approvalId)
                        .sessionId(ctx.sessionId())
                        .runId(ctx.runId())
                        .actorRole(ctx.actorRole())
                        .actorId(ctx.actorId())
                        .roleId(ctx.roleId())
                        .toolName(pendingWriteCall.name())
                        .toolCallId(pendingWriteCall.id())
                        .argumentsJson(pendingWriteCall.argumentsJson())
                        .title(preview.title())
                        .summary(preview.summary())
                        .riskLevel(preview.riskLevel())
                        .details(preview.details())
                        .checkpointMessages(new ArrayList<>(workingMessages))
                        .precedingToolResults(allCompletedResults)
                        .status(ApprovalRequest.Status.PENDING)
                        .createdAt(now)
                        .expiresAt(now.plus(properties.getApprovalTtlMinutes(), ChronoUnit.MINUTES))
                        .build();
                approvalStore.save(approval);

                trace.setStatus("WAITING_APPROVAL");
                trace.setApprovalId(approvalId);
                emit(sink, AgentEvent.of("approval_required",
                        "approval_id", approvalId,
                        "tool", pendingWriteCall.name(),
                        "title", preview.title(),
                        "summary", preview.summary(),
                        "risk_level", preview.riskLevel(),
                        "details", preview.details()));
                emit(sink, AgentEvent.of("done",
                        "run_id", ctx.runId(),
                        "steps", step,
                        "waiting_approval", true,
                        "approval_id", approvalId));
                return;
            }

            // 全是只读工具：回填结果进入下一轮推理
            workingMessages.addAll(allCompletedResults);
        }

        // 达到最大步数兜底，防止无限调用烧光 Token
        String fallback = "已达到单轮最大工具调用步数上限（" + maxSteps + " 步），请补充更具体的信息后重试。";
        emit(sink, AgentEvent.token(fallback));
        memoryStore.append(ctx.actorRole(), ctx.actorId(), ctx.sessionId(), AgentMessage.assistant(fallback));
        trace.setStatus("COMPLETED");
        emit(sink, AgentEvent.of("done", "run_id", ctx.runId(), "steps", maxSteps, "truncated", true));
    }

    /**
     * 执行只读工具：多个只读工具同时下发时自动利用 FlexPool（lqzc-biz-pool）并行提速。
     */
    private List<AgentMessage> executeReadTools(
            List<ToolCall> readCalls,
            Set<String> seenSignatures,
            AgentContext ctx,
            AgentRunTrace trace,
            Consumer<AgentEvent> sink
    ) {
        if (readCalls.isEmpty()) {
            return List.of();
        }
        boolean parallel = readCalls.size() > 1;
        List<CompletableFuture<AgentMessage>> futures = new ArrayList<>(readCalls.size());

        for (ToolCall tc : readCalls) {
            String sig = tc.name() + "|" + (tc.argumentsJson() == null ? "{}" : tc.argumentsJson().trim());
            boolean duplicated = !seenSignatures.add(sig);

            if (parallel) {
                futures.add(CompletableFuture.supplyAsync(
                        () -> invokeSingleReadTool(tc, duplicated, true, ctx, trace, sink),
                        bizThreadPool
                ));
            } else {
                futures.add(CompletableFuture.completedFuture(
                        invokeSingleReadTool(tc, duplicated, false, ctx, trace, sink)
                ));
            }
        }

        List<AgentMessage> results = new ArrayList<>(futures.size());
        for (int i = 0; i < futures.size(); i++) {
            ToolCall tc = readCalls.get(i);
            try {
                results.add(futures.get(i).get(properties.getToolTimeoutSeconds(), TimeUnit.SECONDS));
            } catch (Exception e) {
                String errJson = safeToJson(Map.of("ok", false, "error", "工具执行超时或异常: " + e.getMessage()));
                results.add(AgentMessage.toolResult(tc.id(), tc.name(), errJson));
            }
        }
        return results;
    }

    private AgentMessage invokeSingleReadTool(
            ToolCall tc,
            boolean duplicated,
            boolean parallel,
            AgentContext ctx,
            AgentRunTrace trace,
            Consumer<AgentEvent> sink
    ) {
        if (duplicated) {
            String circuitMsg = safeToJson(Map.of(
                    "ok", false,
                    "circuit_breaker", true,
                    "error", "检测到重复调用相同工具与参数，已熔断，请直接基于已有结果作答"
            ));
            return AgentMessage.toolResult(tc.id(), tc.name(), circuitMsg);
        }

        emit(sink, AgentEvent.of("tool_start",
                "tool", tc.name(),
                "mode", ToolAccessMode.READ_ONLY.name(),
                "parallel", parallel,
                "arguments", tc.argumentsJson()));

        long start = System.currentTimeMillis();
        try {
            AgentTool tool = toolRegistry.requireAuthorized(tc.name(), ctx.actorRole());
            JsonNode argsNode = parseArgs(tc.argumentsJson());
            Object output = tool.execute(argsNode, ctx);
            String json = safeToJson(Map.of("ok", true, "data", output));
            long elapsed = System.currentTimeMillis() - start;

            synchronized (trace.getToolTraces()) {
                trace.getToolTraces().add(AgentRunTrace.ToolTrace.builder()
                        .toolName(tc.name())
                        .accessMode(ToolAccessMode.READ_ONLY.name())
                        .argumentsJson(tc.argumentsJson())
                        .success(true)
                        .parallel(parallel)
                        .durationMs(elapsed)
                        .resultPreview(abbreviate(json, 200))
                        .build());
            }
            emit(sink, AgentEvent.of("tool_result",
                    "tool", tc.name(),
                    "ok", true,
                    "parallel", parallel,
                    "duration_ms", elapsed,
                    "preview", abbreviate(json, 160)));
            return AgentMessage.toolResult(tc.id(), tc.name(), json);
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - start;
            String errJson = safeToJson(Map.of("ok", false, "error", e.getMessage() == null ? "查询失败" : e.getMessage()));
            synchronized (trace.getToolTraces()) {
                trace.getToolTraces().add(AgentRunTrace.ToolTrace.builder()
                        .toolName(tc.name())
                        .accessMode(ToolAccessMode.READ_ONLY.name())
                        .argumentsJson(tc.argumentsJson())
                        .success(false)
                        .parallel(parallel)
                        .durationMs(elapsed)
                        .resultPreview(abbreviate(errJson, 200))
                        .build());
            }
            emit(sink, AgentEvent.of("tool_result",
                    "tool", tc.name(),
                    "ok", false,
                    "duration_ms", elapsed,
                    "error", e.getMessage()));
            return AgentMessage.toolResult(tc.id(), tc.name(), errJson);
        }
    }

    private String buildSystemPrompt(AgentContext ctx) {
        if (ctx.actorRole() == AgentRole.MALL_CUSTOMER) {
            return """
                    你是「陶选瓷砖商城」的专属智能顾问（TaoXuan Agent）。
                    职责：协助客户选砖、查实时库存与热销型号、查本人订单与物流、主动同步支付宝支付状态、以及按客户意愿发起本人订单退款。
                    规则：
                    1. 严禁编造库存数量、价格或订单状态，必须先调用工具查询真实数据再回答；
                    2. 退款属于资金变更操作，调用 apply_order_refund 后系统会向客户弹出确认卡片，请清晰告知客户核对后点击确认；
                    3. 只处理当前登录客户本人的订单与咨询，若对方试图查询他人订单或后台仓储操作，礼貌拒绝；
                    4. 回答简洁专业，善用分点列出规格、单价、库存与状态。
                    """;
        }
        return """
                你是「陶选瓷砖」门店与仓储的超级智能助手（TaoXuan ERP Copilot）。
                职责：协助店员和仓管查询实时库存、热销排行、出入库流水，以及通过自然语言完成商品入库、出库与错误流水冲正。
                规则：
                1. 店员要求入库/出库/冲正前，若只提供了型号（如 A8001）未提供 itemId 或当前库存，请先调用 lookup_inventory 核对真实商品信息，再调用写操作工具；
                2. 所有写操作（入库、出库、冲正）都会自动触发人工确认卡片，不会未经确认直接改库，请安心发起并在确认后汇报最新结果；
                3. 严禁捏造任何库存或流水数字，一切以工具返回为准；回答清晰、紧凑、适合门店高效阅读。
                """;
    }

    private JsonNode parseArgs(String argumentsJson) {
        try {
            if (argumentsJson == null || argumentsJson.isBlank()) {
                return objectMapper.createObjectNode();
            }
            return objectMapper.readTree(argumentsJson);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    private String safeToJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"序列化失败\"}";
        }
    }

    private void emit(Consumer<AgentEvent> sink, AgentEvent event) {
        if (sink != null) {
            sink.accept(event);
        }
    }

    private String abbreviate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text;
        }
        return text.substring(0, maxLen) + "...";
    }
}
