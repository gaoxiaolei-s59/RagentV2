# RAG 与 Agent 如何共用知识库

**当前进度**　第四阶段已接入问题重写、精排与低相关拒答。管理员在 `/rag/v3/chat` 指定 `knowledgeBaseId` 即可使用[单库混合检索、上下文构建和引用溯源](chat.md)。省略该参数保留普通对话。下文的统一模式路由和 Agent 工具属于后续设计。

| 想了解什么 | 阅读入口 |
| --- | --- |
| 当前应用如何部署，任务、数据和会话如何流转 | [系统架构设计](../architecture.md) |
| 从哪里取得可检索的正式切片 | [文档切块与向量化](../knowledge/chunking.md) |
| 问题如何命中切片，来源如何进入回答 | [在线检索与引用](retrieval.md) |
| Agent 如何调用同一个检索服务，用户中途停止怎么办 | [Agent 工具与会话](agent.md) |
| 当前会话如何保存历史和摘要 | [会话记忆](../memory/memory.md) |

## 从同一个问题看三种模式

假设已经发布[海岬图书馆座位预约指南](../knowledge/samples/02-座位预约.md)，用户问「我们四个人想一起讨论，去几楼？能坐得下吗？」

| 模式 | 谁决定是否检索 | 这轮应该发生什么 |
| --- | --- | --- |
| `CHAT` 普通对话 | 不访问知识库 | 可以结合已有对话交流。没有相关历史时，不能声称查过图书馆规定 |
| `RAG` 知识库问答 | 服务按固定步骤检索 | 查到「选择区域 > 讨论区」，回答三楼西侧、每间可容纳 6 人，并给出来源 |
| `AGENT` 智能体 | 模型在授权工具范围内选择 | 可调用知识检索工具。如果追问「明晚还有空房吗」，还需要实时余量工具。仅凭指南只能说明容量和预约规则 |

三种模式共用同一个会话。**检索服务返回证据，调用方决定下一步。** RAG 可以直接据此回答，Agent 可以继续查别的资料或调用业务工具。一次工具调用不会新增一轮聊天。

## 目标调用关系

下图的箭头表示运行时调用。当前先打通中间的 RAG 分支，等 Agent 接入时再引入执行器路由。

```mermaid
flowchart TD
    U[用户提问] --> S[认证、创建轮次、注册取消任务]
    S --> M[加载会话记忆，构建本轮上下文]
    M --> D{对话模式}
    D -->|CHAT| C[普通对话]
    D -->|RAG| R[RagChatPipeline]
    D -->|AGENT| A[AgentScope]
    R --> Q[RetrievalService]
    A --> T[KnowledgeSearchTool]
    T --> Q
    A --> B[其他已授权工具]
    B --> A
    Q -->|VECTOR 或 HYBRID| V[问题向量化与 pgvector 查询]
    Q -->|KEYWORD 或 HYBRID| K[PostgreSQL 全文检索]
    V -->|HYBRID| F[RRF 融合与可见性复查]
    K -->|HYBRID| F
    F --> H[带来源的命中切片]
    V -->|VECTOR| H
    K -->|KEYWORD| H
    H -->|RAG| P[组装参考资料和问题]
    H -->|工具结果| A
    C --> L[LLMService]
    P --> L
    L --> O[统一 SSE 输出与轮次保存]
    A -->|最终回答| O
```

## 代码放在哪里

当前 [RagChatServiceImpl](../../rag/src/main/java/org/puregxl/ragent/rag/rag/service/impl/RagChatServiceImpl.java) 管理登录用户、会话和任务，[RagChatPipeline](../../rag/src/main/java/org/puregxl/ragent/rag/rag/pipeline/RagChatPipeline.java) 负责加载历史、按需检索和发起生成。[AgentRegistry](../../agent/src/main/java/org/puregxl/ragent/agent/AgentRegistry.java) 已能按名称创建智能体。两者都由 `bootstrap` 加载。

| 模块 | 职责与接入计划 | 依赖边界 |
| --- | --- | --- |
| `framework` | 已在 `org.puregxl.ragent.framework.retrieval` 定义 `RetrievalService` 和请求、命中、结果 DTO | 公共类型只表达查询和证据，不引入 AgentScope、MyBatis 实体或 SSE |
| `rag` | 已在 `rag.core.retrieval` 实现检索，在 `knowledge` 的 Mapper XML 中写向量和关键词查询 | 复用 `infra` 的模型客户端。Prompt 组装和生成留在问答链路 |
| `agent` | 在 `agent.tool` 增加 `KnowledgeSearchTool`，按请求绑定权限与取消信号 | 接入时增加对 `framework` 的依赖，通过接口检索，无需依赖 `rag` |
| `bootstrap` | 装配实现和执行器，校验已启用模式的依赖 | 保持 `rag` 与 `agent` 互不依赖 |

当前 `StreamCallback` 和 `StreamCancellationHandle` 位于 `infra`。将来若在 `framework` 定义 `ChatExecutor`，应把共享的输出和取消协议一并下沉，或由 `bootstrap` 做适配。避免从 `framework` 反向依赖 `infra`。

## 分阶段实现

| 阶段 | 交付内容 | 验收方式 |
| --- | --- | --- |
| 1. 检索服务（已完成） | 管理员按问题向量查询单个知识库的正式切片 | 独立调用可命中讨论区，禁用或无权访问的资料不会出现 |
| 2. 混合召回（已完成） | 抽象 Retriever，接入 PostgreSQL 关键词检索与 RRF | 编号整词匹配，两路重复切片合并，可查看各路名次与得分 |
| 3. [基础 RAG](chat.md)（已完成） | 接入现有 Pipeline，组装参考资料、控制 Token、返回来源 | 同一个问题能回答容量并定位原文，原有普通聊天和停止接口仍可用 |
| 4. 检索优化（已接入） | 追问重写、Qwen3 精排和相关性过滤 | 对比追问、精确编号和无关问题的命中情况与耗时 |
| 5. 模式路由 | 抽取 `ChatExecutor`，统一加载历史、注册任务和保存结果 | 切换模式时历史连续，当前问题只进入模型一次 |
| 6. Agent 接入 | 适配模型、知识工具、事件和取消 | 同一轮多次调用工具只产生一个对话终态，取消后不再启动新工具 |
| 7. 评测与扩展 | 串联检索、工具、生成的 Trace，按需要扩展 Agent 专属记忆 | 能从一次回答追溯到命中来源、各步耗时和失败位置 |

问答的 `retrieval` 事件分别记录重写、召回和精排耗时，详细配置与校准方法见[知识库问答](chat.md)。
