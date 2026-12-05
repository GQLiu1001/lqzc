package com.lqzc.service;

import com.lqzc.common.constant.RedisConstant;
import com.lqzc.common.domain.UserRole;
import com.lqzc.config.ConsulInterceptor;
import com.lqzc.mapper.UserRoleMapper;
import com.lqzc.utils.UserContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Timestamp;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminSessionServiceTest {
    private JdbcTemplate jdbc;
    private StringRedisTemplate redis;
    private AdminSessionService sessions;

    @BeforeEach
    void setup() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:admin-sessions;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE admin_session(token_hash CHAR(64) PRIMARY KEY,user_id BIGINT NOT NULL,expires_at TIMESTAMP NOT NULL,revoked INT NOT NULL)");
        redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("outage"));
        sessions = new AdminSessionService(jdbc, redis);
    }

    @AfterEach void cleanup() { UserContextHolder.clear(); }

    @Test
    void loginAndConsoleAuthenticationWorkWithoutRedisAndTokensAreHashed() throws Exception {
        String token = sessions.create(17L);
        assertEquals(17L, sessions.resolve(token));
        String hash = jdbc.queryForObject("SELECT token_hash FROM admin_session", String.class);
        assertEquals(64, hash.length());
        assertNotEquals(token, hash);

        UserRoleMapper roles = mock(UserRoleMapper.class);
        UserRole role = new UserRole();
        role.setUserId(17L);
        role.setRoleId(2L);
        when(roles.selectById(17L)).thenReturn(role);
        ConsulInterceptor interceptor = new ConsulInterceptor();
        ReflectionTestUtils.setField(interceptor, "adminSessionService", sessions);
        ReflectionTestUtils.setField(interceptor, "userRoleMapper", roles);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
        assertEquals(17L, UserContextHolder.getUserId());
        when(roles.selectById(17L)).thenReturn(null);
        assertFalse(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
    }

    @Test
    void unknownTokenDoesNotAuthenticateDuringOutage() {
        assertNull(sessions.resolve("forged-token"));
    }

    @Test
    void expiredSessionCannotBeResurrectedByRedis() {
        String token = sessions.create(17L);
        jdbc.update("UPDATE admin_session SET expires_at=?", new Timestamp(System.currentTimeMillis() - 1000));
        clearInvocations(redis);
        assertNull(sessions.resolve(token));
        verifyNoInteractions(redis);
    }

    @Test
    void logoutRemainsEffectiveWhenRedisDeleteFailsAndLaterRecovers() {
        String token = sessions.create(17L);
        when(redis.delete(RedisConstant.USER_TOKEN + token)).thenThrow(new RedisConnectionFailureException("outage"));
        sessions.revoke(token);
        clearInvocations(redis);
        assertNull(sessions.resolve(token));
        verifyNoInteractions(redis);
    }

    @Test
    @SuppressWarnings("unchecked")
    void legacyTokenImportPreservesRemainingExpiry() {
        ValueOperations<String, String> values = mock(ValueOperations.class);
        doReturn(values).when(redis).opsForValue();
        when(values.get(RedisConstant.USER_TOKEN + "legacy")).thenReturn("17");
        when(redis.getExpire(RedisConstant.USER_TOKEN + "legacy", TimeUnit.MILLISECONDS)).thenReturn(5000L);
        long before = System.currentTimeMillis();
        assertEquals(17L, sessions.resolve("legacy"));
        long expires = jdbc.queryForObject("SELECT expires_at FROM admin_session", Timestamp.class).getTime();
        assertTrue(expires >= before + 5000);
        assertTrue(expires <= System.currentTimeMillis() + 5000);
    }
}
