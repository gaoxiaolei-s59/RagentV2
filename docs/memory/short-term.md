# 短期记忆

[返回记忆总览](memory.md) · [接口](api.md) · [存储](storage.md)

## 读取规则

[ShortTermMemoryService](../../rag/src/main/java/org/puregxl/ragent/rag/rag/core/memory/ShortTermMemoryService.java) 负责选择最近完整轮次，[DefaultMemoryService](../../rag/src/main/java/org/puregxl/ragent/rag/rag/core/memory/DefaultMemoryService.java) 实现 `MemoryService.load(key, currentSequence)`。请求线程先解析用户身份，异步线程只使用已确定的归属和会话 ID。

1. 仅查当前用户、当前会话内 `sequence < currentSequence` 且 `status = COMPLETED`、正文非空的轮次。首轮直接返回空列表。
2. 从最近的完整轮次向前取，最多读取 `max-rounds` 轮。每轮是一条用户消息加一条助手正文。
3. 用 `TokenCounterService` 分别估算问题和正文的 Token 数。下一整轮放不下或无法估算时停止，保留最近的连续完整轮次。
4. 排除已被本次所用摘要覆盖的轮次，再按时间正序交给 Pipeline。Pipeline 在最后追加本轮问题，再将本轮的 `deepThinking` 传给模型路由。

例如最近三轮从旧到新占 100、700、500 Token。预算为 1000 时，只保留最近的 500 Token。遇到 700 Token 的一轮即停止。最新一轮自身已超预算时，本次不注入短期原文，仍可使用画像和已有摘要。

## 配置与观测

配置位于 [application.yml](../../bootstrap/src/main/resources/application.yml)。

```yaml
rag:
  memory:
    short-term:
      max-rounds: 6
      max-tokens: 3000
```

两个限制同时生效。任意一项设为 0 可关闭短期原文注入，历史仍正常保存。负值会导致应用启动失败。预算按历史正文估算，模型协议、当前问题、其他上下文与生成输出需要另留空间。

将 `logging.level.org.puregxl.ragent.rag.rag.core.memory` 设为 `DEBUG` 可查看读取序号、入选轮次、估算 Token 和耗时。排查某次回答时，可从 [历史接口](api.md#查询历史) 获取 `traceId`，在问答结束日志中查询同一轮。

## 写入与并发

每次提问都会分配一个独立的 `taskId` 和会话内递增的 `sequence`。请求按开始顺序编号。两次提问并发时，第二轮读取历史的那一刻，第一轮若仍在生成就会被跳过。两轮可以按相反顺序完成，各自的正文仍按任务 ID 写回原轮次。

| 状态 | 触发条件 | 历史正文 | 后续模型输入 |
| --- | --- | --- | --- |
| `GENERATING` | 已写入问题，排队或生成中 | 空字符串 | 跳过 |
| `COMPLETED` | 模型正常结束 | 完整正文 | 有正文且在预算内时加载 |
| `CANCELLED` | 主动停止或服务端感知连接断开 | 已累计的部分 | 跳过 |
| `TIMEOUT` | SSE 超时 | 已累计的部分 | 跳过 |
| `FAILED` | 路由、模型、读取记忆或提交任务失败 | 已累计的部分 | 跳过 |

用户画像和会话摘要的预算分别配置，详见[画像](profile.md)和[摘要](summary.md)。

`RagChatStream` 只拼接 `content`，`thinking` 仅转发。终态由 `ChatTask.finish()` 原子判定，存储再次限制仅更新 `GENERATING`。正常回答先保存再发 `done`，保存异常时发送 `error`。若进程崩溃或终态写入失败，数据库中可能留下 `GENERATING` 记录，后续记忆会跳过它们。

## 回归验证

使用 JDK 17 和[独立 PostgreSQL 测试库](storage.md#初始化-postgresql)。将 `PGSQL_URL`、`PGSQL_USERNAME`、`PGSQL_PASSWORD` 指向已初始化的测试库。HTTP 测试通过真实登录接口访问，并写入随机测试账号和会话，只能使用可丢弃的测试库。

```bash
RAG_TEST_PGSQL_URL="$PGSQL_URL" mvn -pl bootstrap -am -Dmemory.pgsql.test=true \
  -Dtest='ProfileCommandTest,ShortTermMemoryTest,RagChatStreamTest,ConversationPgsqlIntegrationTest,ModulesIntegrationTest*' \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

短期记忆和流式回调测试用 `-Dmemory.pgsql.test=true` 启用，测试事务结束后回滚。设置 `RAG_TEST_PGSQL_URL` 后还会执行跨线程 HTTP 测试，验证登录、退出、跨账号隔离、历史恢复与停止生成。模型端使用本地模拟服务。
