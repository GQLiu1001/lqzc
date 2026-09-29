package com.lqzc.service;

import com.lqzc.common.message.CouponReceiveMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.Date;
import java.util.List;

/** Durable intent/outbox for a coupon claim. Status changes are conditional so a late publish confirm cannot undo success. */
@Repository
@RequiredArgsConstructor
public class CouponClaimRepository {
    private final JdbcTemplate jdbc;

    public record Claim(String messageId, Long customerId, Long templateId, String title,
                        Date expireTime, String status, String lastError, Date updatedAt) {
        public CouponReceiveMessage message() {
            return new CouponReceiveMessage(messageId, "coupon:" + customerId + ":" + templateId,
                    customerId, templateId, title, expireTime, System.currentTimeMillis());
        }
    }

    private static final RowMapper<Claim> CLAIM_ROW = (rs, rowNum) -> new Claim(
            rs.getString("message_id"), rs.getLong("customer_id"), rs.getLong("template_id"),
            rs.getString("title"), rs.getTimestamp("expire_time"), rs.getString("status"),
            rs.getString("last_error"), rs.getTimestamp("update_time"));

    private static final String COLUMNS = "message_id, customer_id, template_id, title, expire_time, status, last_error, update_time";

    public void create(CouponReceiveMessage message) {
        jdbc.update("INSERT INTO coupon_claim_request "
                        + "(message_id, customer_id, template_id, title, expire_time, status) VALUES (?,?,?,?,?,'INIT')",
                message.getMessageId(), message.getCustomerId(), message.getTemplateId(), message.getTitle(),
                message.getExpireTime() == null ? null : new Timestamp(message.getExpireTime().getTime()));
    }

    public Claim find(String messageId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM coupon_claim_request WHERE message_id=?",
                CLAIM_ROW, messageId).stream().findFirst().orElse(null);
    }

    public Claim lock(String messageId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM coupon_claim_request WHERE message_id=? FOR UPDATE",
                CLAIM_ROW, messageId).stream().findFirst().orElse(null);
    }

    public List<Claim> due(int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM coupon_claim_request "
                        + "WHERE status IN ('INIT','PENDING') AND update_time < DATE_SUB(NOW(), INTERVAL 15 SECOND) "
                        + "ORDER BY update_time LIMIT ?", CLAIM_ROW, limit);
    }

    public List<Claim> stalePublished(int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM coupon_claim_request "
                        + "WHERE status='PUBLISHED' AND update_time < DATE_SUB(NOW(), INTERVAL 5 MINUTE) "
                        + "ORDER BY update_time LIMIT ?", CLAIM_ROW, limit);
    }

    public List<Claim> reviewQueue(int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM coupon_claim_request "
                        + "WHERE status IN ('REVIEW','CANCELLING') ORDER BY update_time DESC LIMIT ?",
                CLAIM_ROW, limit);
    }

    public long outstandingCount(Long templateId) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM coupon_claim_request "
                        + "WHERE template_id=? AND status IN ('PENDING','PUBLISHED','REVIEW','CANCELLING')",
                Long.class, templateId);
        return count == null ? 0 : count;
    }

    public long outstandingCount(Long templateId, Long customerId) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM coupon_claim_request "
                        + "WHERE template_id=? AND customer_id=? "
                        + "AND status IN ('PENDING','PUBLISHED','REVIEW','CANCELLING')",
                Long.class, templateId, customerId);
        return count == null ? 0 : count;
    }

    public void markReserved(String id) {
        jdbc.update("UPDATE coupon_claim_request SET status='PENDING', update_time=NOW() "
                + "WHERE message_id=? AND status='INIT'", id);
    }

    public void markPublished(String id) {
        jdbc.update("UPDATE coupon_claim_request SET status='PUBLISHED', last_error=NULL, update_time=NOW() "
                + "WHERE message_id=? AND status IN ('INIT','PENDING','RETRYING')", id);
    }

    public void markRejected(String id, String reason) {
        jdbc.update("UPDATE coupon_claim_request SET status='REJECTED', last_error=?, update_time=NOW() "
                + "WHERE message_id=? AND status='INIT'", reason, id);
    }

    public void markSuccess(String id) {
        jdbc.update("UPDATE coupon_claim_request SET status='SUCCEEDED', last_error=NULL, update_time=NOW() "
                + "WHERE message_id=? AND status NOT IN ('CANCELLED','CANCELLING')", id);
    }

    public void markReview(String id, String reason) {
        jdbc.update("UPDATE coupon_claim_request SET status='REVIEW', last_error=COALESCE(last_error, ?), update_time=NOW() "
                + "WHERE message_id=? AND status NOT IN ('SUCCEEDED','CANCELLED','CANCELLING')", reason, id);
    }

    public void markRetrying(String id) {
        jdbc.update("UPDATE coupon_claim_request SET status='PENDING', last_error=NULL, update_time=NOW() "
                + "WHERE message_id=? AND status='REVIEW'", id);
    }

    public void markCancelling(String id) {
        jdbc.update("UPDATE coupon_claim_request SET status='CANCELLING', update_time=NOW() "
                + "WHERE message_id=? AND status IN ('REVIEW','CANCELLING')", id);
    }

    public void markCancelled(String id) {
        jdbc.update("UPDATE coupon_claim_request SET status='CANCELLED', update_time=NOW() "
                + "WHERE message_id=? AND status='CANCELLING'", id);
    }

    public void recordPublishError(String id, String reason) {
        jdbc.update("UPDATE coupon_claim_request SET last_error=?, update_time=NOW() "
                + "WHERE message_id=? AND status IN ('INIT','PENDING')", abbreviate(reason), id);
    }

    public void recordConsumerError(String id, String reason) {
        jdbc.update("UPDATE coupon_claim_request SET last_error=?, update_time=NOW() "
                + "WHERE message_id=? AND status NOT IN ('SUCCEEDED','CANCELLED','CANCELLING')",
                abbreviate(reason), id);
    }

    private String abbreviate(String reason) {
        if (reason == null) return "未知异常";
        return reason.length() > 490 ? reason.substring(0, 490) : reason;
    }
}
