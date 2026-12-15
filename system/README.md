# 用户登录

迁自 RagTest 的 user 模块，按 Controller → Service → ServiceImpl → Mapper 分层。
通过 bootstrap 启动，默认启用 `pgsql`，加载用户 Mapper、登录接口和登录拦截器。
启动示例：`java -jar bootstrap/target/bootstrap-1.0-SNAPSHOT.jar --spring.profiles.active=pgsql`。

| 接口 | 用途 | 登录要求 |
| --- | --- | --- |
| POST /auth/login | 请求体 `{"userName":"demo","password":"demo123456"}`，返回 token、userId、avatar、role | 公开 |
| POST /auth/logout | 注销当前 token | 需要 |
| GET /api/user | 返回当前用户 userName、avatar | 需要 |

后续请求携带 `s-token: 登录返回的token`。沿用旧项目规则，pgsql 模式下除登录外的 MVC 接口均需登录。
Cookie 不参与认证。未登录或令牌失效时，受保护的接口返回 HTTP 401 和 JSON 错误信息。
Sa-Token 版本由父 POM 统一管理，使用 Spring Boot 4 starter；登录凭证由 Sa-Token 在内存中管理，重启后需重新登录。历史问答存储在 PostgreSQL 中。
登录拦截器将用户信息绑定到 [UserContext](../framework/src/main/java/org/puregxl/ragent/framework/context/UserContext.java)，在请求结束或进入异步处理时清理。业务代码在请求线程使用 `UserContext.getUserId()` 读取登录用户 ID。异步任务通过参数接收用户 ID。

角色目前仅返回给调用方，未引入角色权限管理。
本次保持旧项目明文密码校验兼容，正式使用前应另行迁移为密码哈希。

## PostgreSQL 数据库审计

- 当前数据库：`ragent_v2`，与同容器中旧项目的 `ragent` 隔离。
- 先执行 rag 的 PostgreSQL 初始化脚本，再执行 `src/main/resources/db/pgsql/001_create_user.sql`。
- 用户表 `public.t_user`：id VARCHAR(64) 主键、username 唯一、password VARCHAR(255)、avatar、role；时间使用 TIMESTAMPTZ(3)，deleted 使用 SMALLINT，0 正常、1 删除。
- 使用 trigger 维护更新时间，不依赖 MySQL 的 ON UPDATE 语法。
- 不创建默认登录账号。历史 db/mysql 脚本仅供回查，不可对 PostgreSQL 执行。
- 2026-12-01 核对源 MySQL 用户表为空，无账号数据需要迁移；旧 PostgreSQL ragent.t_user 属于其他项目，保持不动。
- 手动回滚脚本为 `db/pgsql/001_rollback_user.sql`，删表前必须停止应用并备份。
- 完整数据源初始化、核验和启动说明见 rag 的 `src/main/resources/db/pgsql/README.md`。
