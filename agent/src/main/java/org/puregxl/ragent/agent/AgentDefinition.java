package org.puregxl.ragent.agent;

import io.agentscope.core.ReActAgent;

/**
 * 将业务智能体定义注册为 Spring Bean，供 {@link AgentRegistry} 按名称创建实例。
 * 定义通常由多个请求共享，不能在成员变量中保存用户或会话状态。
 */
public interface AgentDefinition {

    /** 返回稳定、唯一的业务名称，调用方使用该名称选择智能体。 */
    String name();

    /**
     * 为本次创建配置模型、系统提示词和可选工具。注册表统一设置名称并完成构建。
     * 有会话状态的对象应在这里按实例创建。
     */
    void configure(ReActAgent.Builder builder);
}
