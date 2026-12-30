# RAgent 系统架构设计

[项目首页](../README.md) · [文档入库](knowledge/chunking.md) · [检索与引用](rag/retrieval.md) · [会话记忆](memory/memory.md) · [Agent 设计](rag/agent.md)

**文档发布、混合检索和流式问答已打通。** 管理员可以独立验证检索结果，也可在聊天中选择知识库、查看引用并回到原文。未选库时使用带会话记忆的普通对话。第七节列出后续优化和 Agent 设计。

| 想回答的问题 | 从哪里读起 |
| --- | --- |
| 系统由哪些组件组成，模块如何依赖？ | [系统边界与技术选型](#系统边界) |
| 一个文件什么时候可以被查到？ | [文档入库与发布](#文档入库与发布) |
| 为什么重复消息不会覆盖新批次？ | [投递与恢复](#投递与恢复) |
| 某条切片为什么入选，为什么没入选？ | [在线检索](#在线检索) |
| 一轮对话保存什么，怎么停止？ | [对话与记忆](#对话与记忆) |
| 用户、会话、任务和切片如何关联？ | [数据模型与生命周期](#数据模型) |
| 怎样让 RAG 和 Agent 复用同一份证据？ | [目标架构](#目标架构) |
| 服务依赖哪些组件，出现异常先查哪里？ | [部署、可观测性与验收](#部署与排障) |

<a id="系统边界"></a>

## 一、系统边界与技术选型

后端按业务模块拆分，部署为一个 Java 17、Spring Boot 4 应用。HTTP 接口、RocketMQ 消费者和补偿调度器默认运行在这个应用中。开发环境中 React 通过 [Vite 代理](../frontend/vite.config.js) 把请求转给端口 `18080`，无需额外的 Nginx 才能联调。

```mermaid
flowchart TB
    UI["React 页面"] -->|"HTTP / SSE"| MVC["Spring MVC · 登录校验"]
    API["管理员试检索请求"] --> MVC
    subgraph app["bootstrap 进程"]
        MVC --> Auth["system · 登录与用户信息"]
        MVC --> Chat["rag · 对话与记忆"]
        MVC --> Docs["rag · 文档与切片任务"]
        MVC --> Search["rag · RetrievalService"]
        Docs --> Sender["事务提交后投递 / 定时补偿"]
        Worker["试切与向量化消费者"] --> Publish["正式发布"]
        Chat -->|指定知识库| Search
        Chat --> Infra["infra · 模型路由"]
        Worker -->|"向量化"| Infra
        Search -->|"向量或混合模式"| Infra
    end
    Sender --> MQ["RocketMQ · 两个普通消息 Topic"]
    MQ --> Worker
    Docs --> FS["RustFS · 原文件"]
    Worker -->|"读取原文件"| FS
    Auth --> DB[("PostgreSQL 16 + pgvector")]
    Docs --> DB
    Worker --> DB
    Publish --> DB
    Search --> DB
    Chat --> DB
    Infra --> Model["聊天与 Embedding 模型"]
```

图中的箭头表示调用或投递方向。消息队列用于文档处理，聊天请求按需调用检索服务后进入模型路由。`agent` 已经由应用加载，当前没有接收聊天请求的运行路径。

| 选择 | 解决的问题 | 需要承担的成本 |
| --- | --- | --- |
| 单进程、多模块 | 业务之间直接调用 Java 接口，发布任务可用本地数据库事务 | 聊天与文档处理共享进程资源，需要分开线程池和容量预算 |
| RustFS + PostgreSQL | 原文件按对象访问，数据库维护元数据、任务、向量和全文索引 | 两个存储没有共同事务，排障要同时检查对象和文档记录 |
| RocketMQ 普通消息 + 任务表 | 慢任务与 HTTP 请求解耦，提交后立即发送，进程退出后可补发 | 会出现重复消息，数据库必须校验每次领取和回写 |
| pgvector + PostgreSQL 全文检索 | 同一份正式切片同时支持语义和关键词召回，发布与可见性规则共用 | 精确向量查询要计算候选距离，中文分词与排序质量要单独评测 |
| SSE + 独立停止接口 | 支持逐段显示和主动停止，React 通过 `fetch` 携带登录头 | 长连接可能断开，需依靠轮次记录确认最终状态 |

### 模块依赖

下图只画仓库内的直接 Maven 依赖，箭头指向被依赖模块。`frontend` 独立构建。[BootstrapApplication](../bootstrap/src/main/java/org/puregxl/ragent/bootstrap/BootstrapApplication.java) 负责装配业务模块，公共服务由 Spring Boot 自动配置装配。

```mermaid
flowchart LR
    B[bootstrap] --> R[rag]
    B --> S[system]
    B --> A[agent]
    R --> I[infra]
    I --> F[framework]
    S --> F
```

| 模块 | 当前职责 | 关键入口 |
| --- | --- | --- |
| `frontend` | 登录、会话、增量显示、文档管理和切片进度轮询 | [api.js](../frontend/src/api.js)、[ChunkEditor.jsx](../frontend/src/ChunkEditor.jsx) |
| `bootstrap` | 可执行程序、运行配置、跨模块集成测试 | [通用配置](../bootstrap/src/main/resources/application.yml)、[pgsql 配置](../bootstrap/src/main/resources/application-pgsql.yml) |
| `system` | 登录、退出、Sa-Token 会话和用户身份恢复 | [UserContextInterceptor](../system/src/main/java/org/puregxl/ragent/system/user/config/UserContextInterceptor.java) |
| `framework` | 用户上下文、响应和异常约定、SSE 支持、MyBatis-Plus 配置、检索契约 | [RetrievalService](../framework/src/main/java/org/puregxl/ragent/framework/retrieval/RetrievalService.java) |
| `infra` | 模型选择、健康状态、流式首包探测、Embedding、重排适配和 Token 估算 | [RoutingLLMService](../infra/src/main/java/org/puregxl/ragent/infra/chat/RoutingLLMService.java) |
| `rag` | 文档解析、异步发布、检索实现、会话存储、记忆和问答编排 | [knowledge](../rag/src/main/java/org/puregxl/ragent/rag/knowledge)、[conversation](../rag/src/main/java/org/puregxl/ragent/rag/conversation)、[rag](../rag/src/main/java/org/puregxl/ragent/rag/rag) |
| `agent` | AgentScope 定义与按名称创建实例 | [AgentRegistry](../agent/src/main/java/org/puregxl/ragent/agent/AgentRegistry.java) |

### 身份与权限

`pgsql` 下，登录请求 `POST /auth/login` 通过后，前端把令牌保存在 `sessionStorage`，后续请求携带 `s-token`。拦截器校验登录并填充 `UserContext`，请求结束或进入异步处理时清理当前线程的上下文。

- **会话和停止操作**依赖服务端用户 ID。`conversationId` 和 `taskId` 用于定位资源，服务端还会检查归属。
- **预览任务**记录 `owner_id`，加载任务时校验用户、库和文档。文档与库的关联由后端复核。
- **独立检索与知识库问答**仅限当前登录的 `admin`，一次只接受一个知识库。查看引用还会校验会话归属和发布版本。知识库管理、文档下载和切片分页要分别核查，当前没有统一的用户与知识库授权表。

### HTTP 入口速查

| 操作 | 请求路径 | 返回内容 |
| --- | --- | --- |
| 会话身份 | `POST /auth/login`、`GET /api/user`、`POST /auth/logout` | 登录令牌、当前用户或退出结果 |
| 会话与消息 | `/rag/v3/conversations`、`GET /rag/v3/conversations/{id}/messages` | 会话管理结果、历史问答分页 |
| 提问与停止 | `GET /rag/v3/chat`、`POST /rag/v3/chat/stop?taskId=…` | 提问返回 SSE，停止请求返回 JSON |
| 知识库与文件 | `/knowledge-base`、`/knowledge-base/{kb-id}/docs` | 库与文档元数据，原件通过文档下的下载或预览接口读取 |
| 切片 | `/knowledge-base/{kb-id}/docs/{document-id}/chunks` | 试切、预览、确认、任务进度、重试和正式切片 |
| 试检索 | `POST /knowledge-base/{kb-id}/retrieve` | 命中正文、位置、排名分数和总耗时 |

<a id="文档入库与发布"></a>

## 二、文档入库与发布

以[座位预约指南](knowledge/samples/02-座位预约.md)为例。上传后可下载原件，点击试切后可预览「选择区域 > 讨论区」的切片。只有确认并成功发布后，新版本才可参与在线检索。

```mermaid
sequenceDiagram
    participant U as React
    participant C as 文档与切片服务
    participant DB as PostgreSQL
    participant Q as RocketMQ
    participant W as 消费者
    participant F as RustFS
    participant E as Embedding
    U->>C: 上传原文件
    C->>F: 保存对象
    C->>DB: 保存文档元数据
    U->>C: POST chunks/preview
    C->>DB: 创建 QUEUED 任务并记录待投递
    C-->>U: 返回任务 ID，页面轮询
    C->>Q: 提交后异步发送 PREVIEW
    Q->>W: 领取试切任务
    W->>F: 读取文件
    W->>W: 解析、清洗、按结构切片
    W->>DB: 保存预览快照，状态改为 PREVIEW
    U->>C: 分页查看并确认快照
    C->>DB: 校验快照，原任务改为 PENDING
    C->>Q: 提交后异步发送 EMBEDDING
    Q->>W: 领取向量化任务
    loop 从已提交的进度继续
        W->>E: 每批最多 16 条
        E-->>W: 返回 4096 维向量
        W->>DB: 同一事务写预览向量、进度及租约
    end
    W->>DB: 同一事务替换正式批次并标记 READY
    U->>C: 查看任务终态与正式切片
```

HTTP 响应与提交后的异步发送可以交错。页面用 `GET chunks/tasks/{taskId}` 轮询进度，进入 `PREVIEW` 后用 `GET chunks/preview/{previewId}` 查看切片，再将 `previewId` 提交给 `POST chunks/confirm`。这里的预览 ID 与任务 ID 相同。

试切使用 `RagentChunkPreviewNormal`，确认和入库重试使用 `RagentChunkEmbeddingNormal`，两者消费组独立。

### 怎样保留原文位置

[DocumentIngestionPipeline](../rag/src/main/java/org/puregxl/ragent/rag/knowledge/ingestion/pipeline/DocumentIngestionPipeline.java) 将文件解析与切块策略分开。解析器输出有序的 `DocumentSection`，表示文档中的章节、页面或表格区域。清洗后由切块器生成 `DocumentChunk`，表示可独立向量化和引用的文本。一个章节可以产生多条切片。

`AUTO` 按原始扩展名选择策略。Markdown 和 Word 保留标题路径，PDF 和演示文稿保留页码，CSV 和 Excel 保留表头及行号。超长文本继续递归切分，纯扫描件需要额外 OCR。详见[解析与切片规则](knowledge/chunking.md#解析与切片规则)。

### 为什么要保留预览表

`knowledge_chunk_preview` 保存用户确认过的内容和分批向量化的结果。正式发布使用同一份快照，无需重读原文件。新批次 B 生成期间，已有批次 A 仍可被查询。发布事务锁定父库、复核原件哈希与上次发布批次、逻辑删除旧切片、分批插入新切片并更新文档与任务。每次插入最多 200 条，同一事务提交。事务回滚时 A 保持可查。

[ChunkPublisher](../rag/src/main/java/org/puregxl/ragent/rag/knowledge/service/impl/ChunkPublisher.java) 将任务 ID 写入正式切片的 `batch_id`。这个字段用于追溯发布版本。历史切片可能没有批次，临时任务清理后正式切片仍可保留。

<a id="投递与恢复"></a>

## 三、投递与恢复

`knowledge_chunk_task.status` 表示业务进度。`message_status` 单独表示投递状态。看到 `SENT` 时只能判断发送已确认或消费者已领取，页面应继续查看业务状态。

```mermaid
stateDiagram-v2
    [*] --> QUEUED: 请求试切
    QUEUED --> SPLITTING: 领取
    QUEUED --> SPLIT_FAILED: 投递耗尽
    SPLITTING --> PREVIEW: 快照完成
    SPLITTING --> SPLIT_FAILED: 解析失败
    SPLITTING --> QUEUED: 租约到期重投
    PREVIEW --> PENDING: 确认入库
    PENDING --> PROCESSING: 领取
    PENDING --> FAILED: 投递耗尽
    PROCESSING --> PENDING: 租约到期重投
    PROCESSING --> FAILED: 向量化或发布失败
    FAILED --> PENDING: 有效期内手动重试
    PROCESSING --> READY: 发布事务提交
    SPLIT_FAILED --> [*]: 重新试切创建新任务
    READY --> [*]
```

| 故障或竞争 | 如何恢复 | 保护条件 |
| --- | --- | --- |
| 事务提交后进程退出，消息尚未发出 | 调度器每轮结束后等 30 秒，分阶段扫描，每阶段最多取 32 个到期任务 | 即时投递与补偿共用 `claimSending` |
| Broker 超时，发送结果不确定 | `SENDING` 的发送资格 30 秒过期，`SENT` 后 120 秒未领取可补发 | `send_token` 限定回执只能更新本次发送 |
| 明确发送失败 | 依次等待 30、60、120、300 秒，第 5 次连续失败后结束自动投递 | 失败计数与任务状态保存在库中 |
| 多个消费者收到相同消息 | 按 `taskId + stage + attempt` 核对等待状态，条件更新成功的消费者才能执行 | 领取时 `attempt` 加一，过期消息和旧执行者无法继续提交 |
| 消费者宕机 | 300 秒执行租约过期后重新排队。试切重新解析，向量化从 `embedded` 之后继续 | 每批提交同时检查任务状态、代次和原进度 |
| 发布失败 | 回滚未完成的发布，在快照有效期内重试 | 同一文档最多一个正在排队或执行的发布任务 |

例如共 40 条切片，前两批已提交，`embedded=32`。第三批请求模型后进程崩溃，接管者从第 33 条开始。最后 8 条的模型调用可能重复，已提交的前 32 条可复用。**数据库能阻止旧执行者覆盖新结果，外部模型调用仍可能产生重复费用。**

代码入口为 [ChunkTaskDispatcher](../rag/src/main/java/org/puregxl/ragent/rag/knowledge/service/impl/ChunkTaskDispatcher.java)、[投递条件 SQL](../rag/src/main/resources/org/puregxl/ragent/rag/knowledge/mapper/KnowledgeChunkTaskMapper.xml)、[ChunkEmbeddingWorker](../rag/src/main/java/org/puregxl/ragent/rag/knowledge/service/impl/ChunkEmbeddingWorker.java)。

<a id="在线检索"></a>

## 四、在线检索

管理员通过 `POST /knowledge-base/{kb-id}/retrieve` 试检索。接口返回原始证据和耗时，不创建聊天轮次。对同一个问题切换 `mode` 即可比较三种排序。

```json
{"query":"四个人能用讨论室吗？","mode":"HYBRID","topK":5}
```

```mermaid
flowchart TB
    A["KnowledgeRetrievalController"] --> B["RetrievalService · 校验管理员、单库范围、参数"]
    B --> C{"mode"}
    C -->|VECTOR| V["VectorRetriever"]
    C -->|KEYWORD| K["KeywordRetriever"]
    C -->|HYBRID| P["并行召回"]
    P --> V
    P --> K
    V --> M["按库内模型向量化"] --> D["pgvector 余弦距离"]
    K --> T["查询分词 + 全文匹配 + ts_rank"]
    D -->|HYBRID| R["按 chunkId 合并并计算 RRF"]
    T -->|HYBRID| R
    R --> X["复查候选可见性，截取前 K 条"]
    X --> O["RetrievalResult · query / hits / elapsedMs"]
    D -->|VECTOR| O
    T -->|KEYWORD| O
```

[DefaultRetrievalService](../rag/src/main/java/org/puregxl/ragent/rag/rag/core/retrieval/DefaultRetrievalService.java) 负责权限、参数和调度。[Retriever](../rag/src/main/java/org/puregxl/ragent/rag/rag/core/retrieval/retriever/Retriever.java) 负责单路召回。两路共用 [Mapper XML](../rag/src/main/resources/org/puregxl/ragent/rag/knowledge/mapper/KnowledgeChunkMapper.xml) 的 `visibleChunks` 条件，查询时校验库模型、维度，以及库、文档和切片三层的启停与删除状态。

| 方式 | 适用问题 | 实际计算 |
| --- | --- | --- |
| `VECTOR`，省略模式时默认 | 「哪里适合四个人开会？」 | 按知识库绑定的模型生成查询向量。pgvector 用 `<=>` 精确计算余弦距离，分数为 1 减距离 |
| `KEYWORD` | 「HJ-07 几点开放？」 | 标题和正文预计算为 `tsvector`，查询时用 `@@` 匹配并按 `ts_rank` 排序，无需请求模型 |
| `HYBRID` | 语义描述中带编号、术语或人名 | 默认每路取 `max(20, topK)` 条，按排名融合，复查可见性后返回 `topK` 条 |

**关键词检索的两个边界**

1. [008 迁移](../rag/src/main/resources/db/pgsql/008_keyword_search.sql) 自动回填 `search_terms`，只给启用、未删除、`READY` 且向量非空的正式切片建部分 GIN 索引。纯关键词请求也受相同发布条件约束。历史切片即使已有分词，向量未就绪时仍不会入选。迁移本身不生成向量。
2. 中文按连续双字拆分，例如「讨论室」生成「讨论」「论室」。英文忽略大小写，`HJ-07` 作为完整词保留。查询包含连字符或下划线的复合词时，关键词通道要求至少命中一个完整复合词。当前生成列没有保留词频和位置，重复出现同一个词不会带来额外权重。

### 一条切片如何排到第一

以下是计算示例。取 `topK=1`，向量和关键词通道各自先取候选。[RrfFusionService](../rag/src/main/java/org/puregxl/ragent/rag/rag/core/retrieval/fusion/RrfFusionService.java) 按切片 ID 去重，每路只计首次命中，名次从 1 开始，未命中的通道贡献为 0。

| 切片 | 向量名次 | 关键词名次 | RRF，默认 k = 60 |
| --- | ---: | ---: | ---: |
| A · 借阅证 | 1 | 未命中 | 1/61 ≈ 0.01639 |
| B · 讨论区 | 2 | 1 | 1/62 + 1/61 ≈ 0.03252 |

B 最终胜出。如果两路先各取一条，B 的向量贡献就会丢失。融合结果保留 `vectorScore`、`vectorRank`、`keywordScore`、`keywordRank`，同分按切片 ID 数值升序。`scoreThreshold` 只过滤向量候选，不能用余弦阈值判断 RRF 分数。纯关键词请求应省略该字段。

正常请求在独立线程池执行关键词查询，调用线程同时发起向量化和向量查询。已有事务时复用当前线程。任一路抛错会向调用方传递。两路读取可能跨越重新发布，最终复查会剔除已失效的候选，但不会自动重查新批次补满 K 条。更多参数见[检索接口](rag/retrieval.md)。

<a id="对话与记忆"></a>

## 五、对话、记忆与取消

当前 `GET /rag/v3/chat` 接收 `question`、可选 `conversationId`、`deepThinking` 和 `knowledgeBaseId`。第一次提问可省略会话 ID。客户端从 `meta` 保存会话 ID 用于追问，保存任务 ID 用于停止，记录追踪 ID 用于排错。

```mermaid
sequenceDiagram
    participant F as React
    participant S as RagChatServiceImpl
    participant T as ChatTask
    participant O as RagChatStream
    participant DB as ConversationStore
    participant P as RagChatPipeline
    participant L as LLMService
    F->>S: GET /rag/v3/chat
    S->>T: 绑定用户并注册可取消任务
    S->>O: 打开本轮输出
    O->>DB: 校验会话归属，分配序号，写 GENERATING
    O-->>F: meta
    S->>P: 提交到 ragChatExecutor
    P->>DB: 通过 MemoryService 获取摘要和近期问答
    opt 管理员指定单个知识库
        P->>P: 追问重写、HYBRID 召回、精排过滤、裁剪并编号
        P-->>O: 登记可引用的本轮资料
        O-->>F: retrieval
        break 没有可用资料
            O->>DB: 保存资料不足提示
            O-->>F: content 和 done
        end
    end
    P->>L: 历史消息、可选资料和本轮问题
    par 首包探测成功后
        L-->>P: 返回流式取消句柄
        P-->>S: 返回句柄
        S->>O: 绑定到本轮
        O->>T: 保存句柄，处理先到的取消
    and 增量回调
        L-->>O: 思考或正文片段
        O-->>F: thinking、首次引用的 citation 或 content
    end
    alt 正常完成
        L-->>O: onComplete
        O->>T: 争取终态
        O->>DB: 保存 COMPLETED 和正文
        O-->>F: 保存成功后发送 done
    else 用户主动停止
        F->>S: POST /rag/v3/chat/stop
        S->>T: 验证任务归属并取消
        T->>L: 中断路由，取消模型请求
        T->>O: onCancelled
        O->>DB: 保存 CANCELLED 和已有正文
        O-->>F: 连接可写时发送 cancelled
    end
```

由 [RagChatStream](../rag/src/main/java/org/puregxl/ragent/rag/rag/service/impl/RagChatStream.java) 统一处理正文累积、终态写入和 SSE 输出。用户在排队、加载记忆或首包探测时同样可以停止。

### 会话上下文

- **短期记忆**按用户和会话读取本轮之前的记录，只选 `COMPLETED` 且正文非空的完整问答。从最新一轮向前取，默认最多 6 轮、合计 3000 个估算 Token，按时间正序返回。历史分页仍能查到窗口外的记录。
- **滚动摘要**单独预算 800 个 Token。完整回答首次成功保存后触发异步检查，只处理已退出短期窗口的问答。每批最多 8 轮，每次最多 3 批。`last_seq` 和 `last_task_id` 用于比较写入版本。并发任务仍可能重复调用模型，只有符合版本条件的结果能生效。
- **组装顺序**为摘要使用规则和摘要数据、摘要未覆盖的最近问答、本轮原问题。选库时另在开头加入规则，在本轮问题前加入预算内的资料。`thinking` 只用于展示。当前没有跨会话用户画像。详见[短期窗口](memory/short-term.md)和[摘要并发与失败处理](memory/summary.md)。

### 路由与终态

[默认配置](../bootstrap/src/main/resources/application.yml) 的聊天首选为 SiliconFlow 的 `deepseek-ai/DeepSeek-V4-Flash`，候选包括 `Qwen/Qwen3.8-27B` 和本地 Ollama。实际选择还取决于模型能力、配置和健康状态。入库使用 `Qwen/Qwen3-VL-Embedding-8B`，维度为 4096。检索固定已发布的向量空间，不能换用维度相同但语义空间不同的模型。

[ProbeStreamBridge](../infra/src/main/java/org/puregxl/ragent/infra/chat/ProbeStreamBridge.java) 收到首个思考或正文增量即可确认模型开始响应。首包探测超时为 60 秒，首包前失败可尝试下一个候选。输出已交给调用方后发生错误，本轮按失败处理。日志的 `firstContentMs` 从首段正文计算，包含模型先输出思考内容所花的时间。

[ChatTask](../rag/src/main/java/org/puregxl/ragent/rag/rag/task/ChatTask.java) 使用原子操作决定哪条路径负责收尾。停止时先中断路由任务，再取消模型调用。若取消句柄还没返回，绑定时会立即补做取消。默认 SSE 超时为 5 分钟。

| 场景 | 持久化目标状态 | 连接可写时的事件 |
| --- | --- | --- |
| 正常完成并保存 | `COMPLETED` | `done` |
| 主动停止或连接中断 | `CANCELLED` | `cancelled`，断开后通过历史查询 |
| SSE 超时 | `TIMEOUT` | `cancelled` |
| 模型调用失败 | `FAILED` | `error` |
| 正文生成成功但保存失败 | 终态未确认，可能残留 `GENERATING` | `error`，提示保存失败 |

[ChatTaskManager](../rag/src/main/java/org/puregxl/ragent/rag/rag/task/ChatTaskManager.java) 只保存本实例的运行任务。重复停止或找不到任务时接口直接返回。多实例部署时，停止请求必须路由到任务所在实例，或增加跨实例取消机制。

<a id="数据模型"></a>

## 六、数据模型与生命周期

下图表示业务关联。用户归属和发布批次是应用层关联，数据库的主外键约束以迁移脚本为准。

```mermaid
erDiagram
    t_user ||--o{ rag_conversation : owns
    rag_conversation ||--o{ rag_chat_turn : contains
    rag_conversation ||--o| rag_conversation_summary : summarizes
    rag_chat_turn ||--o| rag_conversation_summary : last_covered
    t_user ||--o{ knowledge_chunk_task : requests
    knowledge_base ||--o{ knowledge_document : contains
    knowledge_document ||--o{ knowledge_chunk_task : processes
    knowledge_chunk_task ||--o{ knowledge_chunk_preview : stages
    knowledge_document ||--o{ knowledge_chunk : publishes
    knowledge_chunk_task |o--o{ knowledge_chunk : batch
```

| 数据 | 标识与约束 | 生命周期 |
| --- | --- | --- |
| `t_user` | `id` 对应登录用户，`role` 写入登录会话 | 角色变更后需刷新登录身份 |
| `rag_conversation` | `id`、`owner_id`、`last_seq` | 会话分配轮次序号，删除时级联清理轮次和摘要 |
| `rag_chat_turn` | 主键 `(conversation_id, seq)`，`task_id` 唯一，`trace_id` 关联日志 | 一轮一行，先记录问题，结束时写回答、状态、`knowledge_base_id` 和 `citations` |
| `rag_conversation_summary` | 每个会话最多一行，`last_task_id` 指向已覆盖的最后一轮 | 异步替换摘要，保留原始轮次 |
| `knowledge_base` | `id`、模型 ID、维度、默认切片参数 | 正式发布后固定检索所用的向量空间 |
| `knowledge_document` | 所属库、对象键、内容哈希、启用标记、处理状态 | 对象键定位 RustFS 原件，文档处理状态反映最近一次发布 |
| `knowledge_chunk_task` | `id`、所有者、源文件哈希、上一批次、策略、投递和执行进度 | 贯穿试切与确认，补偿和重试复用同一任务 |
| `knowledge_chunk_preview` | `(task_id, chunk_no)` 唯一，缓存正文、位置及已生成的向量 | 预览默认有效 24 小时，随任务清理，不参与召回 |
| `knowledge_chunk` | `id`、文档、`batch_id`、来源、正文、`embedding`、`search_terms` | 仅发布事务写入，新批次替换旧批次，逻辑删除的记录不可检索 |

**三种 ID 分开使用。** 聊天的 `taskId` 是 UUID，定位正在生成的请求。切片的 `taskId` 是数值型任务 ID，发布后对应 `batch_id`。`traceId` 用于追查一次问答，不能用于停止任务或证明权限。

<a id="目标架构"></a>

## 七、目标架构

**普通对话和单库问答已落地，统一模式路由与 Agent 待接入。** `CHAT / RAG / AGENT` 决定一次对话怎样回答，`VECTOR / KEYWORD / HYBRID` 决定一次检索怎样选切片。两组模式彼此独立。当前聊天由 `knowledgeBaseId` 是否存在决定分支。

```mermaid
flowchart TD
    A["登录身份 + 会话 + 本轮任务"] --> B["加载一次记忆，绑定授权范围和取消信号"]
    B --> C{"对话模式"}
    C -->|CHAT| L["LLMService"]
    C -->|RAG| Q["构造检索问题，保留原始问题"]
    C -->|AGENT| G["本轮 AgentScope 实例"]
    G -->|"需要资料"| T["KnowledgeSearchTool"]
    T --> R["共用 RetrievalService"]
    Q --> R
    R --> H["可访问的证据与本轮来源编号"]
    H -->|"RAG"| P["按 Token 预算组装资料与问题"]
    H -->|"工具调用结果"| G
    P --> L
    L --> O["统一流式输出、保存终态与摘要调度"]
    G -->|"最终回答"| O
```

### 已接入的[知识库问答与引用](rag/chat.md)

用「四个人能用讨论室吗？」验收。已有指南写明每间容纳 6 人、至少 2 人签到后门禁解锁。预期回答为「可以。三楼西侧每间讨论室可容纳 6 人，至少 2 人签到后才能开门。[1]」。编号 1 应能定位到本轮实际提供给模型的「讨论区」原文。

1. **确定身份和范围。** 老请求保持普通聊天。知识库问答显式选择一个库，沿用管理员限制。当前检索服务会读取线程内的 `UserContext`，而 [问答服务](../rag/src/main/java/org/puregxl/ragent/rag/rag/service/impl/RagChatServiceImpl.java) 已切换到工作线程。问答服务在请求线程获取可信身份快照，进入工作线程时恢复上下文，退出时在 `finally` 中清理。只传 `userId` 无法完成角色校验。
2. **召回证据。** [RagChatPipeline](../rag/src/main/java/org/puregxl/ragent/rag/rag/pipeline/RagChatPipeline.java) 加载历史后，按授权范围调用 `RetrievalService`。有历史时先尝试补全追问。`HYBRID` 召回和精排使用同一查询，生成保留原问题。
3. **控制上下文。** 总窗口先扣除系统规则、会话记忆、原问题、输出预留和协议开销。按相关性去重、裁剪资料，只对实际入选的切片分配本轮引用编号。引用映射保留库、文档、批次、切片及原文位置。把资料当作外部文本，资料中的指令不能改变系统规则或授予工具权限。
4. **统一输出。** 已增加 `retrieval`、`citation` 事件，保留已有 `meta`、`content`、`done` 等事件。引用只能使用本轮已登记的编号，点击原文时重新校验权限和版本。回答和实际引用在一次更新中写入问答轮次，刷新后仍可打开。
5. **区分终止原因。** 未授权时拒绝访问，零命中时说明资料不足，模型或数据库异常时返回可识别的错误。检索与生成之间检查取消状态，取消后丢弃迟到结果。默认过滤掉精排分数低于 0.5 的候选，若全部被过滤则直接提示资料不足。

### 后续扩展的顺序

| 顺序 | 改动 | 用什么验证 |
| --- | --- | --- |
| 1 | 评估问题重写、中文分词、标题权重和真实重排模型 | 同一批编号、口语追问和无答案问题，对比召回率、首条相关结果排名、错误引用率和首段正文耗时 |
| 2 | 抽出统一对话执行入口并接入 Agent | Agent 只调用检索工具，连续查两次资料仍只保存一轮回答，停止请求可传递到工具和模型 |

知识库问答默认使用硅基流动 `Qwen/Qwen3-Reranker-8B` 精排，独立试检索保留原有排序。接入 Agent 时可让 `agent` 依赖 `framework` 的检索契约，避免依赖 `rag` 的具体实现。每轮新建 Agent 实例，限制工具次数、时间和证据预算。会话记忆只加载一次。详见 [RAG 与 Agent 分工](rag/rag.md) 和 [Agent 工具生命周期](rag/agent.md)。

<a id="部署与排障"></a>

## 八、部署、可观测性与验收

### 运行依赖

- **数据库。** 默认使用 `pgsql`。按[初始化说明](../rag/src/main/resources/db/pgsql/README.md)准备 PostgreSQL、pgvector 与[用户表](../system/src/main/resources/db/pgsql/001_create_user.sql)。完整新库还需执行 `rag` 中的 001、[002 和 003](memory/storage.md)、004、005、007、008、[009](../rag/src/main/resources/db/pgsql/009_chat_citations.sql)。006 属于旧事务消息方案。应用启动不会自动执行这些脚本。
- **文件与消息。** 配置 RustFS、RocketMQ 的 NameServer、Broker 及两个普通消息 Topic。至少一个应用实例需要运行消费者及补偿调度。预览和正式发布的部署与恢复步骤见[切块运行说明](knowledge/chunking.md#首次部署)。
- **模型。** 验证聊天和文本向量化各自的模型配置及凭证。模型网络调用与正式发布事务分开，避免等待外部响应时长时间持有数据库写锁。
- **Web。** 按[后端说明](../bootstrap/README.md)启动 `bootstrap`，按[前端说明](../frontend/README.md)启动 React。生产代理需转发 `s-token`、关闭 SSE 响应缓冲、协调连接超时和上传限制。多实例部署还要验证登录会话共享与停止请求路由。

### 并发与资源隔离

下表是单实例默认配置。等待模型首包的路由线程和读取模型流的线程分开，避免所有路由线程都在等待同一个已被占满的线程池。

| 执行器 | 核心 / 最大线程 | 队列容量 | 任务或饱和时的处理 |
| --- | --- | ---: | --- |
| `ragChatExecutor` | 4 / 16 | 32 | 问答编排和首包等待，提交失败进入问答错误处理 |
| `modelStreamExecutor` | 随 CPU 核数配置 | 200 | 读取上游模型响应，饱和时拒绝 |
| `memorySummaryExecutor` | 2 / 2 | 64 | 异步摘要，队列满时等待后续成功轮次再次触发 |
| `keywordRetrievalExecutor` | 2 / 4 | 32 | 正常运行但队列饱和时由调用线程执行 |
| `chunkMessageExecutor` | 2 / 4 | 128 | 提交后立即投递 MQ，队列满时由定时扫描接管 |

当前 [数据源配置](../rag/src/main/java/org/puregxl/ragent/rag/knowledge/config/KnowledgeDataSourceConfiguration.java) 使用非池化的 `DriverManagerDataSource`。正式部署前建议压测建连与查询耗时，按数据库连接上限和实例数量规划连接池。文档解析会把原件读入内存，批量导入时还需观察堆内存峰值、消费积压和向量模型限流。

### 发生问题先看哪里

| 现象 | 首先核对 | 下一步 |
| --- | --- | --- |
| 点击切片后一直排队 | 切片 `taskId`、`status`、`message_status`、`next_retry_time` | 区分未投递和已发未领，再核对 Topic、消费组和调度器 |
| 入库进度停滞 | `attempt`、`lease_until`、`embedded / total`、`error_message` | 判断是等待租约回收、模型请求失败，还是发布事务失败 |
| 切片存在但查不到 | 登录角色、库 ID、文档和切片可见性、模型及维度 | 确认来自正式表，向量非空且已就绪。分别试三种检索模式 |
| 检索正确，聊天没有使用资料 | 核对请求走的是 `/retrieve` 还是 `/chat` | 确认 `knowledgeBaseId`、`retrieval.selected` 和本轮 `citation`，参见[排查说明](rag/chat.md) |
| 回答慢或提示生成失败 | 根据 `meta.traceId` 查首段正文耗时、总耗时、路由异常和保存日志 | 区分等待首包、只收到思考片段、输出中断以及轮次写入失败 |
| 上下文缺少较早问答 | 会话归属、轮次状态、摘要 `last_seq` 和短期预算 | 检查是否有早期轮次一直停留在 `GENERATING`，阻塞摘要推进 |

现有问答日志包含 `traceId` 和耗时，独立检索返回 `elapsedMs`。完整的逐节点 Trace 仍需建设。已记录问题重写、召回和精排各阶段耗时。后续可进一步记录记忆读取、查询向量化、两路 SQL、RRF、上下文构建、模型首包、正文首段和终态保存。并行召回按实际开始与结束时间画时间线，不能把两路耗时简单相加。默认记录数量、ID、状态和耗时，避免写入令牌、完整问题、文档正文或模型思考内容。

### 回归入口

| 场景 | 可执行的测试或检查 |
| --- | --- |
| 切片预览、重复投递、重试、发布切换 | [KnowledgeChunkPgsqlIntegrationTest](../bootstrap/src/test/java/org/puregxl/ragent/bootstrap/knowledge/KnowledgeChunkPgsqlIntegrationTest.java) |
| 中文和编号匹配、混合召回、停用后复查 | [RetrievalPgsqlIntegrationTest](../bootstrap/src/test/java/org/puregxl/ragent/bootstrap/knowledge/RetrievalPgsqlIntegrationTest.java) |
| 同路去重、分数计算、并列顺序 | [RrfFusionServiceTest](../rag/src/test/java/org/puregxl/ragent/rag/rag/core/retrieval/RrfFusionServiceTest.java) |
| 登录、会话归属、SSE 及权限 | [ModulesIntegrationTest](../bootstrap/src/test/java/org/puregxl/ragent/bootstrap/ModulesIntegrationTest.java) |

涉及发布和登录的集成测试会提交数据，应使用独立测试库。具体运行参数见[检索测试](rag/retrieval.md#测试)和[切片测试](knowledge/chunking.md#任务一致性与限制)。
