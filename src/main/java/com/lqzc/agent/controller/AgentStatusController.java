package com.lqzc.agent.controller;

import com.lqzc.agent.config.AgentProperties;
import com.lqzc.common.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 公开返回当前环境 AI Agent 开关状态（{@code LQZC_AGENT_ENABLED} / {@code lqzc.agent.enabled}），
 * 供管理后台与 C 端商城在页面初始化时自动隐藏或展示 AI 入口。
 */
@RestController
@RequiredArgsConstructor
public class AgentStatusController {

    private final AgentProperties properties;

    @GetMapping({"/agent/status", "/mall/agent/status"})
    public Result<Map<String, Object>> status() {
        return Result.success(Map.of("enabled", properties.isEnabled()));
    }
}
