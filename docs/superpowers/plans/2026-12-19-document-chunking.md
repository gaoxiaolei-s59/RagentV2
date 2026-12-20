# 文档切块后端实施清单

目标是复用 RustFS 文件和 MyBatis-Plus 知识库模块，提供一次解析、多次预览、确认后异步发布的流程。下列相对 Java 路径位于 `rag/src/main/java/org/puregxl/ragent/rag/knowledge`。

- [x] 在 `ingestion/parser` 中按扩展名选择 PDFBox、POI、CommonMark、Commons CSV 和文本解析器。用真实格式样本验证页码、标题、表头和空文档。
- [x] 在 `ingestion/splitter` 及 `ingestion/pipeline` 中按字符、语义边界或表格行切片。验证重叠不死循环、超长文本、Unicode、来源位置和清洗开关。运行 `mvn -pl rag -am -Dtest=DocumentIngestionTest -Dsurefire.failIfNoSpecifiedTests=false test`。
- [x] 在 `rag/src/main/resources/db/pgsql/004_create_chunking.sql` 扩展正式切片，增加任务表和预览表。以预览 ID 关联任务，保存源文件摘要、当前正式批次与账号，确认不重新解析。提供校验及回滚脚本。
- [x] 通过 `controller/KnowledgeChunkController.java` 和 `service/impl/KnowledgeChunkServiceImpl.java` 提供试切、分页、确认、查询和重试。用条件更新领取任务，在事务中校验版本后替换旧切片，定期重扫待处理和超时任务，清理过期预览。
- [x] 在独立 PostgreSQL 环境验证重复确认、失败回滚、恢复及过期清理。运行 `mvn -pl bootstrap -am -Dtest='DocumentIngestionTest,KnowledgeChunk*Test,KnowledgeDocument*Test' -Dsurefire.failIfNoSpecifiedTests=false package`，核对接口文档与迁移步骤。
