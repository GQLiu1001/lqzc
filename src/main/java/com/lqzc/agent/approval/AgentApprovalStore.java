package com.lqzc.agent.approval;

import com.lqzc.agent.model.AgentContext;
import com.lqzc.agent.model.ApprovalRequest;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 人机审批检查点仓库（并发安全 + 操作人归属校验 + 幂等防重）。
 * <p>
 * 使用 {@link ConcurrentHashMap} + 同步状态流转保证同一笔审批单（如入库 / 退款）
 * 即使被前端连点两次「确认」，也只会执行一次真实写操作。
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "lqzc.agent", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentApprovalStore {

    private final Map<String, ApprovalRequest> store = new ConcurrentHashMap<>();

    public void save(ApprovalRequest request) {
        cleanupExpired();
        store.put(request.getApprovalId(), request);
    }

    public ApprovalRequest get(String approvalId) {
        return store.get(approvalId);
    }

    public List<ApprovalRequest> listPendingForActor(AgentContext ctx) {
        cleanupExpired();
        return store.values().stream()
                .filter(r -> r.getStatus() == ApprovalRequest.Status.PENDING)
                .filter(r -> r.getActorRole() == ctx.actorRole() && Objects.equals(r.getActorId(), ctx.actorId()))
                .toList();
    }

    /**
     * 原子认领审批决策权（PENDING -> APPROVED 或 REJECTED）。
     * 校验：1) 存在且未过期；2) 必须由原发起人本人决策；3) 只能从 PENDING 流转一次（防重复执行）。
     */
    public ApprovalRequest claimDecision(String approvalId, boolean approved, String comment, AgentContext ctx) {
        ApprovalRequest req = store.get(approvalId);
        if (req == null) {
            throw new IllegalArgumentException("审批单不存在或已过期: " + approvalId);
        }
        synchronized (req) {
            if (req.getExpiresAt() != null && Instant.now().isAfter(req.getExpiresAt())) {
                req.setStatus(ApprovalRequest.Status.REJECTED);
                throw new IllegalStateException("审批单已超时失效，请重新发起对话");
            }
            if (req.getActorRole() != ctx.actorRole() || !Objects.equals(req.getActorId(), ctx.actorId())) {
                throw new SecurityException("无权操作他人的审批单");
            }
            if (req.getStatus() != ApprovalRequest.Status.PENDING) {
                throw new IllegalStateException("该审批单已处理（当前状态: " + req.getStatus() + "），请勿重复提交");
            }
            req.setStatus(approved ? ApprovalRequest.Status.APPROVED : ApprovalRequest.Status.REJECTED);
            req.setDecisionComment(comment);
            return req;
        }
    }

    public void markExecuted(String approvalId, boolean success, String resultJson) {
        ApprovalRequest req = store.get(approvalId);
        if (req == null) {
            return;
        }
        synchronized (req) {
            req.setStatus(success ? ApprovalRequest.Status.EXECUTED : ApprovalRequest.Status.FAILED);
            req.setExecutionResultJson(resultJson);
        }
    }

    private void cleanupExpired() {
        Instant now = Instant.now();
        store.entrySet().removeIf(e ->
                e.getValue().getExpiresAt() != null
                        && now.isAfter(e.getValue().getExpiresAt().plusSeconds(3600))
        );
    }
}
