# 在线检索与引用

[返回架构总览](rag.md) · [Agent 调用方式](agent.md) · [切片如何发布](../knowledge/chunking.md)

**第一阶段已实现**　管理员可以在单个知识库中检索已发布的正式切片。当前独立接口返回正文、来源、相似度和耗时，`/rag/v3/chat` 仍按原有会话记忆生成回答。文末的 Prompt 和引用展示属于下一阶段。

## 试一次检索

启用 `pgsql` 配置，按[文档切块与向量化](../knowledge/chunking.md)发布[座位预约指南](../knowledge/samples/02-座位预约.md)。将管理员登录返回的 `data.token` 和目标知识库 ID 分别赋给 `TOKEN` 和 `KB_ID`。检索需要访问与入库相同的 Embedding 模型。

```bash
curl -sS -X POST "http://127.0.0.1:18080/knowledge-base/${KB_ID:?请指定知识库}/retrieve" \
  -H "s-token: ${TOKEN:?请先登录管理员账号}" \
  -H 'Content-Type: application/json' \
  -d '{"query":"四个人能用讨论室吗？","topK":5}'
```

| 输入 | 约定 |
| --- | --- |
| 路径 `kb-id` | 只检索这一个知识库。缺少或传入多个库时，服务拒绝执行 |
| `query` | 必填，非空白，最长 500 个字符，去除首尾空白后向量化 |
| `topK` | 可选，1 到 50，默认 5 |
| `scoreThreshold` | 可选，余弦相似度下限，范围 [-1, 1]，包含边界。默认 -1，可先观察实际分数再选择阈值 |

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
        "score": 0.82
      }
    ]
  }
}
```

分页文档另有 `startPage`、`endPage`，表格行号和工作表保存在 `metadata`。雪花 ID 以字符串返回。未命中时 `hits` 为空数组。模型和数据库错误会走异常处理，不能当作零命中。

## 管理员权限

[检索入口](../../rag/src/main/java/org/puregxl/ragent/rag/knowledge/controller/KnowledgeRetrievalController.java)从登录上下文绑定用户 ID，从路径取得知识库范围。服务层要求当前登录角色为 `admin`，并核对请求里的用户 ID。未登录请求由登录拦截器拒绝，返回 HTTP 401。普通用户得到统一的非零业务码和「权限不足」，不会查询知识库或调用模型。角色来自登录时的会话，角色变更后应重新登录。

本阶段只限制向量检索。已有知识库管理、切片分页与下载接口的权限规则保持原样。当前检索为同步调用，后续接入异步问答和工具时要显式传递、恢复并清理服务端认证上下文。不要将角色、用户 ID 或工具授权交给模型填写。

## 公共接口与实现

[RetrievalService](../../framework/src/main/java/org/puregxl/ragent/framework/retrieval/RetrievalService.java) 和[请求及结果模型](../../framework/src/main/java/org/puregxl/ragent/framework/retrieval/model)位于 `framework`，由 `rag` 的 [DefaultRetrievalService](../../rag/src/main/java/org/puregxl/ragent/rag/rag/core/retrieval/DefaultRetrievalService.java) 实现。服务接收 `RetrievalRequest`，返回 `RetrievalResult`。只需调用一次，无需创建会话。

```java
RetrievalRequest request = RetrievalRequest.builder()
        .userId(UserContext.getUserId())
        .knowledgeBaseIds(List.of(knowledgeBaseId))
        .query("四个人能用讨论室吗？")
        .topK(5)
        .build();
RetrievalResult result = retrievalService.retrieve(request);
```

1. 校验登录身份、检索参数和库状态。已删除或停用的库不可检索。新库尚未确定模型或维度时直接返回空列表。
2. 读取库中记录的模型 ID，调用 `EmbeddingService.embed(query, modelId)`。[发布流程](../../rag/src/main/java/org/puregxl/ragent/rag/knowledge/service/impl/ChunkEmbeddingWorker.java)使用 `qwen3-vl-embedding-8b` 和 4096 维向量。检索不会切换到其他模型，拒绝错误维度、非有限数值和零向量。
3. [KnowledgeChunkMapper.xml](../../rag/src/main/resources/org/puregxl/ragent/rag/knowledge/mapper/KnowledgeChunkMapper.xml) 使用 pgvector 的 `<=>` 计算余弦距离，校验模型、库范围和库、文档、切片三层的启用与逻辑删除标记。只读取 `knowledge_chunk` 中向量非空且 `vector_status = READY` 的记录。
4. 按距离升序、切片 ID 升序取前 K 条，用 `1 - 距离` 计算得分并应用阈值。返回结果不包含原始向量。模型和查询前后检查线程中断，取消后停止后续步骤。

文档重新发布时，旧版 A 已生效，新版 B 正在入库或发布失败，文档的处理状态可能是 `PROCESSING` 或 `FAILED`。只要文档仍启用，A 的正式切片就应继续可查。B 成功提交后，旧切片逻辑删除，下一次查询切换到 B。预览表不参与检索。

## 测试

`DefaultRetrievalServiceTest` 覆盖访问控制、参数、向量校验和取消。以下命令使用已执行知识库脚本 `001`、`004`、`005` 的独立测试库，真实 pgvector 计算距离，测试替身提供确定的查询向量。测试数据由事务回滚。

```bash
mvn -pl bootstrap -am test -Dtest=DefaultRetrievalServiceTest,RetrievalPgsqlIntegrationTest \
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

后续可增加关键词召回和 RRF 融合。使用现有 [RerankService](../../infra/src/main/java/org/puregxl/ragent/infra/rerank/RerankService.java) 时，通过切片 ID 将排序结果映射回 `KnowledgeHit`，保留原始来源和向量得分。当前 [模型配置](../../bootstrap/src/main/resources/application.yml) 的 `passthrough` 只按原顺序截取，评估重排前需要接入真实模型。
