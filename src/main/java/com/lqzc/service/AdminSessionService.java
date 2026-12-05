package com.lqzc.service;

import com.lqzc.common.constant.RedisConstant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Durable, revocable console sessions. Redis is optional, never an authentication bypass. */
@Service
@RequiredArgsConstructor
@Slf4j
public class AdminSessionService {
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;

    public String create(Long userId) {
        String token = UUID.randomUUID().toString();
        long ttlMillis = TimeUnit.HOURS.toMillis(RedisConstant.USER_TOKEN_AVATIME);
        persist(token, userId, ttlMillis);
        try {
            redis.opsForValue().set(RedisConstant.USER_TOKEN + token, String.valueOf(userId),
                    ttlMillis, TimeUnit.MILLISECONDS);
        } catch (RuntimeException e) {
            log.warn("Redis 不可用，后台登录使用数据库会话");
        }
        return token;
    }

    public Long resolve(String token) {
        if (token == null || token.isBlank()) return null;
        List<Session> sessions = read(token);
        if (!sessions.isEmpty()) return validUser(sessions.getFirst());

        // Upgrade a legacy Redis-only token while Redis is still reachable. Preserve
        // its remaining TTL; a missing/revoked database token is never trusted blindly.
        try {
            String key = RedisConstant.USER_TOKEN + token;
            String userId = redis.opsForValue().get(key);
            Long ttlMillis = redis.getExpire(key, TimeUnit.MILLISECONDS);
            if (userId == null || ttlMillis == null || ttlMillis <= 0) return null;
            try {
                persist(token, Long.valueOf(userId), ttlMillis);
            } catch (DuplicateKeyException alreadyImported) {
                // Concurrent logout/import is resolved by the database below.
            }
            List<Session> imported = read(token);
            return imported.isEmpty() ? null : validUser(imported.getFirst());
        } catch (org.springframework.data.redis.RedisConnectionFailureException
                 | org.springframework.dao.QueryTimeoutException e) {
            return null;
        }
    }

    public void revoke(String token) {
        // Keep a tombstone: a stale Redis key cannot resurrect a logged-out session.
        jdbc.update("UPDATE admin_session SET revoked=1 WHERE token_hash=?", hash(token));
        try {
            redis.delete(RedisConstant.USER_TOKEN + token);
        } catch (RuntimeException e) {
            log.warn("Redis 会话清理失败，数据库已撤销后台会话");
        }
    }

    private void persist(String token, Long userId, long ttlMillis) {
        jdbc.update("INSERT INTO admin_session(token_hash,user_id,expires_at,revoked) VALUES (?,?,?,0)",
                hash(token), userId, new Timestamp(System.currentTimeMillis() + ttlMillis));
    }

    private List<Session> read(String token) {
        return jdbc.query("SELECT user_id,expires_at,revoked FROM admin_session WHERE token_hash=?",
                (rs, row) -> new Session(rs.getLong("user_id"), rs.getTimestamp("expires_at").getTime(),
                        rs.getBoolean("revoked")), hash(token));
    }

    private Long validUser(Session session) {
        return !session.revoked() && session.expiresAt() > System.currentTimeMillis() ? session.userId() : null;
    }

    private String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record Session(Long userId, long expiresAt, boolean revoked) { }
}
