package com.lqzc.agent.model;

import java.util.List;

/**
 * 会话消息模型（同时用于多轮记忆存储与组装 OpenAI Chat Completions messages）。
 */
public record AgentMessage(
        String role,
        String content,
        List<ToolCall> toolCalls,
        String toolCallId,
        String name
) {
    public static AgentMessage system(String content) {
        return new AgentMessage("system", content, null, null, null);
    }

    public static AgentMessage user(String content) {
        return new AgentMessage("user", content, null, null, null);
    }

    public static AgentMessage assistant(String content) {
        return new AgentMessage("assistant", content, null, null, null);
    }

    public static AgentMessage assistantWithTools(String content, List<ToolCall> toolCalls) {
        return new AgentMessage("assistant", content == null ? "" : content, toolCalls, null, null);
    }

    public static AgentMessage toolResult(String toolCallId, String toolName, String resultJson) {
        return new AgentMessage("tool", resultJson, null, toolCallId, toolName);
    }
}
