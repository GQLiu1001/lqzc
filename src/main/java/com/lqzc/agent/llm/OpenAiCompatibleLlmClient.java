package com.lqzc.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lqzc.agent.config.AgentProperties;
import com.lqzc.agent.model.AgentMessage;
import com.lqzc.agent.model.ToolCall;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * 纯 Java 21 {@link HttpClient} 实现的 OpenAI 兼容流式 LLM 客户端（零外部 AI SDK 依赖）。
 * <p>
 * 核心难点与实现细节：
 * <ol>
 *   <li>手动解析 SSE 行流（{@code data: {...}} / {@code data: [DONE]}），实时回调 {@code delta.content} 实现首字极速输出；</li>
 *   <li>OpenAI 流式协议中 {@code delta.tool_calls} 会按分片多次下发（第 1 片给 id/name，后续分片只给 arguments 碎片），
 *       这里用 {@link TreeMap} 按 {@code index} 有序增量拼接，确保多工具并行调用时参数完整不乱序；</li>
 *   <li>兼容 DashScope（通义千问 compatible-mode）、DeepSeek、OpenAI 及本地 Ollama/vLLM。</li>
 * </ol>
 */
@Slf4j
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "lqzc.agent", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OpenAiCompatibleLlmClient implements LlmClient {

    private final AgentProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpenAiCompatibleLlmClient(AgentProperties properties) {
        this.properties = properties;
        // 独立使用标准驼峰 ObjectMapper，避免受应用全局 Jackson SNAKE_CASE 策略干扰 OpenAI 协议字段
        this.objectMapper = new ObjectMapper();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    @Override
    public LlmResponse streamChat(
            List<AgentMessage> messages,
            List<Map<String, Object>> toolSchemas,
            Consumer<String> onToken
    ) {
        String apiKey = properties.resolveApiKey();
        if (apiKey.isBlank()) {
            throw new IllegalStateException("未配置大模型 API Key（请在 application.yaml 配置 lqzc.agent.llm.api-key 或 spring.ai.dashscope.api-key）");
        }

        long startMs = System.currentTimeMillis();
        String endpoint = properties.resolveBaseUrl() + "/chat/completions";

        try {
            String requestBody = buildRequestJson(messages, toolSchemas);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(properties.getLlm().getTimeoutSeconds()))
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                String errorBody = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
                log.error("[AgentLLM] 上游模型返回错误 status={}, body={}", response.statusCode(), errorBody);
                throw new IllegalStateException("模型服务调用失败（HTTP " + response.statusCode() + "）");
            }

            StringBuilder contentBuilder = new StringBuilder();
            Map<Integer, ToolCallAccumulator> toolAccumulators = new TreeMap<>();
            String finishReason = "stop";

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isBlank() || line.startsWith(":")) {
                        continue;
                    }
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String payload = line.substring(5).trim();
                    if ("[DONE]".equals(payload)) {
                        break;
                    }
                    JsonNode root = objectMapper.readTree(payload);
                    JsonNode choices = root.path("choices");
                    if (!choices.isArray() || choices.isEmpty()) {
                        continue;
                    }
                    JsonNode choice = choices.get(0);
                    if (choice.hasNonNull("finish_reason")) {
                        finishReason = choice.get("finish_reason").asText();
                    }

                    JsonNode delta = choice.path("delta");
                    if (delta.hasNonNull("content")) {
                        String chunk = delta.get("content").asText();
                        if (!chunk.isEmpty()) {
                            contentBuilder.append(chunk);
                            if (onToken != null) {
                                onToken.accept(chunk);
                            }
                        }
                    }

                    // 增量拼装 tool_calls 分片
                    JsonNode toolCallsNode = delta.path("tool_calls");
                    if (toolCallsNode.isArray()) {
                        for (JsonNode tc : toolCallsNode) {
                            int idx = tc.path("index").asInt(0);
                            ToolCallAccumulator acc = toolAccumulators.computeIfAbsent(idx, k -> new ToolCallAccumulator());
                            if (tc.hasNonNull("id") && !tc.get("id").asText().isEmpty()) {
                                acc.id = tc.get("id").asText();
                            }
                            JsonNode fn = tc.path("function");
                            if (fn.hasNonNull("name") && !fn.get("name").asText().isEmpty()) {
                                acc.name.append(fn.get("name").asText());
                            }
                            if (fn.hasNonNull("arguments") && !fn.get("arguments").asText().isEmpty()) {
                                acc.arguments.append(fn.get("arguments").asText());
                            }
                        }
                    }
                }
            }

            List<ToolCall> toolCalls = new ArrayList<>(toolAccumulators.size());
            int seq = 0;
            for (ToolCallAccumulator acc : toolAccumulators.values()) {
                String callId = (acc.id != null && !acc.id.isBlank()) ? acc.id : "call_" + (++seq);
                String args = acc.arguments.isEmpty() ? "{}" : acc.arguments.toString();
                toolCalls.add(new ToolCall(callId, acc.name.toString(), args));
            }

            long durationMs = System.currentTimeMillis() - startMs;
            return new LlmResponse(contentBuilder.toString(), toolCalls, finishReason, durationMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("模型调用被中断", e);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            log.error("[AgentLLM] 流式请求异常", e);
            throw new IllegalStateException("模型服务调用异常: " + e.getMessage(), e);
        }
    }

    private String buildRequestJson(List<AgentMessage> messages, List<Map<String, Object>> toolSchemas) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.resolveModel());
        body.put("temperature", properties.getLlm().getTemperature());
        body.put("stream", true);

        List<Map<String, Object>> serializedMessages = new ArrayList<>(messages.size());
        for (AgentMessage msg : messages) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("role", msg.role());
            item.put("content", msg.content() == null ? "" : msg.content());
            if ("tool".equals(msg.role())) {
                item.put("tool_call_id", msg.toolCallId());
                if (msg.name() != null) {
                    item.put("name", msg.name());
                }
            }
            if (msg.toolCalls() != null && !msg.toolCalls().isEmpty()) {
                List<Map<String, Object>> tcs = new ArrayList<>(msg.toolCalls().size());
                for (ToolCall tc : msg.toolCalls()) {
                    Map<String, Object> fn = new LinkedHashMap<>();
                    fn.put("name", tc.name());
                    fn.put("arguments", tc.argumentsJson() == null ? "{}" : tc.argumentsJson());
                    Map<String, Object> tcMap = new LinkedHashMap<>();
                    tcMap.put("id", tc.id());
                    tcMap.put("type", "function");
                    tcMap.put("function", fn);
                    tcs.add(tcMap);
                }
                item.put("tool_calls", tcs);
            }
            serializedMessages.add(item);
        }
        body.put("messages", serializedMessages);

        if (toolSchemas != null && !toolSchemas.isEmpty()) {
            body.put("tools", toolSchemas);
            body.put("tool_choice", "auto");
        }
        return objectMapper.writeValueAsString(body);
    }

    private static final class ToolCallAccumulator {
        String id;
        final StringBuilder name = new StringBuilder();
        final StringBuilder arguments = new StringBuilder();
    }
}
