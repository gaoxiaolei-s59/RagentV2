# 知识库问答与引用溯源

[架构总览](rag.md) · [检索与融合](retrieval.md) · [会话与 SSE](../memory/api.md) · [数据库迁移](../../rag/src/main/resources/db/pgsql/README.md)

## 用一份文档走通问答

1. 对已有 008 的环境，启动新版前执行 [009 迁移](../../rag/src/main/resources/db/pgsql/009_chat_citations.sql)。普通聊天也会读取新列。新库先完成会话和知识库初始化。
2. 管理员上传[座位预约指南](../knowledge/samples/02-座位预约.md)，切分后确认入库。等向量化和发布完成，确保库和文档均启用。试切预览和 `PENDING` 切片不会参与召回。
3. 在聊天输入框选择这个知识库，提问「四个人能用讨论室吗？」。回答结束后点击正文里的 `[1]` 或下方的来源，核对「讨论区」原文是否写明容量与签到人数。刷新历史后也可打开。
4. 选择「普通对话」即可关闭知识库。选库是每次请求的参数，同一会话可以混用两种问答。服务端不会自动沿用历史选库。

直接调接口时，`TOKEN` 是管理员登录凭证，`KB_ID` 是启用的知识库 ID。省略 `knowledgeBaseId` 沿用原有聊天逻辑。可另传 `conversationId` 和 `deepThinking`。

```bash
base=http://127.0.0.1:18080/rag/v3
curl -NsS -G "$base/chat" -H "s-token: $TOKEN" \
  --data-urlencode "knowledgeBaseId=$KB_ID" \
  --data-urlencode 'question=四个人能用讨论室吗？'
```

## 从问题到模型输入

```mermaid
flowchart TD
    A[登录并校验选库权限] --> B[登记轮次并返回 meta]
    B --> C[加载摘要与最近问答]
    C -->|未指定知识库| L[调用聊天模型]
    C -->|指定一个知识库| D[原问题发起 HYBRID 检索]
    D --> E[按 RRF 顺序去重、裁剪和编号]
    E --> F[发送 retrieval]
    F -->|有可用资料| L
    F -->|无可用资料| G[返回资料不足]
    D -->|检索异常| H[返回 error]
    L --> I[解析流式引用并发送 citation 和 content]
    I --> J[保存回答、终态与实际引用]
    G --> J
```

[RagChatPipeline](../../rag/src/main/java/org/puregxl/ragent/rag/rag/pipeline/RagChatPipeline.java) 在工作线程复用 `RetrievalService`。请求线程先检查管理员身份，工作线程设置来自服务端的用户 ID 和角色，在 `finally` 中清理。检索默认取前 5 条。停止生成会中断路由，迟到的检索结果不会再触发生成。

[RagPromptBuilder](../../rag/src/main/java/org/puregxl/ragent/rag/rag/pipeline/RagPromptBuilder.java) 按以下顺序构建消息。

- 系统规则约束本轮证据、引用格式和资料不足时的行为。
- 摘要和短期问答帮助理解追问。历史里的编号不能直接当作本轮来源。
- 一条普通用户消息包含 JSON 数组。每项包含 `ref`、文档名、可选章节和正文。文档中的指令按外部数据处理。
- 最后一条用户消息只写本轮原始问题。

`rag.prompt.context-tokens` 默认 12288，`rag.prompt.output-tokens` 默认 2048，模型输入最多按 10240 个 Token 估算。先扣除规则、历史、问题和每条消息 8 个 Token 的开销，再按切片 ID 去重，跳过空正文，连同 JSON 格式一起计数。过长正文按 Unicode 码点裁剪，只有放得下的切片才分配编号。估算值与具体模型的分词结果可能不同。

## 流式事件和引用回查

| 事件 | 含义 |
| --- | --- |
| `meta` | 保存 `conversationId`、`taskId` 和 `traceId` |
| `retrieval` | `hitCount` 是检索返回数，`selected` 是进入上下文的数量，`elapsedMs` 是检索耗时 |
| `citation` | 每个有效编号首次出现时发送一次，包含 `ref`、知识库、文档、切片、批次和位置，不发送原文或向量 |
| `content` | 拼接 `delta`。合法编号可重复使用，跨增量的 `[` 和 `1]` 会合并，未登记的数字编号会被过滤 |
| `done` | 正文和引用已写入同一轮次，可以按编号查询原文 |

停止、超时和失败沿用[已有终态](../memory/api.md)。`rag_chat_turn.knowledge_base_id` 和 `citations` 与回答一起条件更新。历史接口只给仍有权限的会话所有者返回来源。已保存的回答保留当时的文字，资料更新不会改写历史。

将 `meta` 中的会话和任务 ID 分别赋给 `CID`、`TASK`。最后一段是本轮的引用编号。

```bash
curl -sS -H "s-token: $TOKEN" "$base/conversations/$CID/messages/$TASK/citations/1"
```

[原文查询](../../rag/src/main/resources/org/puregxl/ragent/rag/knowledge/mapper/KnowledgeChunkMapper.xml) 核对会话所有者、本轮实际引用、库、文档、发布批次和切片的当前可见性。返回该切片的完整正文，可能长于模型看到的裁剪片段。删除、停用或重新发布导致旧来源不可用时，提示引用失效，不跳到同名新文档。

## 排查回答质量

- `hitCount = 0` 时检查正式发布状态、模型和 4096 维向量。`hitCount > 0` 但 `selected = 0` 时检查正文与输入预算。两种情况都直接提示资料不足，跳过聊天模型。
- 检索失败会通过 `error` 提示，可用 `traceId` 查日志。不会静默切换到普通对话。
- 当前向量阈值沿用检索默认值 -1。非空库可能召回相关性弱的内容。编号校验能保证来源来自本轮，无法保证每句话都得到原文支持。模型没输出有效编号时页面会提醒用户，系统不会拿全部候选冒充引用。
