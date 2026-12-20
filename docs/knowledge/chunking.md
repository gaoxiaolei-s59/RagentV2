# 文档切块接口

上传的原件保存在 RustFS。用户试切后查看临时结果，确认时发布同一份快照。切片成功后的文档状态为 `READY`，切片向量状态为 `PENDING`。本阶段不调用模型、生成向量或修改聊天流程。

## 从页面到正式切块

从 [React 知识库页面](../../frontend/src/Knowledge.jsx) 进入文档后，由 [ChunkEditor](../../frontend/src/ChunkEditor.jsx) 负责参数、试切结果、任务跟踪和正式分页。[请求层](../../frontend/src/knowledge.js) 复用登录态，通过同源代理携带 `s-token`。前端始终以字符串传递 ID。

```mermaid
sequenceDiagram
    actor U as 用户
    participant UI as React
    participant API as Spring Boot
    participant FS as RustFS
    participant DB as PostgreSQL
    participant W as 后台发布线程
    U->>UI: 创建或选择知识库并上传
    UI->>API: POST docs/upload
    API->>FS: 写入原件
    API->>DB: 保存文档信息和文件摘要
    API-->>UI: 返回文档 ID 和默认参数
    U->>UI: 调参并预览
    UI->>API: POST chunks/preview
    API->>FS: 读取原件
    API->>API: 解析、可选清洗、按文件结构切块、校验文件摘要
    API->>DB: 保存 PREVIEW 任务和临时快照
    API-->>UI: 返回 previewId、有效期和第一页
    U->>UI: 核对后确认
    UI->>API: POST chunks/confirm
    API->>DB: 校验归属、有效期和版本，将任务置为 PENDING
    API-->>UI: 返回 taskId
    W->>DB: 领取任务并标记 PROCESSING
    W->>DB: 事务内替换正式切块，成功标记 READY
    loop 每 2 秒直到终态
        UI->>API: GET chunks/tasks/{taskId}
        API-->>UI: 任务状态和失败原因
    end
    alt READY
        UI->>API: GET chunks 分页查看正式切块
    else FAILED
        U->>UI: 重试原任务或重新预览
    end
```

| 数据位置 | 生命周期 |
| --- | --- |
| `knowledge_base` | 知识库配置，提供新文档的默认长度和重叠 |
| RustFS 和 `knowledge_document` | RustFS 保存原件，文档表记录对象位置、SHA-256、切块参数及处理状态 |
| `knowledge_chunk_task` | 一次试切对应一条记录。确认沿用该记录，`previewId`、`taskId` 和发布后的 `batchId` 相同 |
| `knowledge_chunk_preview` | 保存试切结果。默认有效期 24 小时，确认时复用原快照，无需再次解析文件 |
| `knowledge_chunk` | 正式切块，按文档和批次管理。重切成功时整批替换，失败保留之前的切块 |

文档和任务的状态含义不同。刚上传的文档是 `PENDING`，此时尚无任务。试切只创建 `PREVIEW` 任务，不修改正式内容。确认后任务进入 `PENDING` 队列，文档进入 `PROCESSING`。后台领取后任务才进入 `PROCESSING`。任务进度按整批提交，页面不推算中间百分比。

## 首次部署

先初始化[知识库数据源](../../rag/src/main/resources/db/pgsql/README.md)。已有知识库的环境也需在启动新版前执行 [004 建表脚本](../../rag/src/main/resources/db/pgsql/004_create_chunking.sql)。脚本可重复运行，不回填历史切片的来源位置。

```bash
psql -v ON_ERROR_STOP=1 -f rag/src/main/resources/db/pgsql/004_create_chunking.sql
psql -v ON_ERROR_STOP=1 -f rag/src/main/resources/db/pgsql/004_verify_chunking.sql
```

请用目标 PostgreSQL 连接参数运行。预期返回两个新表名、五个新增字段，随后两项一致性检查应为空。测试环境如需回退，先停用新版并备份，再使用 [004 回滚脚本](../../rag/src/main/resources/db/pgsql/004_rollback_chunking.sql)。回滚会移除预览、任务记录、正式批次及来源字段，保留正式切片正文。

## 试切与确认

所有路径均相对于 `/knowledge-base/{kb-id}/docs/{document-id}/chunks`。沿用 `s-token` 请求头，响应为统一的 `Result`。ID 在 JSON 响应中都是字符串。预览和任务限发起账号访问，正式切片沿用现有知识库的管理权限。

| 方法 | 相对路径 | 用途 |
| --- | --- | --- |
| POST | `/preview` | 同步读取原件并校验 SHA-256，返回临时预览 ID、实际参数、总数、到期时间和第一页 |
| GET | `/preview/{previewId}` | 按序号分页查看快照 |
| POST | `/confirm` | 只接收 `{"previewId":"…"}`，提交异步任务。重复确认返回同一任务 |
| GET | `/tasks/{taskId}` | 查看 `status`、`attempt`、`total`、`published` 和 `errorMessage` |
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
pid=$(echo "$preview" | jq -er '.data.previewId')
curl -sS -H "$auth" "$url/preview/$pid?pageNum=1&pageSize=20" | jq .
```

检查预览结果后再提交。可反复试切，每次均产生独立快照。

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
- 状态按 `PREVIEW → PENDING → PROCESSING → READY / FAILED` 推进。确认不再读取文件。两个后台线程轮询，领取时增加尝试次数。租约为 5 分钟，应用重启后恢复排队及租约过期的任务。仅在另有工作实例时才应设置 `CHUNK_WORKER_ENABLED=false`。
- 同一文档同时只允许一个待发布或执行中的任务。原件或当前正式批次已变化时，旧快照需重新生成。正式发布按 200 条分批写入同一事务，成功时更新文档的长度和重叠参数。失败会回滚旧切片的逻辑删除，保留既有正式内容。已发布数量在事务成功后一次更新到总数。
- 仅在独立、可丢弃且已执行 001 和 004 的测试库运行 `mvn -pl bootstrap -am -Dchunk.pgsql.test=true -Dtest=KnowledgeChunkPgsqlIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test`。测试跨事务提交，使用模拟对象存储，会留下测试记录。
