package org.puregxl.ragent.rag.knowledge.dto.response;

import lombok.*;
import org.puregxl.ragent.rag.knowledge.enums.ChunkVectorStatus;

import java.util.Map;

/**
 * 预览和正式切片共用的位置与内容。正式切片才有批次、启用及向量状态。
 */
@Data
public class ChunkResponse {
    private String id;
    private String batchId;
    private Integer chunkNo;
    private String content;
    private Integer tokenCount;
    private String contentHash;
    private Integer startPage;
    private Integer endPage;
    private String heading;
    private Map<String, Object> metadata;
    private Boolean enabled;
    private ChunkVectorStatus vectorStatus;
}
