package com.lqzc.agent.model;

/**
 * 大模型发起的单次工具调用指令（对齐 OpenAI tool_calls 结构）。
 */
public record ToolCall(
        String id,
        String name,
        String argumentsJson
) {
}
