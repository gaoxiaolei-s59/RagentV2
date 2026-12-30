# RAgent Bootstrap 启动模块

`bootstrap` 是唯一可运行的 Spring Boot 4.0.1 / Java 17 启动模块，artifactId 为 `bootstrap`。依赖方向为 `bootstrap → rag → infra → framework`，由 `rag` 提供业务代码，启动类和应用配置统一位于 `bootstrap`。当前提供模型能力接口、知识库管理接口，原文件使用 RustFS，切片预览与正式发布使用 PostgreSQL。切分和确认均通过 RocketMQ 投递，确认后用硅基流动生成文本向量，发布后可用于[知识库问答](../docs/rag/chat.md)。

## 自动装配

`BootstrapApplication` 扫描 bootstrap、agent、rag 与 system 业务包。framework 和 infra 通过自动装配接入。独立的 [agent 模块](../agent/README.md) 默认只提供注册表，不影响现有聊天流程。

```text
BootstrapApplication 启动
→ 扫描 bootstrap、agent、rag 和 system 业务组件
→ AgentRegistry 收集全部 AgentDefinition，允许没有业务定义
→ Spring Boot 读取依赖 JAR 中的 AutoConfiguration.imports
→ framework：WebConfiguration / DataBaseConfiguration 按条件装配
→ infra：InfraConfiguration 绑定 ai 配置并装配资源、客户端、路由服务
→ RagController 通过构造器注入 LLMService / EmbeddingService / RerankService / TokenCounterService
```

默认启用 `pgsql`。除 `/auth/login` 外，访问业务接口都需要 `s-token` 请求头。启动阶段不会调用模型服务或 RustFS。

## 数据库依赖

rag 业务模块显式引入 `mybatis-plus-spring`、`mybatis-plus-jsqlparser`、`mybatis-spring` 和 `spring-jdbc`，通过 framework 的 `DataBaseConfiguration` 接入 MyBatis-Plus。父 POM 的 `dependencyManagement` 管理依赖版本，`mybatis-plus.version` 和 `mybatis-spring.version` 分别统一控制 MyBatis-Plus 与 MyBatis-Spring 版本，子模块不单独声明版本。

bootstrap 已引入运行时 PostgreSQL JDBC 驱动，版本由父 POM 的 Spring Boot BOM 管理。`pgsql` 创建 DataSource 和事务管理器，供用户、会话和知识库 Mapper 共用。当前使用面向本地开发的 `DriverManagerDataSource`。

## 构建与启动

在项目根目录使用 JDK 17：

```bash
mvn -pl bootstrap -am clean package
java -jar bootstrap/target/bootstrap-1.0-SNAPSHOT.jar
```

也可以直接在 IDEA 运行 `org.puregxl.ragent.bootstrap.BootstrapApplication`。默认端口 18080，可通过 `SERVER_PORT` 修改。

模型配置在 `bootstrap/src/main/resources/application.yml`：

- 聊天优先使用硅基流动 `deepseek-ai/DeepSeek-V4-Flash`，失败后依次尝试 `Qwen/Qwen3.8-27B` 和本地 Ollama。
- 在启动环境设置 `SILICONFLOW_API_KEY`。默认请求 `https://api.siliconflow.cn/v1/chat/completions`，可通过 `SILICONFLOW_BASE_URL` 覆盖基础地址。
- `OLLAMA_BASE_URL`：默认 `http://localhost:11434`。
- `OLLAMA_CHAT_MODEL`：本地兜底模型默认 `qwen3:8b`，需要自己在模型服务准备。
- `OLLAMA_EMBEDDING_MODEL`：默认 `nomic-embed-text`，需要自己在模型服务准备。
- 默认重排使用硅基流动 `Qwen/Qwen3-Reranker-8B`，复用 `SILICONFLOW_API_KEY`，请求 `/v1/rerank`。详见[重写、精排与拒答](../docs/rag/chat.md)。

## 接口

以下模型能力接口均使用 POST 和 JSON 请求体，返回 framework 的 `Result`。

| 地址 | 请求示例 | 作用 |
| --- | --- | --- |
| `/api/rag/chat` | `{"text":"你好"}` | 调用配置中的聊天模型 |
| `/api/rag/embedding` | `{"text":"文档片段"}` | 获取文本向量 |
| `/api/rag/tokens` | `{"text":"你好"}` | 本地估算 Token，无需模型服务 |
| `/api/rag/rerank` | `{"query":"问题","topN":1,"candidates":[{"id":"1","docId":"doc-1","text":"片段"}]}` | 重排候选片段 |

先完成[用户及知识库初始化](../rag/src/main/resources/db/pgsql/README.md)和[会话初始化](../docs/memory/storage.md)，用已有账号[登录](../system/README.md)。将返回的 `data.token` 保存为终端变量 `TOKEN`，可先验证不调用模型的接口。

```bash
curl -X POST http://127.0.0.1:18080/api/rag/tokens -H "s-token: $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"text":"你好"}'
```

应返回成功码 `0` 和 `data: 2`。聊天和向量化需要先启动并配置模型服务。

## 自动化测试

```bash
mvn -pl bootstrap -am test
```

已有缓存时可添加 `-o`；`-am` 一起构建并测试上游模块，避免使用本机旧 SNAPSHOT。

模型集成测试位于 bootstrap，使用正式 `BootstrapApplication` 和 rag 的正式 Controller。模型端通过绑定 127.0.0.1 随机端口的 `LocalModelServer` 模拟，无需真实模型密钥。

覆盖：消费者自动装配、同步聊天、HTTP 500 后切换、单条/批量向量化、硅基流动与百炼重排及 docId 保留、SSE 回调、Token 估算、参数校验、业务异常、全部候选失败。

用于业务异常测试的 `/api/rag/business-error` 仅由测试配置导入，不包含在正式 JAR 中。应用集成测试、模拟模型服务及测试配置位于 `bootstrap/src/test`；上传业务单测及上传 demo 位于 `rag/src/test`。

全项目验证使用 `mvn clean verify`。会话与登录回归需要独立 PostgreSQL 测试库，见[测试命令](../docs/memory/short-term.md#回归验证)。实际供应商连通性及鉴权仍需在配置真实服务后联调。

## 知识库管理

按 `Controller → Service → ServiceImpl → Mapper` 分层，Request DTO 接收参数，Response DTO 返回数据，外层统一使用 `Result`。先执行 `rag/src/main/resources/db/pgsql/001_create_knowledge_tables.sql` 创建表，再启动：

```bash
java -jar bootstrap/target/bootstrap-1.0-SNAPSHOT.jar --spring.profiles.active=pgsql
```

`bootstrap/src/main/resources/application-pgsql.yml` 默认连接 `127.0.0.1:5432/ragent_v2`，本地账号为 `ragent_v2/root`；可通过 `PGSQL_URL`、`PGSQL_USERNAME`、`PGSQL_PASSWORD` 覆盖。

| 方法 | 地址 | 作用 |
| --- | --- | --- |
| POST | `/knowledge-base` | 创建，返回字符串 ID |
| PUT | `/knowledge-base/{id}` | 完整修改基本配置 |
| DELETE | `/knowledge-base/{id}` | 级联逻辑删除知识库、文档、Chunk |
| GET | `/knowledge-base/{id}` | 查询详情，ID 按字符串返回 |
| GET | `/knowledge-base?pageNum=1&pageSize=10&name=示例&enabled=true` | 分页，支持名称模糊查询和启用状态过滤 |
| PATCH | `/knowledge-base/{id}/enabled` | 启用或禁用，请求体 `{"enabled":false}` |

创建及修改示例：

```json
{
  "name": "项目资料",
  "description": "项目知识库",
  "embeddingModelId": "qwen3-vl-embedding-8b",
  "embeddingDimension": 4096,
  "chunkSize": 800,
  "chunkOverlap": 100
}
```

模型 ID 和维度是配置示例，需要与实际服务匹配。创建最少只需 `name`；切分默认 800 字符、重叠 100 字符。PUT 为完整修改：未传的可选字段清空，未传的切分参数使用默认值；启用状态通过独立接口修改。分页返回 `pageNum`、`pageSize`、`total`、`records`，每页最多 100 条，按创建时间、ID 倒序。

已有成功向量索引时，直接修改向量模型或维度会被拒绝，需后续实现重建流程。禁用只改变知识库自身状态，保留子记录的启用设置；三种检索模式均校验父级状态。删除目前只处理 PostgreSQL 逻辑标记，文件和向量物理清理由后续存储功能接入。

真实 PostgreSQL 集成测试（需先启动 PostgreSQL 并建表）：

```bash
mvn -pl bootstrap -am -Dtest=KnowledgeBasePgsqlIntegrationTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Dknowledge.pgsql.test=true test
```

测试事务自动回滚，不保留测试记录。默认构建跳过该测试，继续使用本地模拟模型测试；全量包含 PostgreSQL 验证可执行 `mvn -pl bootstrap -am -Dknowledge.pgsql.test=true clean verify`。

## 文档管理与原文件访问

升级前执行 [004 建表脚本](../rag/src/main/resources/db/pgsql/004_create_chunking.sql) 和 [005 迁移](../rag/src/main/resources/db/pgsql/005_async_chunking.sql)，再执行 [007 任务投递迁移](../rag/src/main/resources/db/pgsql/007_chunk_delivery.sql)。启用[混合检索](../docs/rag/retrieval.md)前执行 [008 关键词索引迁移](../rag/src/main/resources/db/pgsql/008_keyword_search.sql)。升级聊天服务前执行 [009 引用迁移](../rag/src/main/resources/db/pgsql/009_chat_citations.sql)。RocketMQ 主题和硅基流动配置见[部署说明](../docs/knowledge/chunking.md#首次部署)。

`KnowledgeDocumentController` 统一处理文件接口。路径前缀为 `/knowledge-base/{kb-id}/docs`，所有请求都需要 `s-token` 请求头。路径中的 `{id}` 是上传返回的文档 ID。前端应将 ID 保留为字符串。

| 方法 | 相对路径 | 操作与参数 |
| --- | --- | --- |
| POST | `/upload` | multipart 上传原件，参数见下方 |
| GET | 根路径 | 分页，支持 `pageNum`、`pageSize`、`name`、`enabled`、`processStatus` |
| GET | `/{id}` | 文档详情，包含原文件名、大小、摘要校验值和处理状态 |
| PUT | `/{id}` | 仅修改展示名称，传入 `{"name":"新名称"}` |
| PATCH | `/{id}/enabled` | 启用或禁用，传入 `{"enabled":false}` |
| DELETE | `/{id}` | 逻辑删除文档和切片，保留存储中的原件 |
| GET | `/{id}/download` | 以附件返回原始字节和上传时的文件名 |
| GET | `/{id}/preview` | 内联返回 PDF 或 UTF-8 纯文本 |

下载和预览要求知识库与文档均启用、未删除且归属匹配。文档上传成功后即可访问，无需等待解析。只传知识库和文档 ID，由后端查询 RustFS 对象，不接受客户端指定存储路径。

### 上传文档

先启动已有 Docker 容器并运行 pgsql profile 应用。

```bash
docker start rustfs postgres
java -jar bootstrap/target/bootstrap-1.0-SNAPSHOT.jar --spring.profiles.active=pgsql
```

先创建并取得知识库 ID，再上传文件（替换 ID 和本地文件路径）：

```bash
curl -X POST http://127.0.0.1:18080/knowledge-base/你的知识库ID/docs/upload -H "s-token: $TOKEN" \
  -F 'file=@/absolute/path/example.txt' \
  -F 'name=示例文档' \
  -F 'chunkSize=800' \
  -F 'chunkOverlap=100'
```

`file` 必填；`name`、`chunkSize`、`chunkOverlap` 可选。未传名称时使用原文件名，未传切分参数时继承知识库配置。默认允许 txt、md、pdf、doc、docx、xls、xlsx、ppt、pptx、csv，限制单文件 50MB。

返回 `Result<KnowledgeDocumentResponse>`，包含字符串文档 ID、知识库 ID、文件信息、SHA-256、对象 key、实际切分参数及时间。上传后文档状态为 `PENDING`，手动发起切片预览，确认后异步入库。详见[切片接口与状态说明](../docs/knowledge/chunking.md)。

### 下载和在线预览

```bash
doc="http://127.0.0.1:18080/knowledge-base/${KB_ID}/docs/${DOC_ID}"
curl -sS -D - -H "s-token: $TOKEN" "$doc/download" -o original.bin
curl -sS -D - -H "s-token: $TOKEN" "$doc/preview" -o preview.bin
```

下载成功时返回 `application/octet-stream` 和 `Content-Disposition: attachment`。预览成功时返回 `inline`。PDF 会先检查 `%PDF-` 文件头，TXT、Markdown 和 CSV 统一按 UTF-8 纯文本展示。Office 文档暂不转换，请使用下载接口。

浏览器端用带 `s-token` 的 `fetch` 请求，先检查状态和 `Content-Type`。若收到 `application/json`，按统一错误响应读取提示。文件响应可转为 Blob，使用对象 URL 预览或下载，关闭预览后释放该 URL。不要将登录令牌拼入地址。

### RustFS 配置与验证

RustFS 配置位于 `bootstrap/src/main/resources/application-pgsql.yml`。

| 环境变量 | 本地默认值 | 用途 |
| --- | --- | --- |
| `RUSTFS_ENDPOINT` | `http://127.0.0.1:9000` | S3 API 地址，控制台通常使用 9001 |
| `RUSTFS_ACCESS_KEY` | `rustfsadmin` | 本地开发访问账号 |
| `RUSTFS_SECRET_KEY` | `rustfsadmin` | 本地开发密钥 |
| `RUSTFS_BUCKET` | `ragent-documents` | 保存原文件的桶 |
| `RUSTFS_REGION` | `us-east-1` | S3 签名区域 |

通过官方 AWS Java SDK v2 使用 path-style 访问 RustFS。仅在上传时检查桶是否存在，不存在时创建，不开启公开访问；启动应用不访问 RustFS。账号和密钥使用环境变量覆盖，不将真实凭据写入代码。数据库保存桶内对象 key，更换桶时需要同步迁移原文件。

业务处理：校验知识库和文件 → 流式临时文件及 SHA-256 → 上传唯一对象 key → 短事务内重新锁定并检查知识库 → 保存文档记录。数据库写入或提交失败时尝试删除本次对象，补偿失败会保留原始异常并记录待清理 key。临时文件在结束时清理。这里是跨系统的尽力补偿，不是 PostgreSQL 与对象存储的分布式事务。

真实 PostgreSQL + RustFS 联调测试会上传、读回并校验对象内容，然后清理仅由测试创建的记录和对象，保留桶及已有业务数据：

```bash
mvn -pl bootstrap -am -Dtest=KnowledgeDocumentRustFsIntegrationTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Dknowledge.storage.test=true test
```

包含两组真实数据库测试及所有上游模块的完整验证：

```bash
mvn -pl bootstrap -am -Dknowledge.pgsql.test=true -Dknowledge.storage.test=true clean verify
```

普通构建无需启动 PostgreSQL/RustFS，会跳过这两组显式开启的外部服务测试。
