package org.puregxl.ragent.agent;

import io.agentscope.core.ReActAgent;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 启动时收集并校验业务定义，允许没有任何定义。只保存定义，避免跨请求复用智能体的记忆。
 */
@Component
public class AgentRegistry {

    private final Map<String, AgentDefinition> definitions;

    public AgentRegistry(List<AgentDefinition> definitions) {
        Map<String, AgentDefinition> registered = new TreeMap<>();
        for (AgentDefinition definition : definitions) {
            String name = definition.name();
            if (name == null || name.isBlank() || !name.equals(name.strip())) {
                throw new IllegalArgumentException("Agent 名称不能为空或包含首尾空白");
            }
            if (registered.putIfAbsent(name, definition) != null) {
                throw new IllegalArgumentException("Agent 名称重复，无法注册 " + name);
            }
        }
        this.definitions = Collections.unmodifiableMap(registered);
    }

    /** 按名称排序返回已注册的智能体名称，调用方不可修改。 */
    public Set<String> names() {
        return definitions.keySet();
    }

    /** 每次创建独立实例，调用方负责在调用结束后关闭实例。 */
    public ReActAgent create(String name) {
        AgentDefinition definition = name == null ? null : definitions.get(name);
        if (definition == null) {
            throw new IllegalArgumentException("未注册的 Agent " + name);
        }
        ReActAgent.Builder builder = ReActAgent.builder();
        definition.configure(builder);
        return builder.name(name).build();
    }
}
