# Agent 模块

`ragent-agent` 使用 [AgentScope Java](https://github.com/agentscope-ai/agentscope-java) 的 `agentscope-core`。版本由根 POM 的 `agentscope.version` 管理。

`bootstrap` 启动时，`AgentRegistry` 收集所有 `AgentDefinition` Bean。默认没有业务定义，无需配置模型密钥。模块没有开放 HTTP 接口，也没有接管 `/rag/v3/chat` 或现有会话记忆。

## 新增智能体

要给智能体接入知识库，请先看[知识检索工具与会话设计](../docs/rag/agent.md)。下文介绍当前已有的注册和创建机制。

先在 Spring 中提供 AgentScope 的 `io.agentscope.core.model.Model` Bean。当前项目的 `LLMService` 尚未适配该接口。然后在 `org.puregxl.ragent.agent` 或其子包中添加业务定义，例如下面的写作助手。

```java
package org.puregxl.ragent.agent;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import org.springframework.stereotype.Component;

@Component
public class WritingAgentDefinition implements AgentDefinition {
    private final Model model;

    public WritingAgentDefinition(Model model) {
        this.model = model;
    }

    @Override
    public String name() {
        return "writing";
    }

    @Override
    public void configure(ReActAgent.Builder builder) {
        builder.model(model).sysPrompt("用中文润色用户提供的段落，保留原意。");
    }
}
```

名称区分大小写，重复、空白或首尾含空白的名称会导致启动失败。定义通常是单例，避免在定义中保存用户消息、会话记忆和有状态工具。每次创建都会调用 `configure`，可在这里为实例配置独立的工具和记忆。

## 调用与释放

在业务服务中注入 `AgentRegistry`，使用 `registry.names()` 查看已注册的名称。以下同步调用示例使用 `io.agentscope.core.ReActAgent`、`io.agentscope.core.message.Msg` 和 `java.time.Duration`。

```java
try (ReActAgent agent = registry.create("writing")) {
    Msg reply = agent.call("请润色这段文字。").block(Duration.ofSeconds(30));
    return reply.getTextContent();
}
```

每次 `create` 都返回新的 `ReActAgent`。异步调用应在响应完成、出错或取消后释放实例，避免返回尚未执行的响应流时提前关闭。

## 验证

在项目根目录使用 JDK 17 运行 `mvn -pl agent -am test`。测试用模拟模型执行 AgentScope 的真实调用流程，无需访问外部模型。
