# Agent 工具与会话

[返回架构总览](rag.md) · [检索服务约定](retrieval.md) · [AgentScope 注册示例](../../agent/README.md)

**现有能力**　`AgentDefinition` 描述如何构建智能体，`AgentRegistry.create(name)` 为每次调用创建独立实例。项目还需要提供 AgentScope 的模型适配、工具绑定和流式输出适配。下文是接入设计。

## 一次跨模式追问

第一轮用户在 RAG 模式问「四个人能去哪里讨论？」。系统从[座位预约指南](../knowledge/samples/02-座位预约.md)查到三楼西侧的讨论室可以容纳 6 人。用户切换到 Agent 模式，沿用同一个 `conversationId` 追问「那明晚还有空房吗？几点能约？」

```mermaid
sequenceDiagram
    participant U as 用户
    participant S as 对话服务
    participant A as 本轮 Agent
    participant T as KnowledgeSearchTool
    participant R as RetrievalService
    U->>S: 那明晚还有空房吗？几点能约？
    S->>S: 创建新轮次，加载同一用户的历史
    S->>A: 历史、当前问题、本轮可用工具
    A->>T: 查询讨论室预约开放时间
    T->>R: 使用服务端绑定的用户和知识库范围
    R-->>T: 开放时间、闭馆规则和来源
    T-->>A: 返回带引用编号的证据
    alt 有授权的余量工具
        A->>A: 查询目标日期和区域的实时余量
    else 只有知识检索工具
        A->>A: 说明无法确认实时空房
    end
    A-->>S: 最终回答和引用
    S-->>U: 流式输出并结束本轮
```

指南写明通常在每天 20:00 开放次日名额，周一闭馆，周日晚上只开放下周二的名额。Agent 需要结合目标日期判断规则是否适用。**开放预约的时间和当前是否有空房是两个问题。** 实时余量工具仅为示例，当前项目没有接入预约系统。

## 工具如何复用检索

计划给 Agent 暴露 `knowledge_search(query)`。模型只选择查询内容，例如「讨论室预约开放时间和周一闭馆规则」。`KnowledgeSearchTool` 负责以下工作。

1. 从本轮上下文取得已认证的用户、允许查询的知识库、剩余时间和取消信号。工具参数不能替换这些值。
2. 调用同一份 `RetrievalService.retrieve(request)`。把命中正文、章节或页码和本轮来源编号交给 Agent。零命中、无权限和服务不可用要能区分，禁止因无权限而自动扩大范围。
3. 在本轮内按文档、批次和切片 ID 复用引用编号。多次调用时限制作业总时长、工具次数和证据 Token 数，给最终回答留出预算。

工具不调用 `RagChatPipeline.execute`。该方法会再次加载历史并生成完整回答，容易让一次检索变成嵌套问答。工具只返回检索证据，后续是否搜索、查余量或回答由 Agent 决定。

## 哪些状态可以共享

| 生命周期 | 保存内容 | 负责组件 |
| --- | --- | --- |
| 应用 | Agent 名称、构建方式、无状态服务 | [AgentDefinition](../../agent/src/main/java/org/puregxl/ragent/agent/AgentDefinition.java)、[AgentRegistry](../../agent/src/main/java/org/puregxl/ragent/agent/AgentRegistry.java) |
| 用户会话 | 已完成问答、摘要、轮次终态 | [会话存储与记忆](../memory/memory.md) |
| 单次提问 | `taskId`、`traceId`、序号、历史快照、授权范围、来源映射 | 计划中的 `ChatContext` 和现有任务管理器 |
| 单次 Agent 执行 | Agent 实例、工具绑定、本轮中间结果和剩余预算 | 计划中的 `AgentChatExecutor`，完成、失败或取消时释放 |

现有 `AgentDefinition.configure(builder)` 只接收构建器。接入个性化工具时，需要让创建流程显式接收本轮上下文，或传入本轮工具工厂。禁止把用户身份、工具结果或会话历史存进单例定义。

模式切换后，先由统一入口调用一次 [MemoryService](../../rag/src/main/java/org/puregxl/ragent/rag/rag/core/memory/MemoryService.java)，再交给对应执行器。迁移时移除 Pipeline 内重复的历史加载。只有原始提问和最终回答进入会话记忆。工具调用保留必要的追踪信息，原始工具结果不进入长期对话历史。未来用户画像可由 Agent 单独管理。

## 流式输出和停止生成

沿用 [RagChatStream](../../rag/src/main/java/org/puregxl/ragent/rag/rag/service/impl/RagChatStream.java) 的轮次保存逻辑和 [ChatTask](../../rag/src/main/java/org/puregxl/ragent/rag/rag/task/ChatTask.java) 的单次终态控制。模型或工具都不能单独结束 SSE。

| 事件 | 状态 | 用途 |
| --- | --- | --- |
| `meta` | 已有 | 关联会话、追踪和任务 ID |
| `thinking`、`content` | 已有 | 展示模型返回的增量，工具原始输出不混入回答正文 |
| `retrieval`、`citation` | 拟新增 | 检索耗时、命中数量及可访问的资料来源 |
| `tool_start`、`tool_end` | 拟新增 | 用调用 ID 配对工具名称、结果状态和耗时 |
| `done`、`cancelled`、`error` | 已有 | 同一轮只能进入一个终态，连接可写时发送 |

用户调用 `POST /rag/v3/chat/stop` 时，沿用任务归属检查。Agent 执行器需要提供一个覆盖**整轮执行**的取消句柄，将取消传递给当前模型请求和正在运行的工具。对于不能立即中止的调用，丢弃迟到结果，停止后续调度。等待流结束、异常或取消时释放实例，避免刚返回异步流就关闭 Agent。

## 接入验收

- 同一会话从 RAG 切到 Agent 能理解「那」的含义。不同用户即使使用相同的会话 ID 也读不到对方历史。
- 一轮内查询两次知识库，保存一次最终回答。重复命中同一切片时引用编号保持一致。
- 在首次工具调用前、调用中、模型输出中分别停止。检查后续工具未启动，终态只保存一次，Agent 实例已释放。
- 模型适配或业务 Agent 未配置时，普通对话和知识库问答仍可工作。显式选择不可用的 Agent 时返回可识别的错误。
