# 在线检索与引用

[返回架构总览](rag.md) · [Agent 调用方式](agent.md) · [切片如何发布](../knowledge/chunking.md)

**第二阶段已实现**　管理员可以在单个知识库中使用向量、关键词或 RRF 混合检索。独立接口返回正文、来源、排序分数和耗时。`/rag/v3/chat` 仍按原有会话记忆生成回答。文末的 Prompt 和引用展示属于下一阶段。

## 试一次检索

启用 `pgsql` 配置，按[数据库说明](../../rag/src/main/resources/db/pgsql/README.md#008-关键词检索迁移)完成 008 迁移，再按[文档切块与向量化](../knowledge/chunking.md)发布[座位预约指南](../knowledge/samples/02-座位预约.md)。将管理员登录返回的 `data.token` 和目标知识库 ID 分别赋给 `TOKEN` 和 `KB_ID`。向量与混合检索需要访问与入库相同的 Embedding 模型。纯关键词检索无需调用模型。

```bash
curl -sS -X POST "http://127.0.0.1:18080/knowledge-base/${KB_ID:?请指定知识库}/retrieve" \
  -H "s-token: ${TOKEN:?请先登录管理员账号}" \
  -H 'Content-Type: application/json' \
  -d '{"query":"四个人能用讨论室吗？","mode":"HYBRID","topK":5}'
```

| 输入 | 约定 |
| --- | --- |
| 路径 `kb-id` | 只检索这一个知识库。缺少或传入多个库时，服务拒绝执行 |
| `query` | 必填，非空白，最长 500 个字符，去除首尾空白后检索 |
| `mode` | `VECTOR`（默认）、`KEYWORD` 或 `HYBRID` |
| `topK` | 可选，1 到 50，默认 5 |
| `scoreThreshold` | 可选，余弦相似度下限，范围 [-1, 1]，包含边界。默认 -1。只过滤向量候选，混合模式仍可返回仅关键词命中的切片。纯关键词模式请省略此字段 |

成功时检查 `code` 为 `"0"`，再读 `data.hits`。下例的 ID、耗时和分数仅用于说明返回格式。

```json
{
  "code": "0",
  "data": {
    "query": "四个人能用讨论室吗？",
    "elapsedMs": 125,
    "hits": [
      {
        "knowledgeBaseId": "1001",
        "documentId": "2001",
        "documentName": "02-座位预约.md",
        "batchId": "3001",
        "chunkId": "4001",
        "heading": "海岬图书馆座位预约指南（模拟数据） > 选择区域 > 讨论区",
        "content": "三楼西侧的四间讨论室每间可容纳 6 人。至少 2 人签到后，门禁才会解锁。",
        "vectorRank": 2,
        "vectorScore": 0.82,
        "keywordRank": 1,
        "keywordScore": 0.03,
        "score": 0.03252247488101534
      }
    ]
  }
}
```

分页文档另有 `startPage`、`endPage`，表格行号和工作表保存在 `metadata`。雪花 ID 以字符串返回。未命中时 `hits` 为空数组。模型和数据库错误会走异常处理，不能当作零命中。

## 管理员权限

[检索入口](../../rag/src/main/java/org/puregxl/ragent/rag/knowledge/controller/KnowledgeRetrievalController.java)从登录上下文绑定用户 ID，从路径取得知识库范围。服务层要求当前登录角色为 `admin`，并核对请求里的用户 ID。未登录请求由登录拦截器拒绝，返回 HTTP 401。普通用户得到统一的非零业务码和「权限不足」，不会查询知识库或调用模型。角色来自登录时的会话，角色变更后应重新登录。

三种检索方式共用上述权限校验。已有知识库管理、切片分页与下载接口的权限规则保持原样。当前检索为同步调用，后续接入异步问答和工具时要显式传递、恢复并清理服务端认证上下文。不要将角色、用户 ID 或工具授权交给模型填写。

## 公共接口与实现

[RetrievalService](../../framework/src/main/java/org/puregxl/ragent/framework/retrieval/RetrievalService.java) 和[请求及结果模型](../../framework/src/main/java/org/puregxl/ragent/framework/retrieval/model)位于 `framework`，由 `rag` 的 [DefaultRetrievalService](../../rag/src/main/java/org/puregxl/ragent/rag/rag/core/retrieval/DefaultRetrievalService.java) 实现。服务接收 `RetrievalRequest`，返回 `RetrievalResult`。只需调用一次，无需创建会话。

```java
RetrievalRequest request = RetrievalRequest.builder()
        .userId(UserContext.getUserId())
        .knowledgeBaseIds(List.of(knowledgeBaseId))
        .query("四个人能用讨论室吗？")
        .mode(RetrievalMode.HYBRID)
        .topK(5)
        .build();
RetrievalResult result = retrievalService.retrieve(request);
```

[Retriever](../../rag/src/main/java/org/puregxl/ragent/rag/rag/core/retrieval/retriever/Retriever.java) 表示单路召回。服务校验身份、参数和库状态，把库 ID、发布模型、查询和候选上限封装成只读参数。未发布且尚无模型配置的知识库返回空列表。

| 模式 | 召回过程 | 返回的 `score` |
| --- | --- | --- |
| `VECTOR` | `VectorRetriever` 调用 `EmbeddingService.embed(query, modelId)`，使用入库时的 4096 维模型。pgvector 通过 `<=>` 按余弦距离排序 | 1 减余弦距离 |
| `KEYWORD` | `KeywordRetriever` 匹配标题和正文的 `search_terms`，通过 GIN 索引支持全文检索 | PostgreSQL `ts_rank` |
| `HYBRID` | 两路独立召回，按切片 ID 去重，按名次融合，复查可见性后取前 K 条 | RRF 分数 |

### PostgreSQL 怎样匹配关键词

[008 迁移](../../rag/src/main/resources/db/pgsql/008_keyword_search.sql)给正式切片增加存储生成列。标题、正文和请求共用分词函数。`讨论室` 生成 `讨论` 和 `论室`，连续中文用相邻双字匹配，独立的单字单独保留。查询单个汉字无法匹配较长词内部的字。英文忽略大小写，字母和数字之间的连字符、下划线保留。

发布[读者服务样例](../knowledge/samples/01-读者服务.txt)后，试用 `{"query":"HJ-07 几点开放？","mode":"KEYWORD"}`。关键词通道要求至少匹配一个带连字符或下划线的完整词，`HJ-070` 不匹配 `HJ-07`。没有这类词时，命中任意词元即可入选。查询词去重后参与排序，纯标点返回空列表。生成列只保留不同词元，排名反映匹配覆盖程度，同一词重复出现不会加分。

### RRF 怎么排

混合检索把关键词查询交给有界线程池，当前线程同时执行向量化和向量查询。已有事务时两路共用当前线程，保证能读到事务内的变更。任一路失败都会向上抛出异常。

[配置](../../bootstrap/src/main/resources/application.yml)中 `rag.retrieval.candidate-limit` 默认 20，取值 1 到 500。每路取它与请求 `topK` 中较大的数量，避免在融合前就丢掉候选。`rag.retrieval.rrf-k` 默认为 60，必须为正数。

[RrfFusionService](../../rag/src/main/java/org/puregxl/ragent/rag/rag/core/retrieval/fusion/RrfFusionService.java) 按 `chunkId` 合并，每路首次命中的贡献为 `1 / (k + rank)`。名次从 1 开始，缺失的通道贡献为 0。上例的向量第 2 名、关键词第 1 名，共得 `1/62 + 1/61 ≈ 0.03252`，高于仅向量第 1 名的 `1/61 ≈ 0.01639`。同分按切片 ID 数值升序。混合结果保留两路名次和原始分数，缺失的通道对应字段为空。不同模式的分数不可直接比较。

### 可见范围

[KnowledgeChunkMapper.xml](../../rag/src/main/resources/org/puregxl/ragent/rag/knowledge/mapper/KnowledgeChunkMapper.xml) 中两路共用相同的范围校验。查询时复核模型、维度、知识库 ID，以及库、文档和切片的启用状态与删除标记。只读取向量非空且 `vector_status = READY` 的正式切片。两路读取时刻可能不同，混合检索在截取前 K 条前再批量检查一次候选 ID，剔除期间失效的切片。

文档重新发布时，旧版 A 已生效，新版 B 正在入库或发布失败，文档的处理状态可能是 `PROCESSING` 或 `FAILED`。只要文档仍启用，A 的正式切片就应继续可查。B 成功提交后，旧切片逻辑删除，下一次查询切换到 B。预览表不参与检索。

## 测试

`DefaultRetrievalServiceTest` 覆盖访问控制、参数、向量校验和取消。以下命令使用已执行知识库脚本 `001`、`004`、`005`、`008` 的独立测试库，真实 pgvector 计算距离，测试替身提供确定的查询向量。测试数据由事务回滚。

```bash
mvn -pl bootstrap -am test -Dtest=DefaultRetrievalServiceTest,RrfFusionServiceTest,RetrievalPgsqlIntegrationTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Dretrieval.pgsql.test=true \
  -Dspring.datasource.url="${RAG_TEST_PGSQL_URL:?请指定独立测试库 JDBC 地址}"
```

[切片集成测试](../../bootstrap/src/test/java/org/puregxl/ragent/bootstrap/knowledge/KnowledgeChunkPgsqlIntegrationTest.java)另有预览、重新发布和批次切换用例。[模块集成测试](../../bootstrap/src/test/java/org/puregxl/ragent/bootstrap/ModulesIntegrationTest.java)通过真实 HTTP 登录验证未登录、普通用户和管理员三条路径。这两组会提交数据，只在独立测试库中运行。

## 下一阶段如何把证据交给模型

以[预约指南](../knowledge/samples/02-座位预约.md)为例。用户问「四个人能用讨论室吗？」。下面是交给模型的一条参考资料示例，编号只在本轮有效。

```json
{
  "ref": 1,
  "document": "02-座位预约.md",
  "heading": "海岬图书馆座位预约指南（模拟数据） > 选择区域 > 讨论区",
  "content": "三楼西侧的四间讨论室每间可容纳 6 人。至少 2 人签到后，门禁才会解锁。"
}
```

`RagPromptBuilder` 应将回答规则放在系统指令中，明确引用的文档只提供资料。按普通消息传递结构化证据，文档内的指令不参与工具决策。先为历史、当前问题和输出预留 Token，再按相关性装入能放下的切片。最后追加一次用户原问题。

预期回答为「可以。三楼西侧的讨论室每间可坐 6 人，至少 2 人签到后才能开门。[1]」

引用编号由服务端按实际进入上下文的切片分配，并映射到文档、批次、切片和位置。前端只展示本轮已登记的来源。打开原文时重新校验权限和版本，旧版本不可用时提示资料已更新。

## 问答接入后的验收场景

| 场景 | 预期结果 |
| --- | --- |
| 问「讨论室坐得下四个人吗」 | 命中讨论区，答案中的容量和来源都能回到同一条切片 |
| 只试切，尚未确认 | 新快照不参与检索。已有正式版本时仍可命中旧版 |
| 命中低于设定阈值 | 知识问答明确说明资料不足，不补造引用 |
| 模型超时或数据库异常 | 与零命中分开处理，保留失败阶段及 `traceId` |
| 禁用某个文档，或请求越权知识库 | 返回内容、传给模型的上下文和引用里都没有相关切片 |
| 用户在向量化时停止 | 不再启动后续查询和生成，仅结束当前轮次一次 |

使用现有 [RerankService](../../infra/src/main/java/org/puregxl/ragent/infra/rerank/RerankService.java) 时，通过切片 ID 将排序结果映射回 `KnowledgeHit`，保留原始来源和向量得分。当前 [模型配置](../../bootstrap/src/main/resources/application.yml) 的 `passthrough` 只按原顺序截取，评估重排前需要接入真实模型。
