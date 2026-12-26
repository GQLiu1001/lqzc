package com.lqzc.agent.model;

/**
 * 统一 Agent 内核的角色作用域。
 * <p>
 * 后端按当前请求的鉴权拦截器（MallInterceptor / ConsulInterceptor）强制决定角色，
 * 绝不信任前端参数或 Prompt 中的自称身份。
 */
public enum AgentRole {
    /** C 端商城买家：只能查商品、查本人订单/支付/物流，写操作仅限本人订单退款（需确认） */
    MALL_CUSTOMER,
    /** B 端门店/仓管/管理员：拥有全量查询能力 + 自然语言入库/出库/流水冲正（均需确认） */
    ADMIN_OPERATOR
}
