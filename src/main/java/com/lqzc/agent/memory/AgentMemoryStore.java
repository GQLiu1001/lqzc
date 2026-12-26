package com.lqzc.agent.memory;

import com.lqzc.agent.config.AgentProperties;
import com.lqzc.agent.model.AgentMessage;
import com.lqzc.agent.model.AgentRole;
import com.lqzc.agent.model.AgentRunTrace;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 会话多轮记忆与全链路执行 Trace 仓库。
 * <p>
 * <ul>
 *   <li>会话记忆按 {@code actorRole:actorId:sessionId} 隔离存储，避免不同用户猜中 sessionId 串会话；</li>
 *   <li>采用滑动窗口裁剪（保留最近 {@code maxHistoryMessages} 条对话），防止长会话 Token 爆炸；</li>
 *   <li>执行 Trace 保留最近 200 条完整运行轨迹，供后台 AI 工作台实时排查耗时与工具入参。</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "lqzc.agent", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentMemoryStore {

    private static final int MAX_TRACES = 200;

    private final AgentProperties properties;
    private final Map<String, List<AgentMessage>> sessions = new ConcurrentHashMap<>();
    private final Deque<AgentRunTrace> traces = new ArrayDeque<>();

    public List<AgentMessage> getHistory(AgentRole role, Long actorId, String sessionId) {
        List<AgentMessage> list = sessions.get(sessionKey(role, actorId, sessionId));
        if (list == null) {
            return List.of();
        }
        synchronized (list) {
            return new ArrayList<>(list);
        }
    }

    public void append(AgentRole role, Long actorId, String sessionId, AgentMessage... messages) {
        List<AgentMessage> list = sessions.computeIfAbsent(sessionKey(role, actorId, sessionId), k -> new ArrayList<>());
        synchronized (list) {
            for (AgentMessage msg : messages) {
                if (msg != null) {
                    list.add(msg);
                }
            }
            int limit = Math.max(4, properties.getMaxHistoryMessages());
            if (list.size() > limit) {
                list.subList(0, list.size() - limit).clear();
            }
        }
    }

    public void clearSession(AgentRole role, Long actorId, String sessionId) {
        sessions.remove(sessionKey(role, actorId, sessionId));
    }

    public void recordTrace(AgentRunTrace trace) {
        synchronized (traces) {
            traces.addFirst(trace);
            while (traces.size() > MAX_TRACES) {
                traces.removeLast();
            }
        }
    }

    public List<AgentRunTrace> listRecentTraces(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, MAX_TRACES));
        synchronized (traces) {
            return traces.stream().limit(safeLimit).toList();
        }
    }

    private String sessionKey(AgentRole role, Long actorId, String sessionId) {
        return role.name() + ":" + (actorId == null ? "anon" : actorId) + ":" + sessionId;
    }
}
