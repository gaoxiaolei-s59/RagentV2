package org.puregxl.ragent.rag.knowledge.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;

/**
 * 试切时可覆盖文档实际参数。参数只在确认且发布成功时更新到文档。
 */
@Data
public class ChunkPreviewRequest {
    /** 省略或传 AUTO 时按文件类型切块，也可指定 FIXED_SIZE、RECURSIVE 或 TABLE。 */
    private SplitStrategy strategy;
    @Min(1)
    @Max(100000)
    private Integer chunkSize;
    @Min(0)
    private Integer chunkOverlap;
    private boolean cleanText = true;
}
