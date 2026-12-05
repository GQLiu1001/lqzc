package com.lqzc.config;

import com.lqzc.common.domain.UserRole;
import com.lqzc.config.interceptor.AbstractAuthInterceptor;
import com.lqzc.utils.UserContextHolder;
import com.lqzc.mapper.UserRoleMapper;
import com.lqzc.service.AdminSessionService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Set;

@Component
public class ConsulInterceptor extends AbstractAuthInterceptor {
    @Resource
    private AdminSessionService adminSessionService;
    @Resource
    private UserRoleMapper userRoleMapper;

    @Override
    protected boolean doAuth(String token, HttpServletRequest request) {
        Long userId = adminSessionService.resolve(token);
        if (userId == null) {
            return false;
        }

        UserRole userRole = userRoleMapper.selectById(userId);
        if (userRole == null || userRole.getRoleId() == null || !this.roleValidator(userRole.getRoleId())) {
            return false;
        }

        // 存入UserContextHolder
        UserContextHolder.setUserId(userId);
        UserContextHolder.setUserRoleId(userRole.getRoleId());
        UserContextHolder.setUserToken(token);
        return true;
    }

    // 角色验证逻辑
    private boolean roleValidator(Long roleId) {
        return Set.of(1L, 2L).contains(roleId);
    }
}
