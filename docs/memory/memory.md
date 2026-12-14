# 会话记忆

同一用户携带相同的 `conversationId` 追问时，服务端会把最近几轮完整问答放进模型请求。第一次提问可省略该参数，从 SSE 的 `meta` 事件取回新 ID。等上一轮收到 `done` 再追问，即可读到刚才的回答。

| 想了解什么 | 阅读入口 |
| --- | --- |
| 如何发起两轮问答、查询历史和管理会话 | [HTTP 接口与 SSE 事件](api.md) |
| 哪些轮次进入模型，怎样配置 Token 预算 | [短期记忆的加载和写入](short-term.md) |
| 本地数据能保留多久，如何部署和验证 PostgreSQL | [存储与迁移](storage.md) |

## 一次追问如何获得上下文

假设第一轮问“小米手环 11 多少钱？”，助手回答“标准版 249 元，NFC 版 299 元。”。第二轮只问“黑色能刷公交的呢？”，模型收到的消息依次为

```json
[
  {"role":"user","content":"小米手环 11 多少钱？"},
  {"role":"assistant","content":"标准版 249 元，NFC 版 299 元。"},
  {"role":"user","content":"黑色能刷公交的呢？"}
]
```

价格来自演示对话。这里验证的是上下文传递，商品事实仍需由模型或后续检索提供。

```mermaid
sequenceDiagram
    participant C as 客户端
    participant S as 问答服务
    participant D as ConversationStore
    participant M as MemoryService
    participant L as 模型
    C->>S: GET /rag/v3/chat
    S->>D: 校验归属，分配序号，写入 GENERATING
    S-->>C: meta（conversationId、taskId、traceId）
    S->>M: 加载本轮之前的上下文
    M->>D: 查询已完成的历史轮次
    M-->>S: 正序消息列表
    S->>L: 历史消息 + 当前问题
    L-->>S: 流式增量
    S-->>C: thinking / content
    S->>D: 按 taskId 保存正文及终态
    S-->>C: done / cancelled / error（连接可写时）
```

## 代码分层

| 层 | 入口 | 职责 |
| --- | --- | --- |
| 身份和接口 | [ConversationOwner](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/ConversationOwner.java)、[ConversationController](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/ConversationController.java) | 识别当前用户，管理会话、查询历史 |
| 任务与流式输出 | [RagChatServiceImpl](../../rag/src/main/java/org/puregxl/ragent/rag/rag/service/impl/RagChatServiceImpl.java)、[RagChatStream](../../rag/src/main/java/org/puregxl/ragent/rag/rag/service/impl/RagChatStream.java) | 注册任务、累计正文、记录完成或取消状态 |
| 模型输入 | [RagChatPipeline](../../rag/src/main/java/org/puregxl/ragent/rag/rag/pipeline/RagChatPipeline.java)、[MemoryService](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/memory/MemoryService.java) | 读取上下文，将当前问题追加一次 |
| 数据访问 | [ConversationStore](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/ConversationStore.java) | 统一管理会话、轮次、分页和历史查询 |

## 三层记忆的范围

当前版本实现**短期记忆**。同一会话保留的历史记录可以多于模型实际看到的轮次。新会话从空历史开始。

后续可由 `MemoryService` 协调另外两类来源。摘要记忆按会话保存较早轮次的摘要及已覆盖序号，避免与短期窗口重复。长期记忆按用户管理明确且稳定的偏好，跨会话检索时单独控制读取权限和 Token 预算。本版数据库只包含会话及问答轮次。
