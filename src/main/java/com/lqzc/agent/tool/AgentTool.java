package com.lqzc.agent.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.lqzc.agent.model.AgentContext;
import com.lqzc.agent.model.AgentRole;
import com.lqzc.agent.model.ApprovalPreview;
import com.lqzc.agent.model.ToolAccessMode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 统一 Agent 工具契约（策略模式）。
 * <p>
 * 每个业务能力只需实现该接口并注册为 Spring Bean，{@link AgentToolRegistry} 会自动纳管，
 * 并按 {@link #allowedRoles()} 在运行时向 LLM 动态裁剪可见工具清单。
 */
public interface AgentTool {

    /** 工具唯一标识（snake_case，供 OpenAI function calling 调用） */
    String name();

    /** 给大模型看的清晰能力说明与调用约束 */
    String description();

    /** OpenAI function parameters JSON Schema（type: object, properties, required） */
    Map<String, Object> parametersSchema();

    /** 允许访问该工具的角色集合（后端硬隔离，不在集合内的角色连 Schema 都看不到） */
    Set<AgentRole> allowedRoles();

    /** 只读（可 FlexPool 并行）或写操作（必须先出确认卡，人工同意后执行） */
    ToolAccessMode accessMode();

    /**
     * 写操作挂起前调用：读取当前业务状态，生成给前端弹窗展示的结构化确认卡片。
     * 只读工具无需重写。
     */
    default ApprovalPreview preview(JsonNode args, AgentContext ctx) {
        return new ApprovalPreview(
                "确认执行操作：" + name(),
                description(),
                "MEDIUM",
                Map.of("tool", name(), "arguments", args == null ? Map.of() : args.toString())
        );
    }

    /**
     * 执行真实业务逻辑。
     * <p>
     * <b>安全铁律</b>：涉及用户/客户归属的数据查询或变更，必须直接读取 {@code ctx.actorId()}，
     * 绝不信任 {@code args} 中由大模型传入的任意 userId / customerId。
     */
    Object execute(JsonNode args, AgentContext ctx);

    /** 转换为 OpenAI tools[] 协议格式 */
    default Map<String, Object> toOpenAiToolSchema() {
        Map<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", name());
        fn.put("description", description());
        fn.put("parameters", parametersSchema());

        Map<String, Object> wrapper = new LinkedHashMap<>();
        wrapper.put("type", "function");
        wrapper.put("function", fn);
        return wrapper;
    }
}
