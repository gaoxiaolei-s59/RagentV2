# 会话接口与 SSE 事件

[返回记忆总览](memory.md) · [短期记忆](short-term.md) · [存储](storage.md)

## 登录

先使用已有账号调用 [登录接口](../../system/README.md)，再把返回的 `data.token` 放入 `s-token` 请求头。会话管理、SSE 问答、停止生成和退出登录都使用该凭证。用户身份由后端解析，客户端无需传用户 ID。未登录或凭证失效会在建立 SSE 前返回 HTTP 401 和 JSON 错误信息。

## 两轮问答示例

启动应用和模型服务后，在 Bash 或 Zsh 中运行以下命令。请将登录接口返回的凭证赋给当前终端的 `TOKEN` 变量，示例依赖 `jq`。

```bash
base=http://127.0.0.1:18080/rag/v3
client=(curl -sS -H "s-token: ${TOKEN:?请先登录}")
id=$("${client[@]}" -X POST "$base/conversations" -H 'Content-Type: application/json' \
  -d '{"title":"手环选购"}' | jq -er '.data')

"${client[@]}" -N -G "$base/chat" --data-urlencode "conversationId=$id" \
  --data-urlencode 'question=我正在看小米手环11，NFC版的价格是299元。'
"${client[@]}" -N -G "$base/chat" --data-urlencode "conversationId=$id" \
  --data-urlencode 'question=刚才提到的NFC版多少钱？'
"${client[@]}" "$base/conversations/$id/messages?pageNum=1&pageSize=10"
```

也可直接从 `GET /rag/v3/chat` 开始。省略 `conversationId` 会创建新会话，前端保存首个 `meta` 的 `conversationId` 供下次提问使用。

## 接口一览

| 方法与路径 | 输入 | 成功结果 |
| --- | --- | --- |
| `POST /rag/v3/conversations` | 可省略请求体，或发送 JSON `{"title":"手环选购"}` | `data` 是会话 ID 字符串。无请求体时标题为“新会话” |
| `GET /rag/v3/conversations` | 查询参数 `pageNum`、`pageSize` | `data` 是当前用户的会话分页，最近更新优先 |
| `GET /rag/v3/conversations/{id}/messages` | 路径中的会话 ID，查询参数同上 | `data` 按完整轮次分页，最新轮次优先 |
| `PUT /rag/v3/conversations/{id}` | 必填 JSON `{"title":"新的标题"}` | `data` 为空 |
| `DELETE /rag/v3/conversations/{id}` | 会话 ID | 删除会话和全部轮次，`data` 为空 |
| `GET /rag/v3/chat` | 查询参数 `question`、`conversationId`、`deepThinking`、可选 `knowledgeBaseId` | SSE 流 |
| `GET /rag/v3/conversations/{id}/messages/{taskId}/citations/{ref}` | 本轮引用编号 | 校验管理员、归属和版本后返回原文切片 |
| `POST /rag/v3/chat/stop` | 必填查询参数 `taskId` | 重复停止也成功，`data` 为空 |

所有 JSON 请求体的媒体类型为 `application/json`。标题须为 1 至 128 个字符，纯空白无效。分页默认 `pageNum=1`、`pageSize=10`，页码从 1 开始，每页 1 至 100 条。删除会话会移除历史，正在运行的生成任务通过停止接口单独取消。

## JSON 返回结构

普通接口复用 `Result<T>`。成功时 `code` 为字符串 `"0"`，失败时检查 `code` 和 `message`。以下为会话列表示例，`requestId` 可为空。

```json
{
  "code": "0",
  "message": null,
  "requestId": null,
  "success": true,
  "data": {
    "pageNum": 1,
    "pageSize": 10,
    "total": 1,
    "records": [
      {"conversationId":"conv-1","title":"手环选购","updatedAt":"2026-12-14T12:00:00Z"}
    ]
  }
}
```

## 查询历史

历史接口的分页结构与会话列表相同，`total` 按轮次统计。前端按 `sequence` 升序展示时，将每条记录拆成用户问题和助手回答。[知识库问答](../rag/chat.md)的管理员历史还包含字符串 `knowledgeBaseId` 和实际使用的 `citations`。下面是普通问答示例。

```json
{
  "sequence": 2,
  "taskId": "task-2",
  "traceId": "trace-2",
  "question": "刚才提到的NFC版多少钱？",
  "answer": "299 元。",
  "status": "COMPLETED",
  "createdAt": "2026-12-14T12:00:00Z"
}
```

`sequence` 是会话内轮次序号，`createdAt` 是发起时间。状态可能为 `GENERATING`、`COMPLETED`、`CANCELLED`、`FAILED`、`TIMEOUT`。生成过程中通过 SSE 读取增量，终态时一次写入正文。见[写入与并发](short-term.md#写入与并发)。

## 流式问答

`question` 必填，非空白且最多 500 字符。`conversationId` 可省略，最多 128 字符。首次使用未占用的 ID 时自动创建会话，标题取问题前 32 个 Unicode 码点。`deepThinking` 默认 `false`，设为 `true` 需要有支持思考的模型。响应类型为 `text/event-stream`。

| 事件 | data 示例 | 客户端处理 |
| --- | --- | --- |
| `meta` | `{"conversationId":"conv-1","taskId":"task-2","traceId":"trace-2"}` | 保存三个 ID。会话 ID 用于追问，任务 ID 用于停止，追踪 ID 用于排查 |
| `retrieval` | `{"knowledgeBaseId":"42","mode":"HYBRID","rewritten":true,"hitCount":15,"relevantCount":4,"selected":3,"rewriteMs":200,"recallMs":86,"rerankMs":110,"elapsedMs":396}` | 仅选库后返回，展示检索耗时和入选数量 |
| `citation` | `{"ref":1,"documentName":"预约指南","chunkId":"901"}`（节选） | 按轮次登记来源，回答保存后用编号打开原文 |
| `thinking` | `{"delta":"分析中"}` | 可选的思考增量，仅本次展示 |
| `content` | `{"delta":"299 元"}` | 按到达顺序拼接正文 |
| `done` | `{"elapsedMs":845}` | 回答完成，停止监听 |
| `cancelled` | `{"taskId":"task-2","elapsedMs":320}` | 保留已有正文，停止监听 |
| `error` | `{"message":"暂时无法生成回答，请稍后重试"}` | 显示异常并停止监听。归属校验或建会话失败时可早于 `meta` |

主动停止时，从另一个请求调用 `POST /rag/v3/chat/stop?taskId=task-2`。使用原问答身份，保持原流打开以接收终态。连接已断开或超时后，客户端可重新查询历史确认状态。
