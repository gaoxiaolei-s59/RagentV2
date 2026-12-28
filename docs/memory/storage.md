# 会话存储与迁移

[返回记忆总览](memory.md) · [短期记忆](short-term.md) · [接口](api.md)

## 会话归属与存储

默认启用 `pgsql`。会话统一由 [PostgresConversationStore](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/PostgresConversationStore.java) 通过 MyBatis-Plus 读写，记录保留到用户删除为止。短期记忆的窗口只限制模型输入，不删除更早的历史。

`rag_conversation.owner_id` 直接保存 `t_user.id`。会话接口和停止生成接口使用 `UserContext.getUserId()` 读取当前用户 ID。问答请求在线程切换前把用户 ID 和会话 ID 封装为 `ConversationKey`，供异步生成、短期记忆和结果回写共用。

重新登录后可以继续同一账号的历史对话。旧库若有 `user:<id>` 格式的记录，需核对用户归属并迁移为原始 ID 后才能访问。匿名记录不会自动归入任何账号。

## 初始化 PostgreSQL

在目标业务库使用有建表权限的业务角色执行，项目默认库为 `ragent_v2`。SQL 由部署者手动运行。缺少摘要表时补执行 003。已有 002 和 003 的环境仍需执行 009。新环境可先阅读[基础库初始化说明](../../rag/src/main/resources/db/pgsql/README.md)。

```bash
psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 -1 -f rag/src/main/resources/db/pgsql/002_create_conversation.sql
psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 -f rag/src/main/resources/db/pgsql/002_verify_conversation.sql
psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 -1 -f rag/src/main/resources/db/pgsql/003_create_memory.sql
psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 -f rag/src/main/resources/db/pgsql/003_verify_memory.sql
psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 -1 -f rag/src/main/resources/db/pgsql/009_chat_citations.sql
psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 -f rag/src/main/resources/db/pgsql/009_verify_chat_citations.sql
```

[建表 SQL](../../rag/src/main/resources/db/pgsql/002_create_conversation.sql) 可重复执行。已有同名对象时，使用[验证 SQL](../../rag/src/main/resources/db/pgsql/002_verify_conversation.sql) 核对结构。执行 009 后新增 `knowledge_base_id` 与 `citations`，总计 15 列。仅执行 002 时预期 13 列（会话 5 列、问答轮次 8 列）、5 个索引，最后一条查询返回 0 行。本次无需种子数据、额外扩展或业务配置表记录。

[003 建表脚本](../../rag/src/main/resources/db/pgsql/003_create_memory.sql) 只创建 `rag_conversation_summary`，不回填旧聊天。[核验脚本](../../rag/src/main/resources/db/pgsql/003_verify_memory.sql) 应返回 6 个字段、2 个外键，最后一条查询应为空。

已有摘要表的环境无需迁移。旧版创建的 `rag_user_profile` 表及数据可以原样保留。当前 RAG 不再读写该表，003 回滚脚本也不会删除它。

## 表与事务

| 表 | 键及索引 | 用途 |
| --- | --- | --- |
| `rag_conversation` | `id` 主键，`(owner_id, updated_at DESC, id)` 索引 | 标题、归属、最后分配序号、列表排序 |
| `rag_chat_turn` | `(conversation_id, seq)` 主键，`task_id` 唯一，已完成且有正文的部分索引 | 一行保存一轮问题和回答，按任务回写，按序号读取 |
| `rag_conversation_summary` | `conversation_id` 主键，`last_task_id` 关联来源轮次 | 增量摘要及覆盖序号，随会话删除 |

[ConversationMapper](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/mapper/ConversationMapper.java) 和 [ChatTurnMapper](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/mapper/ChatTurnMapper.java) 继承 MyBatis-Plus 的 `BaseMapper`，由框架生成增删改查语句。分页复用 PostgreSQL 分页插件，短期记忆仅查询窗口内的记录，跳过总数统计。轮次表保留复合主键，实体使用唯一列 `task_id` 作为单行标识。

每次提问按会话 ID 和所有者调用 `setIncrBy` 递增 `last_seq`，在事务持有行锁期间读取序号并写入 `GENERATING` 轮次。若未命中会话，则尝试以序号 1 建立会话。并发建会话遇到主键冲突时，先回滚到插入前的保存点，再按会话 ID 和所有者重试递增。模型调用在事务外运行。

查询历史、读取记忆和回写终态时，归属校验与轮次操作在同一个可重复读事务中完成。删除会话时外键级联删除所有轮次，迟到的终态回调只做更新，无法重建被删除的记录。

## 独立测试与回滚

使用有创建 schema 权限的测试角色，运行

```bash
mvn -pl bootstrap -am -Dmemory.pgsql.test=true -Dtest=ConversationPgsqlIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test
```

[集成测试](../../bootstrap/src/test/java/org/puregxl/ragent/bootstrap/conversation/ConversationPgsqlIntegrationTest.java) 将事务内的搜索路径设为随机新建的 schema，验证建表、读写、身份隔离、终态保护、分页及删除。Spring 在测试结束后回滚整个事务。

回退前停止依赖新表的应用，优先保留数据。确认已备份且允许清除数据时，先执行 [003 回滚](../../rag/src/main/resources/db/pgsql/003_rollback_memory.sql) 删除会话摘要。仅当需要删除所有原始会话与问答时再执行 [002 回滚](../../rag/src/main/resources/db/pgsql/002_rollback_conversation.sql)。
