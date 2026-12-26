package com.lqzc.agent.tool;

import com.lqzc.agent.model.AgentRole;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 统一工具注册中心（RBAC 动态能力装配层）。
 * <p>
 * 三层权限硬隔离的第二层：
 * <ul>
 *   <li>对外暴露给 LLM 的 {@code tools[]} 仅包含当前角色授权的工具子集；</li>
 *   <li>即使模型通过 Prompt 注入强行编造了未授权的工具名，{@link #requireAuthorized(String, AgentRole)} 也会在后端硬拒绝。</li>
 * </ul>
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "lqzc.agent", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AgentToolRegistry {

    private final Map<String, AgentTool> toolsByName = new LinkedHashMap<>();

    public AgentToolRegistry(List<AgentTool> tools) {
        if (tools != null) {
            for (AgentTool tool : tools) {
                toolsByName.put(tool.name(), tool);
            }
        }
    }

    /** 列出当前角色可见的全部工具 */
    public List<AgentTool> listForRole(AgentRole role) {
        return toolsByName.values().stream()
                .filter(t -> t.allowedRoles().contains(role))
                .toList();
    }

    /** 导出供 LLM 使用的 OpenAI tools JSON Schema（已按角色裁剪） */
    public List<Map<String, Object>> schemasForRole(AgentRole role) {
        return listForRole(role).stream()
                .map(AgentTool::toOpenAiToolSchema)
                .toList();
    }

    public Optional<AgentTool> find(String name) {
        return Optional.ofNullable(toolsByName.get(name));
    }

    /** 强校验工具存在且当前角色有权调用，防止越权执行 */
    public AgentTool requireAuthorized(String name, AgentRole role) {
        AgentTool tool = toolsByName.get(name);
        if (tool == null) {
            throw new IllegalArgumentException("未知工具: " + name);
        }
        if (!tool.allowedRoles().contains(role)) {
            throw new SecurityException("当前角色无权调用工具: " + name);
        }
        return tool;
    }

    public Collection<AgentTool> allTools() {
        return toolsByName.values();
    }
}
