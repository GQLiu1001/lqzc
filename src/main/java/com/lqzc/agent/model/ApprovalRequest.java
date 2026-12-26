package com.lqzc.agent.model;

import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 人机协同（Human-in-the-Loop）待审批检查点。
 * <p>
 * 当 AgentRunner 遇到 {@link ToolAccessMode#WRITE_APPROVAL} 工具时，保存当前完整上下文检查点并挂起；
 * 待操作人通过决策接口确认/拒绝后，校验操作人归属并原子流转状态，防止重复提交导致双次入库或双次退款。
 */
@Data
@Builder
public class ApprovalRequest {

    public enum Status {
        PENDING,
        APPROVED,
        REJECTED,
        EXECUTED,
        FAILED
    }

    private String approvalId;
    private String sessionId;
    private String runId;
    private AgentRole actorRole;
    private Long actorId;
    private Long roleId;

    private String toolName;
    private String toolCallId;
    private String argumentsJson;

    private String title;
    private String summary;
    private String riskLevel;
    private Map<String, Object> details;

    /** 挂起瞬间已拼接好的会话快照（含 assistant tool_call 消息），用于确认后无缝续跑 */
    private List<AgentMessage> checkpointMessages;
    /** 同轮已执行完的只读工具结果（如果同一轮混有读+写工具） */
    private List<AgentMessage> precedingToolResults;

    private Status status;
    private String decisionComment;
    private String executionResultJson;
    private Instant createdAt;
    private Instant expiresAt;
}
