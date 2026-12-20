package org.puregxl.ragent.rag.knowledge.ingestion.model;

import lombok.Builder;
import lombok.Getter;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;

/**
 * 文档上传时确定的实际切片参数。调用方从 KnowledgeDocument 传入，
 * 切片器无需再次读取知识库默认配置。
 */
@Getter
@Builder(toBuilder = true)
public class SplitOptions {

    /** 单个切片的目标字符数，对应文档的 chunkSize。 */
    private final int chunkSize;

    /** 相邻切片的重叠字符数，取值范围为 0 到 chunkSize - 1。 */
    private final int chunkOverlap;

    /** 未指定时使用 AUTO，按原始文件类型选择结构切块器。 */
    @Builder.Default
    private final SplitStrategy strategy = SplitStrategy.AUTO;

    @Builder.Default
    private final boolean cleanText = true;
}
