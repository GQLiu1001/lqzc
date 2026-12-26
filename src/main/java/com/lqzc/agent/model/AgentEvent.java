package com.lqzc.agent.model;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 推送给前端的标准化 SSE 事件。
 * <p>
 * 事件类型一览：
 * <ul>
 *   <li>{@code session} — 返回本次会话 sessionId / runId</li>
 *   <li>{@code tool_start} — 工具开始执行（前端展示步骤条）</li>
 *   <li>{@code tool_result} — 工具执行结束（附耗时与状态）</li>
 *   <li>{@code approval_required} — 高危写操作挂起，前端弹出结构化确认卡片</li>
 *   <li>{@code token} — LLM 流式文本增量</li>
 *   <li>{@code done} — 本轮结束（附总耗时、步数）</li>
 *   <li>{@code error} — 异常信息</li>
 * </ul>
 */
public record AgentEvent(
        String type,
        Map<String, Object> data
) {
    public static AgentEvent of(String type, Object... kvPairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kvPairs.length; i += 2) {
            map.put(String.valueOf(kvPairs[i]), kvPairs[i + 1]);
        }
        return new AgentEvent(type, map);
    }

    public static AgentEvent token(String text) {
        return of("token", "content", text);
    }

    public static AgentEvent error(String message) {
        return of("error", "message", message);
    }
}
