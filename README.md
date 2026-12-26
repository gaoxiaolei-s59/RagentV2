# RAgent 基础层

从 RagTest 迁移的 Java 17 / Spring Boot 4.0.1 基础模块。Maven groupId 和 Java 根包统一为 `org.puregxl.ragent`。

| 目录 | artifactId | 作用 |
| --- | --- | --- |
| 根工程 | ragent-parent | 聚合构建、统一依赖版本与编译/测试插件 |
| framework | ragent-framework | 公共 DTO、统一响应、异常处理、SSE、MyBatis-Plus 配置、MQ 接口 |
| infra | ragent-infra | 模型客户端、聊天/Embedding/Rerank 路由、故障切换、健康状态、Token 估算 |
| [agent](agent/README.md) | ragent-agent | 基于 AgentScope Java 注册并按需创建智能体 |
| rag | ragent-rag | 普通业务 JAR，包含模型接口、知识库与文档上传 |
| bootstrap | bootstrap | 唯一 Spring Boot 启动模块、YAML 配置、运行时驱动及应用集成测试 |

RAG 依赖方向为 `bootstrap → rag → infra → framework`，智能体模块独立接入 `bootstrap → agent → agentscope-core`。只有 bootstrap 打包为可执行 Spring Boot 应用。只需要 Web/公共约定时，其他应用仍可单独引入 framework。

会话记忆从 [memory.md](docs/memory/memory.md) 开始阅读，包含多轮问答示例、窗口裁剪规则、会话接口和 PostgreSQL 初始化步骤。

[RAG 与 Agent 协作设计](docs/rag/rag.md) 介绍知识检索和对话的分工。管理员可通过[向量、关键词和混合检索接口](docs/rag/retrieval.md)验证已发布的[文档切片](docs/knowledge/chunking.md)。聊天和 Agent 尚未接入检索。

## 构建

项目通过 `.mvn/maven.config` 使用本项目的 `.mvn/settings.xml`，依赖仓库统一走 HTTPS Maven Central，避免其他项目的全局内网 HTTP 仓库配置影响此项目。不会修改用户全局 `~/.m2/settings.xml`。IDEA 应启用“使用 .mvn/maven.config 中的设置”，配置变更后执行“重新加载所有 Maven 项目”。

Maven 必须使用 JDK 17。macOS 示例：

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
mvn clean verify
```

本地其他项目需要使用这些 SNAPSHOT 时执行 `mvn clean install`。IDEA 的 Maven importer/runner JDK 同样选择 17，重新加载根 POM。

本次在已有本地缓存上执行 `mvn -o clean verify`；首次补齐少量公开依赖时，使用临时 settings 指向 HTTPS 公共仓库，没有修改用户全局 Maven 配置。现有全局配置中的内网 HTTP 仓库仍需在其所属项目中单独管理。

## 业务项目引入

业务项目使用 Spring Boot 4.0.1 / Java 17，对齐依赖版本后引入：

```xml
<dependency>
    <groupId>org.puregxl.ragent</groupId>
    <artifactId>ragent-infra</artifactId>
    <version>1.0-SNAPSHOT</version>
</dependency>
```

应用入口使用正常的 `@SpringBootApplication` 即可；无需扫描 `org.puregxl.ragent`。普通 Java 项目必须先启动 Spring Boot 自动配置，单纯添加 JAR 不会创建 Spring Bean。

## 自动装配流程

```mermaid
flowchart TD
    A[Spring Boot 应用启动] --> B[读取每个 JAR 的 AutoConfiguration.imports]
    B --> C[framework 配置]
    B --> D[InfraConfiguration]
    C --> E{Servlet Web 应用?}
    E -->|是| F[缺少用户实现时注册 GlobalExceptionHandler]
    C --> G{MyBatis 类和 DataSource 存在?}
    G -->|是| H[分页插件 / 自动填充 / SqlSessionFactory]
    D --> I[绑定 ai 配置]
    I --> J[同步与 SSE HTTP 客户端 / 流式线程池]
    J --> K[健康状态 / 候选模型选择 / provider 客户端]
    K --> L[LLMService / EmbeddingService / RerankService]
```

装配入口位于各模块 `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`。

1. Spring Boot 从依赖 JAR 读取 imports，不依赖启动类的包扫描范围。
2. framework 在 Servlet Web 场景注册统一异常处理；非 Web 容器不会加载异常处理器。
3. 数据库扩展检查可选 MyBatis 类及现有 `DataSource`。没有数据源就跳过，也不会主动创建数据库连接。
4. infra 将 `ai.*` 绑定到 `AIModelProperties`，注册共享资源、模型客户端和路由服务；启动过程中不调用模型接口。
5. 自动配置通过 `@ConditionalOnMissingBean` 让业务 Bean 优先。`ragent.infra.enabled=false` 可整体禁用 infra。

## 模型配置及调用

将配置放到业务应用自己的 `application.yml`，基础库本身不携带 application.yml、API Key 或真实服务地址：

```yaml
ai:
  providers:
    ollama:
      url: ${OLLAMA_BASE_URL:http://localhost:11434}
      endpoints:
        chat: /v1/chat/completions
        embedding: /v1/embeddings
  chat:
    default-model: local-chat
    candidates:
      - id: local-chat
        provider: ollama
        model: ${OLLAMA_CHAT_MODEL:qwen3:8b}
        priority: 10
        enabled: true
  embedding:
    default-model: local-embedding
    candidates:
      - id: local-embedding
        provider: ollama
        model: ${OLLAMA_EMBEDDING_MODEL:nomic-embed-text}
  rerank:
    default-model: passthrough
    candidates:
      - id: passthrough
        provider: noop
  selection:
    failure-threshold: 2
    open-duration-ms: 30000
```

上述模型名是示例，需要在自己的模型服务中准备。百炼、硅基流动提供商配置通过 `ai.providers.<provider>.api-key` 和环境变量传入，不将密钥写入基础库。

```java
@Service
@RequiredArgsConstructor
public class AssistantService {
    private final LLMService llmService;

    public String answer(String prompt) {
        return llmService.chat(prompt);
    }
}
```

接口包分别为 `org.puregxl.ragent.infra.chat.LLMService`、`infra.embedding.EmbeddingService`、`infra.rerank.RerankService`。公共入参和结果统一位于 `org.puregxl.ragent.framework.convention`，原有 infra 下的重复 DTO 已合并，`RetrievedChunk.docId` 保留。

一次同步调用的流程：

```mermaid
flowchart LR
    A[业务调用 LLMService] --> B[ModelSelector 选择候选]
    B --> C[ModelRoutingExecutor]
    C --> D[按 provider 查找 ChatClient]
    D --> E[组装 HTTP 请求并解析响应]
    E -->|成功| F[重置健康状态并返回]
    E -->|失败| G[记录失败 / 达阈值熔断]
    G --> C
```

候选模型按首选模型、priority 排序，过滤禁用、不支持思考模式和不可用模型。失败后尝试下一候选，全部失败抛出异常；显式传入 modelId 的调用只使用指定模型。Embedding 与 Rerank 复用选择及故障切换机制。

流式调用使用独立 HTTP 客户端和 `modelStreamExecutor`，解析 SSE 后通过 `StreamCallback` 返回增量内容；首包未成功时可以尝试下一候选，首包提交后不会把另一模型的输出混进同一响应。返回的 `StreamCancellationHandle` 应在用户取消、断连或应用停机时调用 `cancel()`。默认线程池在容器关闭时执行 `shutdown`，已开始的流式调用需要业务侧主动取消。

## 扩展与覆盖

- 自定义 `LLMService`、`EmbeddingService`、`RerankService` 或 `TokenCounterService` Bean，会替换相应默认服务。
- 自定义 HTTP/线程资源须使用 `syncHttpClient`、`streamingHttpClient`、`modelStreamExecutor` 名称。HTTP 参数使用明确的 `@Qualifier`，不会被其他 `@Primary` 客户端误替换。
- 自定义 `ChatClient`、`EmbeddingClient`、`RerankClient` 可新增 provider；相同 provider 的自定义实现优先于内置类，Bean 名可以不同。两个自定义实现声明同一 provider 会明确拒绝启动，避免不确定的路由。
- provider 名称使用枚举约定的小写值：`ollama`、`bailian`、`siliconflow`、`noop`。自定义 provider 的配置 key 与 `provider()` 返回值必须一致。
- 自定义 `GlobalExceptionHandler`、`MybatisPlusInterceptor`、`MetaObjectHandler`、`SqlSessionFactory` 会使对应默认 Bean 退让。

## 数据库与 MQ 的边界

源项目 framework 引入 Redis/Redisson、RocketMQ、Sa-Token/MyBatis starters，但实际模块中没有相应 Redis/MQ 实现。本次保留已存在的源码能力，使用必要的核心依赖；不把完整外部系统启动器传递给模型调用方。

数据库相关 MyBatis-Plus、MyBatis-Spring、Spring JDBC 为可选依赖。需要数据库时，消费应用显式引入 `spring-boot-starter-jdbc`、数据库驱动、`mybatis-plus-spring:3.5.14`、`mybatis-plus-jsqlparser:3.5.14` 和 `mybatis-spring:3.0.5`，配置数据源并用 `@MapperScan` 注册自己的 Mapper。分页沿用源项目的 PostgreSQL 方言；其他数据库可自定义 `MybatisPlusInterceptor`。

`MessageQueueProducer`、`TransactionChecker` 目前只定义契约。消费应用使用 MQ 时须显式引入 RocketMQ 客户端及自己的生产者实现；引入本基础库不会自动连接 NameServer。Redis、鉴权拦截器和业务配置不在本次迁移范围内。

基础层迁移本身无需业务表变更。知识库业务使用 `ragent_v2` 库的 `knowledge_base`、`knowledge_document`、`knowledge_chunk` 三张表，初始化脚本见 `rag/src/main/resources/db/pgsql`；知识库 CRUD 复用这些表，无额外 DDL 或配置表 DML。保留的填充处理器仅为实体已有的 `createTime`、`updateTime`、`delFlag`、`compressedFlag` 提供默认值；是否参与填充还取决于业务实体映射，不会创建这些字段。

## 验证范围

当前验证：`mvn -o -pl bootstrap -am -Dknowledge.pgsql.test=true -Dknowledge.storage.test=true clean verify` 成功，52 个测试通过（framework 5、infra 10、rag 16、bootstrap 21，包含真实 PostgreSQL 知识库测试 7 个、RustFS/PostgreSQL 上传联调测试 3 个）。默认构建跳过需要显式开启的 PostgreSQL 和 RustFS 集成测试。

自动测试覆盖：独立自动发现、配置绑定、无数据源启动、有数据源装配、可选 MyBatis 类缺失、Web 异常处理及用户覆盖、服务覆盖、禁用开关、线程池关闭、同步/SSE 资源隔离、同 provider 自定义覆盖，以及首选模型失败后的切换和熔断。

模型测试不访问真实模型、Redis 或 MQ；显式启用的知识库集成测试会连接本地 PostgreSQL，并在事务结束后回滚测试数据。真实服务的鉴权、网络、模型响应协议及业务联调仍需在消费应用环境中验证。

## Spring Boot 应用与跨模块测试

`bootstrap` 提供唯一启动类 `org.puregxl.ragent.bootstrap.BootstrapApplication`，扫描 bootstrap、agent、rag 和 system 业务包，framework/infra 通过自动装配接入。两个 YAML 均位于 `bootstrap/src/main/resources`，rag 仅提供普通业务 JAR。执行 `mvn -pl bootstrap -am clean package` 后运行 `java -jar bootstrap/target/bootstrap-1.0-SNAPSHOT.jar`。默认启用 `pgsql`，登录与对话需要 [PostgreSQL 初始化](rag/src/main/resources/db/pgsql/README.md)及[会话表](docs/memory/storage.md)。React 入口见[前端启动说明](frontend/README.md)。

运行 `mvn -pl bootstrap -am test` 验证正式应用的自动装配及本地模型 HTTP 协议链路。启动、配置和接口示例见 [bootstrap/README.md](bootstrap/README.md)。


## 知识库管理

启用 `pgsql` profile 后提供知识库创建、修改、逻辑删除、详情、分页及启用/禁用接口。默认连接本地 `ragent_v2` 数据库，数据库环境变量和接口说明见 [bootstrap/README.md](bootstrap/README.md#知识库管理)。[文档管理与原文件访问](bootstrap/README.md#文档管理与原文件访问)支持上传、查询、改名、启停、删除、下载与在线预览。[文档切块](docs/knowledge/chunking.md)通过 RocketMQ 异步试切，确认后使用硅基流动生成文本向量并发布到 pgvector。启动新版前请执行 004、[005 迁移](rag/src/main/resources/db/pgsql/005_async_chunking.sql) 和 [007 任务投递迁移](rag/src/main/resources/db/pgsql/007_chunk_delivery.sql)，并配置两个 RocketMQ 普通消息 Topic。关键词和混合检索还需执行 [008 迁移](rag/src/main/resources/db/pgsql/008_keyword_search.sql)。
