# 文档切块与向量化

文档上传到 RustFS 后，点击「开始切分」提交异步任务。预览阶段不调用模型。点击「确认入库」后，后台把切片文本发送到硅基流动，向量和正文一起写入 PostgreSQL。管理员可以通过[检索接口](../rag/retrieval.md)检查正式切片的命中情况，也可以[在聊天中选库并回查原文](../rag/chat.md)。

## 从页面到正式切块

```mermaid
sequenceDiagram
    participant UI as ChunkEditor
    participant API as KnowledgeChunkService
    participant DB as PostgreSQL
    participant D as ChunkTaskDispatcher
    participant MQ as RocketMQ
    participant P as ChunkPreviewListener
    participant E as ChunkEmbeddingListener
    UI->>API: POST chunks/preview
    API->>DB: 插入 QUEUED 任务，投递状态 PENDING
    DB-->>API: 提交成功
    API->>D: AFTER_COMMIT 提交异步发送
    API-->>UI: taskId
    D->>DB: 条件领取发送资格
    D->>MQ: 切片普通消息，携带 taskId、stage 和 attempt
    MQ->>P: 投递切片消息
    P->>DB: 按代次领取并标记 SPLITTING
    P->>P: 读取 RustFS，校验摘要，切分与统计
    P->>DB: 事务保存快照并标记 PREVIEW
    UI->>API: GET chunks/tasks/{taskId}
    UI->>API: GET chunks/preview/{taskId}
    UI->>API: POST chunks/confirm
    API->>DB: 同一事务更新任务、文档和投递状态
    DB-->>API: 提交成功
    API->>D: AFTER_COMMIT 提交异步发送
    D->>DB: 条件领取发送资格
    D->>MQ: 向量化普通消息
    MQ->>E: 投递向量化消息
    E->>DB: 按代次领取并标记 PROCESSING
    loop 每批最多 16 个切片
        E->>E: 硅基流动生成文本向量
        E->>DB: 保存向量和已完成数量
    end
    E->>DB: 事务替换正式切片与向量，标记 READY
    UI->>API: GET chunks 读取正式切片
```

页面每秒查询任务，当前标签页按用户和文档保存任务 ID。试切进入 `SPLITTING` 显示 10%，完成解析和切分后显示 75%，快照提交后到 100%。这是阶段进度，不代表已处理的字节数。确认后重新计算进度，向量化从 5% 到 95%，同时显示 `embedded / total`。正式发布成功后才显示 100%。

- `SPLIT_FAILED` 表示没有可发布的快照，点击「重新切分」创建新任务。
- `FAILED` 表示发布失败。有效期内可重试，继续处理尚未落盘的向量。模型调用成功到批次提交之间若进程崩溃，当前批次可能再次调用模型。
- 接口成功表示任务已持久化。MQ 暂时不可用时仍可提交，前端沿用原有轮询。重试耗尽后，试切进入 `SPLIT_FAILED`，入库进入 `FAILED`，可从页面重新切分或重试入库。
- 消费者先校验阶段，再用任务 ID、状态和 `attempt` 原子领取。领取递增代次，每批保存进度时续租。错投、重复投递或旧代次不能触发另一个阶段。
- `knowledge_chunk_preview` 保存预览和向量检查点，`knowledge_chunk` 保存正式正文和向量。分页与详情不返回向量。旧文档可手动重新切分并确认以补齐向量。

## 事务提交后投递与定时补偿

| 阶段 | 默认普通消息 Topic | 默认消费组 | 允许领取的状态 |
| --- | --- | --- | --- |
| 试切 | `RagentChunkPreviewNormal` | `ragent-chunk-preview-consumer` | `QUEUED` |
| 确认、入库重试 | `RagentChunkEmbeddingNormal` | `ragent-chunk-embedding-consumer` | `PENDING` |

两个监听器各有两个消费线程，共用生产者组 `ragent-chunk-producer`。消息键为 `taskId:stage:attempt`，正文仅包含这三个字段。文件、用户信息、参数和向量均不放入消息。

1. `KnowledgeChunkServiceImpl` 在同一个 PostgreSQL 事务里写业务数据和投递状态，发布 Spring 本地事件。重复请求返回原任务。事务回滚时不会投递。
2. `ChunkTaskDispatcher.afterCommit` 在提交成功后立即把发送工作交给独立线程池。接口无需等待 Broker。线程池拒绝或进程退出时，已提交的任务仍可由调度器找回。
3. 即时投递和定时补偿都通过 Mapper XML 的 `claimSending` 领取发送资格。条件包括阶段、任务 ID、消费代次和到期时间。每次领取生成独立的 `send_token`，随后在数据库事务外调用 `syncSend`。
4. 只有当前令牌能回写发送结果。若消费者先收到消息，它会在领取任务时清除令牌、递增代次并设置执行租约。迟到的发送回执不会改写消费者状态。
5. 发送成功后、回写之前崩溃可能产生重复消息。消费端仍使用业务状态和 `attempt` 条件更新保证同一代次最多领取一次。执行超时后外部模型调用仍有可能重复。

### 补偿条件

每轮扫描结束后等待 30 秒。两个阶段每轮各取最多 32 个到期任务。正常路径不等待扫描。

| 任务表中的状态 | 到期条件与处理 |
| --- | --- |
| 排队且 `message_status=PENDING` | `next_retry_time` 到期可发。首次立即发送，连续失败后分别等待 30、60、120、300 秒 |
| 排队且 `SENDING` | 发送资格有效期 30 秒，超时由其他线程持新令牌补投 |
| 排队且 `SENT` | 收到 `SEND_OK` 后等待消费者领取，120 秒无人领取可补投 |
| 投递 `FAILED` | 连续五次发送失败，停止自动发送，同时记录任务和文档的相应失败状态 |
| 执行中 | `lease_until` 到期后按原阶段重新排队并投递。新消费者领取后，旧代次不能再写入 |

## 首次部署

按[数据源文档](../../rag/src/main/resources/db/pgsql/README.md)初始化 PostgreSQL 和 pgvector。新环境按顺序执行 001、004、005、007、008，跳过旧事务凭证脚本 006。已执行 005 或 006 的环境继续执行 007、008 和各自的校验脚本。切换前停止旧版进程，避免两套调度器同时运行。

007 复用 `knowledge_chunk_task`，旧排队任务立即可补投，执行中的任务保留租约。旧凭证表为空时移除，有历史数据则保留备份，应用不再读写。旧事务 Topic 不复用，已自定义环境变量的部署也需改用普通消息 Topic。

```bash
psql -v ON_ERROR_STOP=1 -f rag/src/main/resources/db/pgsql/007_chunk_delivery.sql
psql -v ON_ERROR_STOP=1 -f rag/src/main/resources/db/pgsql/007_verify_chunk_delivery.sql
psql -v ON_ERROR_STOP=1 -f rag/src/main/resources/db/pgsql/008_keyword_search.sql
psql -v ON_ERROR_STOP=1 -f rag/src/main/resources/db/pgsql/008_verify_keyword_search.sql
docker start rmqnamesrv rmqbroker
for topic in RagentChunkPreviewNormal RagentChunkEmbeddingNormal; do
  docker exec rmqbroker sh mqadmin updateTopic -n rmqnamesrv:9876 -b 127.0.0.1:10911 -t "$topic" -r 4 -w 4 -a +message.type=NORMAL
done
```

配置 `SILICONFLOW_API_KEY` 后启动应用。默认 `ROCKETMQ_NAME_SERVER=127.0.0.1:9876`。环境间隔离 `CHUNK_PRODUCER_GROUP`、`CHUNK_PREVIEW_TOPIC`、`CHUNK_EMBEDDING_TOPIC`、`CHUNK_PREVIEW_CONSUMER_GROUP` 和 `CHUNK_EMBEDDING_CONSUMER_GROUP`。至少有一个实例启用 `CHUNK_WORKER_ENABLED=true`。关闭 worker 的实例仍在事务提交后发送消息。

知识库模型留空时，首次发布写入 `qwen3-vl-embedding-8b` 和 4096。已指定其他模型或维度的知识库会拒绝发布，避免混用不同模型的向量。[硅基流动接口](https://api-docs.siliconflow.cn/docs/api/embeddings-post)接收切片文本数组，服务校验每条响应的序号、数量和[模型原生维度](https://huggingface.co/Qwen/Qwen3-VL-Embedding-8B)。当前不将图片或 PDF 原件上传给模型。

007 校验应返回三个字段和一个索引，异常任务查询为空。回退前停止接收新任务，等待活动任务处理完毕，停止应用并备份数据，然后执行 [007 回滚脚本](../../rag/src/main/resources/db/pgsql/007_rollback_chunk_delivery.sql)。回退到旧事务消息版还需恢复 006 和原 Topic 配置。

## 试切与确认

所有路径均相对于 `/knowledge-base/{kb-id}/docs/{document-id}/chunks`。沿用 `s-token` 请求头，响应为统一的 `Result`。ID 在 JSON 响应中都是字符串。预览和任务限发起账号访问，正式切片沿用现有知识库的管理权限。

| 方法 | 相对路径 | 用途 |
| --- | --- | --- |
| POST | `/preview` | 返回 taskId 和排队状态，任务进入 PREVIEW 后再请求快照 |
| GET | `/preview/{previewId}` | 按序号分页查看快照 |
| POST | `/confirm` | 只接收 `{"previewId":"…"}`，提交异步任务。重复确认返回同一任务 |
| GET | `/tasks/{taskId}` | 查看 `status`、`progress`、`embedded`、`attempt`、`total`、`published` 和 `errorMessage` |
| POST | `/tasks/{taskId}/retry` | 重试仍有有效快照且版本一致的失败任务 |
| GET | 根路径 | 查询正式切片，默认 `pageNum=1&pageSize=10`，每页最多 100 条 |
| GET | `/{id}` | 根据正式切片 ID 读取详情 |

以下示例需要已登录的 `TOKEN` 和此前上传返回的 `KB_ID`、`DOC_ID`，以及 jq。

```bash
url="http://127.0.0.1:18080/knowledge-base/${KB_ID}/docs/${DOC_ID}/chunks"
auth="s-token: $TOKEN"
preview=$(curl -sS -H "$auth" -H 'Content-Type: application/json' \
  -d '{"strategy":"AUTO","chunkSize":800,"chunkOverlap":100,"cleanText":true}' "$url/preview")
echo "$preview" | jq .
pid=$(echo "$preview" | jq -er '.data.taskId')
while true; do
  state=$(curl -fsS -H "$auth" "$url/tasks/$pid" | jq -er '.data.status') || exit 1
  case "$state" in
    PREVIEW) break ;;
    QUEUED|SPLITTING) sleep 1 ;;
    *) echo "$state"; exit 1 ;;
  esac
done
curl -sS -H "$auth" "$url/preview/$pid?pageNum=1&pageSize=20" | jq .
```

检查预览结果后再提交。相同参数的在途请求复用同一任务。任务结束后可再次试切。

```bash
curl -sS -H "$auth" -H 'Content-Type: application/json' \
  -d "{\"previewId\":\"$pid\"}" "$url/confirm" | jq .
# 任务 ID 与预览 ID 相同。轮询到 READY 后再取正式页。
curl -sS -H "$auth" "$url/tasks/$pid" | jq .
curl -sS -H "$auth" "$url?pageNum=1&pageSize=20" | jq .
```

## 解析与切片规则

省略切片长度或重叠时，取文档当前配置。长度为 1 到 100000 个 Unicode 码点，重叠非负且小于长度。清洗默认打开，统一换行、移除行尾空白和多余空行。关闭清洗也会保留解析器自身的格式处理。

省略 `strategy` 或传入 `AUTO` 时，系统根据上传时记录的原始扩展名选择结构切块器。修改展示名称不影响路由。预览和任务将模式保存为 `AUTO`，历史任务仍保留原策略。

| 文件 | AUTO 切块规则 |
| --- | --- |
| TXT | UTF-8，支持 BOM。整篇正文按段落递归细分 |
| Markdown | UTF-8，支持 BOM。按 CommonMark 顶层标题分章，保留层级，围栏代码里的井号不参与分章 |
| PDF | 逐页提取文字层，页内根据行间距和缩进识别段落，保留原始页码。纯扫描件需先做 OCR |
| DOC、DOCX | 根据标题样式或大纲级别分章。段落和表格按原顺序归入当前章节，无标题时按正文处理 |
| PPT、PPTX | 每张有文字的幻灯片独立切块，提取文本、表格和组合形状。超长页的各块保留相同页码和幻灯片标题 |
| CSV、XLS、XLSX | 按工作表合并完整行，首条非空记录作为列名，空列名按列号补齐。CSV 使用 UTF-8，行号按逻辑记录计算。Excel 使用缓存的公式结果 |

例如 Markdown 中依次出现一级标题 Redis、二级标题 持久化、三级标题 RDB，随后是正文。每个子块的 `heading` 都是 `Redis > 持久化 > RDB`，`content` 只保存正文。紧接子标题的空父章节不单独生成切块，无正文的叶子标题会保留。两个同名章节仍然独立切分。

`AUTO` 遇到超长章节、页面或单条表格记录时使用递归算法。也可手动指定以下策略。

- `RECURSIVE` 依次尝试空行、换行、句末标点和空白。同级单元按长度合并，仅超长单元继续细分，最后按固定长度切分。重叠部分计入每块长度。
- `FIXED_SIZE` 按固定长度滑动窗口，保留指定数量的重叠码点。
- `TABLE` 仅用于 CSV 和 Excel，与表格的自动模式相同。相邻整行不重叠，只有单行过长才拆分并应用重叠。

手动选择两种文本算法时，Markdown 和 Word 保留当前标题，表格逐行处理。任何模式都不会跨章节、页面、工作表重复上文。

切片按文档内序号从 1 开始排列。章节、页面和工作表边界互相独立，来源可见于 `heading`、`startPage`、`endPage`、`metadata.sheet`、`metadata.startRow` 和 `metadata.endRow`。图片、复杂排版和宏不属于本次提取范围。

## 任务一致性与限制

- 每个实例最多同时试切两份文件。原件最多 50 MiB，Office 压缩包最多 5000 项、解压后最多 128 MiB。正文限制 400 万个 Java 字符，单次最多 10000 个切片，含重叠和标题的切片文本最多 800 万个 Java 字符。
- PostgreSQL 的 `knowledge_chunk_task` 保存任务和参数，`knowledge_chunk_preview` 保存预览正文。默认有效期 24 小时，可用 `CHUNK_PREVIEW_HOURS` 调整。清理任务每分钟处理最多 100 份过期快照。排队和执行中的任务跳过清理。
- 工作租约为 5 分钟，超时后由调度器重新投递。只有存在其他工作实例时才应设置 `CHUNK_WORKER_ENABLED=false`。
- 同一文档同时只允许一个待发布或执行中的任务。原件或当前正式批次已变化时，旧快照需重新生成。正式发布按 200 条分批写入同一事务，成功时更新文档的长度和重叠参数。失败会回滚旧切片的逻辑删除，保留既有正式内容。已发布数量在事务成功后一次更新到总数。
- 仅在独立、可丢弃且已执行 001、004、005、007 和 008 的测试库运行 `mvn -pl bootstrap -am -Dchunk.pgsql.test=true -Dtest=KnowledgeChunkPgsqlIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test`。测试跨事务提交，使用模拟对象存储，会留下测试记录。

### RocketMQ 联调

预先准备独立的 `RagentChunkPreviewNormalIT` 和 `RagentChunkEmbeddingNormalIT` 两个普通消息 Topic（按上方命令替换主题名），并在以 `chunk_mq_` 开头的测试 schema 中执行 001、004、005 和 007。以下测试使用真实 RocketMQ、PostgreSQL 与本地模型 HTTP 服务，需使用 JDK 17。只在可丢弃的环境执行。

```bash
mvn -pl bootstrap -am -Dchunk.mq.test=true -Dchunk.pgsql.test=true \
  '-Dspring.datasource.url=jdbc:postgresql://127.0.0.1:5432/ragent_v2?currentSchema=chunk_mq_test,public' \
  -Dtest=ChunkRocketMqIntegrationTest,KnowledgeChunkPgsqlIntegrationTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```
