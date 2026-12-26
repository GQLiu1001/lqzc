package com.lqzc.agent.model;

import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 单次 Agent 运行的全链路可观测 Trace（供后台 AI 工作台排查与性能分析）。
 */
@Data
@Builder
public class AgentRunTrace {

    private String runId;
    private String sessionId;
    private AgentRole actorRole;
    private Long actorId;
    private String userQuery;
    private String status; // COMPLETED / WAITING_APPROVAL / ERROR
    private int steps;
    private long totalDurationMs;
    private long llmDurationMs;
    private String approvalId;
    private String errorMessage;
    private Instant createdAt;

    @Builder.Default
    private List<ToolTrace> toolTraces = new ArrayList<>();

    @Data
    @Builder
    public static class ToolTrace {
        private String toolName;
        private String accessMode;
        private String argumentsJson;
        private boolean success;
        private boolean parallel;
        private long durationMs;
        private String resultPreview;
    }
}
