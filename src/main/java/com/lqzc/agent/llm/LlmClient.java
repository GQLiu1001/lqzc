package com.lqzc.agent.llm;

import com.lqzc.agent.model.AgentMessage;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 模型网关抽象接口。
 * <p>
 * 保持极简单方法签名，生产实现为 {@link OpenAiCompatibleLlmClient}，
 * 单元测试可直接注入 Fake 实现验证多步循环、并行工具、审批挂起与权限拦截，无需联网。
 */
public interface LlmClient {

    /**
     * 发起一次带工具定义的流式对话请求。
     *
     * @param messages    完整对话上下文（system / user / assistant / tool）
     * @param toolSchemas 按当前角色 RBAC 过滤后的 OpenAI tools JSON Schema 列表
     * @param onToken     每收到一段文本增量时立即回调，用于向前端 SSE 推送
     * @return 聚合后的完整响应（含文本、工具调用列表及耗时）
     */
    LlmResponse streamChat(
            List<AgentMessage> messages,
            List<Map<String, Object>> toolSchemas,
            Consumer<String> onToken
    );
}
