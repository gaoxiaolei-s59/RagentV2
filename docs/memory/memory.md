# 会话记忆

同一用户携带相同的 `conversationId` 追问时，服务端会把最近几轮完整问答放进模型请求。第一次提问可省略该参数，从 SSE 的 `meta` 事件取回新 ID。等上一轮收到 `done` 再追问，即可读到刚才的回答。

| 想了解什么 | 阅读入口 |
| --- | --- |
| 如何发起两轮问答、查询历史和管理会话 | [HTTP 接口与 SSE 事件](api.md) |
| 哪些轮次进入模型，怎样配置 Token 预算 | [短期记忆的加载和写入](short-term.md) |
| 如何压缩较早的历史、失败后如何追赶 | [增量摘要](summary.md) |
| 怎样跨会话保存、修改、删除用户偏好 | [用户画像](profile.md) |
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
    M->>D: 查询用户画像、会话摘要和最近已完成轮次
    M-->>S: 正序消息列表
    S->>L: 历史消息 + 当前问题
    L-->>S: 流式增量
    S-->>C: thinking / content
    S->>D: 按 taskId 保存正文及终态
    opt 首次成功保存非空完整回答
        S->>M: 处理明确的画像指令，提交异步摘要任务
    end
    S-->>C: done / cancelled / error（连接可写时）
```

## 代码分层

| 层 | 入口 | 职责 |
| --- | --- | --- |
| 身份和接口 | [UserContext](../../framework/src/main/java/org/puregxl/ragent/framework/context/UserContext.java)、[ConversationController](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/ConversationController.java) | 识别当前用户，管理会话、查询历史 |
| 任务与流式输出 | [RagChatServiceImpl](../../rag/src/main/java/org/puregxl/ragent/rag/rag/service/impl/RagChatServiceImpl.java)、[RagChatStream](../../rag/src/main/java/org/puregxl/ragent/rag/rag/service/impl/RagChatStream.java) | 注册任务、累计正文、记录完成或取消状态 |
| 模型输入 | [RagChatPipeline](../../rag/src/main/java/org/puregxl/ragent/rag/rag/pipeline/RagChatPipeline.java)、[MemoryService](../../rag/src/main/java/org/puregxl/ragent/rag/rag/core/memory/MemoryService.java) | 读取上下文，将当前问题追加一次 |
| 数据访问 | [ConversationStore](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/ConversationStore.java) | 统一管理会话、轮次、分页和历史查询 |

## 三层记忆的范围

[DefaultMemoryService](../../rag/src/main/java/org/puregxl/ragent/rag/rag/core/memory/DefaultMemoryService.java) 组合以下三类数据。模型只在存在画像或摘要时收到额外的背景消息。背景内容以普通用户消息中的 JSON 传递，系统指令要求只参考相关事实，优先遵循当前问题。

| 记忆 | 范围 | 默认预算 | 来源 |
| --- | --- | --- | --- |
| [短期记忆](short-term.md) | 当前会话 | 6 轮，3000 Token | 最近成功问答的原文 |
| [摘要记忆](summary.md) | 当前会话 | 800 Token | 已退出短期窗口的更早轮次 |
| [用户画像](profile.md) | 当前账号 | 400 Token | 用户明确要求记住或手动设置的字段 |

摘要或画像读取失败时可独立降级。每次新建会话只继承画像，原会话的问答和摘要不会带入。启用前请按[存储说明](storage.md)执行对应建表脚本。
