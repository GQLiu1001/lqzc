package com.lqzc.agent.model;

/**
 * 工具访问模式：用于区分“可并行执行的只读工具”与“必须挂起走人机确认的写工具”。
 */
public enum ToolAccessMode {
    /** 纯查询类工具：无副作用，多工具调用时由 FlexPool 动态线程池并行执行 */
    READ_ONLY,
    /** 状态变更类工具：先生成结构化预览卡片挂起，待用户明确点击确认后再幂等执行 */
    WRITE_APPROVAL
}
