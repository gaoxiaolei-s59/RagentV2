# 会话存储与迁移

[返回记忆总览](memory.md) · [短期记忆](short-term.md) · [接口](api.md)

## 选择存储

| 环境 | 实现 | 数据生命周期 |
| --- | --- | --- |
| 默认，未启用 `pgsql` | [InMemoryConversationStore](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/InMemoryConversationStore.java) | 单进程缓存，重启清空。最多 500 个会话，每个会话最多 200 轮 |
| `pgsql` | [PostgresConversationStore](../../rag/src/main/java/org/puregxl/ragent/rag/conversation/PostgresConversationStore.java) | 复用已有 PostgreSQL 数据源。会话及历史保存至显式删除 |

内存达到上限时优先淘汰最久未更新的空闲会话，单个会话达到上限时淘汰最早的已结束轮次。全部记录都在生成时，拒绝新增。模型窗口的轮数与存储容量独立。

## 初始化 PostgreSQL

在目标业务库使用有建表权限的业务角色执行，项目默认库为 `ragent_v2`。SQL 由部署者手动运行。已有知识库与用户表的环境只需新增本次两张表。新环境可先阅读[基础库初始化说明](../../rag/src/main/resources/db/pgsql/README.md)。

```bash
psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 -1 -f rag/src/main/resources/db/pgsql/002_create_conversation.sql
psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 -f rag/src/main/resources/db/pgsql/002_verify_conversation.sql
```

[建表 SQL](../../rag/src/main/resources/db/pgsql/002_create_conversation.sql) 可重复执行。已有同名对象时，使用[验证 SQL](../../rag/src/main/resources/db/pgsql/002_verify_conversation.sql) 核对结构。预期 12 列、5 个索引，最后一条查询返回 0 行。本次无需种子数据、额外扩展或业务配置表记录。

## 表与事务

| 表 | 键及索引 | 用途 |
| --- | --- | --- |
| `rag_conversation` | `id` 主键，`(owner_id, updated_at DESC, id)` 索引 | 标题、归属、最后分配序号、列表排序 |
| `rag_chat_turn` | `(conversation_id, seq)` 主键，`task_id` 唯一，已完成且有正文的部分索引 | 一行保存一轮问题和回答，按任务回写，按序号读取 |

首次提问使用 UPSERT 创建会话或递增 `last_seq`。冲突分支检查所有者，分配序号和写入 `GENERATING` 在同一短事务内完成。模型调用在事务外运行。删除会话时外键级联删除所有轮次，迟到的终态回调只做更新，无法重建被删除的记录。

## 独立测试与回滚

使用有创建 schema 权限的测试角色，运行

```bash
mvn -pl bootstrap -am -Dmemory.pgsql.test=true -Dtest=ConversationPgsqlIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test
```

[集成测试](../../bootstrap/src/test/java/org/puregxl/ragent/bootstrap/conversation/ConversationPgsqlIntegrationTest.java) 将事务内的搜索路径设为随机新建的 schema，验证建表、读写、身份隔离、终态保护、分页及删除。Spring 在测试结束后回滚整个事务。

部署回退时先停止依赖这两张表的应用版本。需要保留历史时可直接保留表。确认已备份且允许删除所有问答数据后，才执行[回滚 SQL](../../rag/src/main/resources/db/pgsql/002_rollback_conversation.sql)，按子表、父表顺序删除。
