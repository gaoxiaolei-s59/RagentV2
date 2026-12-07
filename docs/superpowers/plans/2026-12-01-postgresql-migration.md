# PostgreSQL 数据源迁移实施计划

目标：将当前登录、知识库、文档 CRUD 由 MySQL 迁往 PostgreSQL，保留已有 ID 与数据，启用 pgvector 扩展，不新增模型调用或向量业务接口。

1. 检查工作区、现有 Docker PostgreSQL 与源 MySQL 数据，备份目标库，避免覆盖既有数据。
2. 将现有真实数据库测试切换到 pgsql，确认当前配置尚不能运行。
3. 调整驱动、Profile、JDBC 配置与分页方言；实体布尔字段使用 PostgreSQL boolean，逻辑删除仍为 smallint。
4. 新增 PostgreSQL 建表、扩展、验证、回滚 SQL，及本地迁移说明；MySQL 历史脚本保留。
5. 核对逐表行数；本机源四表均为空，无需复制记录。新库单独创建，不覆盖已有数据库，不删除源库。
6. 执行登录、知识库/文档 CRUD、事务及 RustFS 集成测试，验证 pgvector 可用。
7. 更新启动说明，审查变更；新增文件纳入 Git，未经请求不提交、不推送。
