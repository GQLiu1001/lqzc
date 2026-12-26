package com.lqzc.agent.config;

import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 原生 Java 21 Agent 运行时配置。
 * <p>
 * 优先读取 {@code lqzc.agent.*}；若未显式配置 LLM Key，则自动复用
 * {@code application.yaml} 中已有的 {@code spring.ai.dashscope.api-key}，
 * 做到零额外配置开箱即用，同时随时可切换 DeepSeek / OpenAI 等任意 OpenAI 兼容网关。
 */
@Data
@Component
@ConfigurationProperties(prefix = "lqzc.agent")
public class AgentProperties {

    /**
     * 是否启用 AI Agent 与 MCP 工具能力。
     * 本地开发默认开启（true）；线上生产环境可通过环境变量 {@code LQZC_AGENT_ENABLED=false} 一键关闭。
     */
    private boolean enabled = true;

    private Llm llm = new Llm();
    private int maxSteps = 6;
    private int maxHistoryMessages = 20;
    private int toolTimeoutSeconds = 15;
    private int approvalTtlMinutes = 15;

    /** 兜底复用已有 DashScope Key（不配置 lqzc.agent.llm.api-key 时生效） */
    @Value("${spring.ai.dashscope.api-key:}")
    private String fallbackDashscopeApiKey;

    @Value("${spring.ai.dashscope.chat.options.model:qwen3-max}")
    private String fallbackDashscopeModel;

    public String resolveApiKey() {
        if (llm.getApiKey() != null && !llm.getApiKey().isBlank()) {
            return llm.getApiKey().trim();
        }
        return fallbackDashscopeApiKey == null ? "" : fallbackDashscopeApiKey.trim();
    }

    public String resolveBaseUrl() {
        if (llm.getBaseUrl() != null && !llm.getBaseUrl().isBlank()) {
            return llm.getBaseUrl().trim().replaceAll("/+$", "");
        }
        return "https://dashscope.aliyuncs.com/compatible-mode/v1";
    }

    public String resolveModel() {
        if (llm.getModel() != null && !llm.getModel().isBlank()) {
            return llm.getModel().trim();
        }
        return (fallbackDashscopeModel != null && !fallbackDashscopeModel.isBlank())
                ? fallbackDashscopeModel.trim()
                : "qwen3-max";
    }

    @Data
    public static class Llm {
        /** OpenAI 兼容网关 Base URL（例如 https://dashscope.aliyuncs.com/compatible-mode/v1 或 https://api.deepseek.com/v1） */
        private String baseUrl;
        private String apiKey;
        private String model;
        private double temperature = 0.2;
        private int timeoutSeconds = 60;
    }
}
