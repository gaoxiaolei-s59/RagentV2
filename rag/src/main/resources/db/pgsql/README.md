# PostgreSQL + pgvector 数据源

2026-12-01 起当前业务使用 PostgreSQL，Profile 为 `pgsql`。MySQL 脚本保留为历史资料，不再作为当前启动配置。
本机容器 `postgres` 已使用 pgvector/pgvector:pg16。旧 `ragent` 数据库属于另一个项目，因此本项目独立使用 `ragent_v2` 数据库与 `ragent_v2` 角色，不改动旧库或其用户表。

## 初始化

以下操作在仓库根目录执行。初始化 SQL 不随应用启动自动运行。

```bash
docker start postgres rustfs
# 管理员创建独立数据库、开发角色并启用扩展（已存在时不改其密码或归属）。
docker exec -i postgres sh -c 'psql -U "$POSTGRES_USER" -d postgres -v ON_ERROR_STOP=1' \
  < rag/src/main/resources/db/pgsql/000_create_database.sql
# 业务角色创建表、索引、约束及更新时间触发器。
docker exec -i postgres sh -c 'PGPASSWORD=root psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1' \
  < rag/src/main/resources/db/pgsql/001_create_knowledge_tables.sql
docker exec -i postgres sh -c 'PGPASSWORD=root psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1' \
  < rag/src/main/resources/db/pgsql/004_create_chunking.sql
docker exec -i postgres psql -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 \
  < rag/src/main/resources/db/pgsql/005_async_chunking.sql
docker exec -i postgres psql -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 \
  < rag/src/main/resources/db/pgsql/007_chunk_delivery.sql
docker exec -i postgres psql -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 \
  < rag/src/main/resources/db/pgsql/008_keyword_search.sql
docker exec -i postgres psql -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 \
  < rag/src/main/resources/db/pgsql/008_verify_keyword_search.sql
docker exec -i postgres sh -c 'PGPASSWORD=root psql -h 127.0.0.1 -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1' \
  < system/src/main/resources/db/pgsql/001_create_user.sql
```

`root` 是本地开发数据库角色密码，非登录用户密码；正式环境单独创建业务角色，通过 PGSQL_USERNAME、PGSQL_PASSWORD 提供。
创建 pgvector 扩展通常需要管理员；现有数据库由管理员先启用即可，业务运行角色无需超级用户。
重复建表不删除数据，也不会自动修正不兼容的已有同名表。

## 启动与验证

文档切块依赖 [004 建表脚本](004_create_chunking.sql)。异步切分和向量化需要 [005 迁移](005_async_chunking.sql) 和 [005 校验](005_verify_async_chunking.sql)。普通消息投递复用任务表，执行 [007 迁移](007_chunk_delivery.sql) 和 [007 校验](007_verify_chunk_delivery.sql)。脚本自动回填旧任务的投递状态，无配置表 DML。新部署跳过 006。试切、任务恢复和回退说明见[文档切块](../../../../../../docs/knowledge/chunking.md)。

流式问答、会话和会话摘要还需要依次执行 [002_create_conversation.sql](002_create_conversation.sql)、[003_create_memory.sql](003_create_memory.sql) 和 [009_chat_citations.sql](009_chat_citations.sql)。初始化与回滚步骤见[会话存储文档](../../../../../../docs/memory/storage.md)。

使用 JDK 17：

```bash
mvn -pl bootstrap -am verify -Dknowledge.pgsql.test=true -Dknowledge.storage.test=true
java -jar bootstrap/target/bootstrap-1.0-SNAPSHOT.jar --spring.profiles.active=pgsql
```

配置文件：`bootstrap/src/main/resources/application-pgsql.yml`。
默认地址 `jdbc:postgresql://127.0.0.1:5432/ragent_v2`，数据库账号 `ragent_v2/root`。
可通过 PGSQL_URL、PGSQL_USERNAME、PGSQL_PASSWORD 覆盖；RustFS 环境变量保持原名。
普通构建跳过外部数据库测试，不传 Profile 时仍可无数据库启动。旧 `mysql` Profile 已停用。

在目标数据库执行 `001_verify_knowledge_tables.sql`，核验四张表的字段、默认值、索引和 pgvector 运算。
`PgvectorIntegrationTest` 使用事务内临时三维向量表验证余弦距离与 HNSW 建索引；不创建永久向量业务表。
业务向量保存在预览表和正式切片表的 `embedding vector(4096)` 字段。[管理员检索](../../../../../../docs/rag/retrieval.md)保留 pgvector 精确余弦查询，另支持 PostgreSQL 关键词检索和 RRF 融合。

## 008 关键词检索迁移

- 在业务 schema 执行 [008 迁移](008_keyword_search.sql)。首次生成 `knowledge_chunk.search_terms` 会锁表并回填已有正式切片，大表请预留维护窗口和磁盘空间。数据库自动维护生成列，应用无需写入该字段，也无需重新切分或请求向量模型。
- 新增两个分词函数和部分 GIN 索引 `idx_chunk_search_terms`。不修改预览表、权限、序列和业务配置。后续若变更分词函数，需重新生成已有行的词元。
- 执行 [008 校验](008_verify_keyword_search.sql)，确认生成列与索引检查均为真，缺失行数为 0，中文和编号样例三项均为真。
- 回退时先停止关键词与混合检索，回退应用或只调用 `VECTOR`，再执行 [008 回滚](008_rollback_keyword_search.sql)。该脚本只移除派生列、索引和两个函数，保留正文、向量和发布记录。

## 009 问答引用迁移

应用启动前在已有 002 的业务库执行。为 `rag_chat_turn` 增加可空的 `knowledge_base_id BIGINT` 和 `citations JSONB`，后者限定为数组。普通会话历史不回填。无需新表、索引、种子数据或重建向量。执行时需短暂获取表锁。

```bash
docker exec -i postgres psql -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 -1 -f - < rag/src/main/resources/db/pgsql/009_chat_citations.sql
docker exec -i postgres psql -U ragent_v2 -d ragent_v2 -v ON_ERROR_STOP=1 < rag/src/main/resources/db/pgsql/009_verify_chat_citations.sql
```

[校验](009_verify_chat_citations.sql)应返回上述两列和 `invalid_rows = 0`。可保留新列回退应用。需要删除字段时，先备份引用、回退应用，再执行 [009 回滚](009_rollback_chat_citations.sql)。回滚保留回答文字，原有编号会失去映射。

## 数据库变更审计

- 功能范围：t_user、knowledge_base、knowledge_document、knowledge_chunk；所有现有 Mapper 复用 PostgreSQL 数据源及事务。
- DDL：四张表、主键、用户名唯一约束、文档与切片父子外键、查询索引、检查约束；启用 vector 扩展；更新时间函数与四个触发器。
- `enabled`：Java Boolean 对应 PostgreSQL BOOLEAN；逻辑删除 del_flag/deleted 和 schedule_enabled：Java Integer 对应 SMALLINT。
- 文本字段使用 TEXT，雪花 ID 保持 BIGINT（用户 ID 保持 VARCHAR）。状态枚举依旧以 VARCHAR 保存。
- 时间：TIMESTAMPTZ(3) 保存时间点，驱动映射 java.util.Date。若以后迁移非空 MySQL DATETIME，必须显式指定原数据时区再转换，不能直接使用服务器默认时区。
- MyBatis-Plus 分页改为 POSTGRE_SQL，行锁继续使用 FOR UPDATE；布尔筛选参数由 JDBC 按 Boolean 绑定。
- 字符串比较沿用 PostgreSQL 默认的大小写敏感行为，与旧 MySQL 默认排序规则不同；若需忽略大小写，后续显式定义查询与唯一约束规则。
- 配置/种子 DML：无新登录用户、字典或流程配置；不把旧 PostgreSQL 另一个项目的 t_user 复制过来。
- 存量数据：执行前查询源 MySQL 四张业务表均为0行，故此次仅迁移结构，无记录需要复制。原 MySQL 库和 RustFS 对象保留。
- 验证数据：CRUD 测试事务回滚，RustFS 联调只删除本测试创建的对象/记录；HTTP 登录烟测使用临时账号并清理。
- 回滚：停止应用并备份目标库，回退代码与驱动以恢复 MySQL；不删除源库。目标表清理使用同目录 `001_rollback_knowledge_tables.sql` 与 system 的 `db/pgsql/001_rollback_user.sql`；仅手动执行，不删除扩展或旧库。
- 无新增序列；ID 继续由 MyBatis-Plus 分配。原文件位置与 storage_key 不变。

2026-12-01 验证记录：已通过真实 PostgreSQL CRUD、分页、逻辑删除和 RustFS 联调；pgvector 0.8.2 的余弦运算与 HNSW 临时索引测试通过。真实 bootstrap HTTP 已验证无头像用户登录、用户查询、知识库创建/详情/禁用/删除、退出与 token 失效；临时记录已清理。登录的空头像 Session 边界问题已有回归测试。
