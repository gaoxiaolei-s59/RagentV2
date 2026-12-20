package org.puregxl.ragent.rag.knowledge.ingestion.model;

import lombok.Builder;
import lombok.Getter;

import java.util.Map;

/**
 * 切片器输出的正文及来源位置。调用方持有知识库和文档标识，
 * 后续可将结果转换为 KnowledgeChunk，切片器无需生成数据库主键或向量状态。
 */
@Getter
@Builder
public class DocumentChunk {

    /** 文档内按阅读顺序连续编号，从 1 开始，对应 KnowledgeChunk.chunkNo。 */
    private final int chunkNo;

    /** 切片正文，包含切片策略保留的重叠文本。 */
    private final String content;

    /** 切片起始页码，从 1 开始，来源无页码时为空。 */
    private final Integer startPage;

    /** 切片结束页码，包含该页。单页切片与起始页相同，来源无页码时为空。 */
    private final Integer endPage;

    /** AUTO 模式下为完整章节路径或幻灯片标题，无法提取时为空。 */
    private final String heading;

    /** 表格工作表和起止记录号等格式相关信息。 */
    @Builder.Default
    private final Map<String, Object> metadata = Map.of();
}
