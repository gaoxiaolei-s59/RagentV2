package org.puregxl.ragent.rag.knowledge.dto.response;

import lombok.*;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;

import java.time.Instant;
import java.util.List;

/**
 * 返回当前页和本次预览实际使用的参数，正式列表不携带预览信息。
 */
@Getter
@Builder
public class ChunkPageResponse {
    private String previewId;
    private Instant expiresAt;
    private SplitStrategy strategy;
    private Integer chunkSize;
    private Integer chunkOverlap;
    private Boolean cleanText;
    private long pageNum;
    private long pageSize;
    private long total;
    private List<ChunkResponse> records;
}
