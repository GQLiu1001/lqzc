package com.lqzc.agent.llm;

import com.lqzc.agent.model.ToolCall;

import java.util.List;

/**
 * 单轮 LLM 调用的完整聚合结果（流式 token 实时回调，同时聚合完整文本与工具调用列表）。
 */
public record LlmResponse(
        String content,
        List<ToolCall> toolCalls,
        String finishReason,
        long durationMs
) {
    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }
}
