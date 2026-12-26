package com.lqzc.agent.model;

/**
 * 不可变运行时安全上下文。
 * <p>
 * 只由后端 Controller 根据当前已鉴权的 ThreadLocal（UserContextHolder）构造，
 * 贯穿整个 AgentRunner 与工具执行链路，实现“数据归属硬隔离”：
 * 工具内部直接读取 {@code actorId}，忽略 LLM 传参中可能被 Prompt 注入伪造的任意用户 ID。
 */
public record AgentContext(
        AgentRole actorRole,
        Long actorId,
        Long roleId,
        String sessionId,
        String runId
) {
    public boolean isCustomer() {
        return actorRole == AgentRole.MALL_CUSTOMER;
    }

    public boolean isAdmin() {
        return actorRole == AgentRole.ADMIN_OPERATOR;
    }
}
