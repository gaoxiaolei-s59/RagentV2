package org.puregxl.ragent.rag.knowledge.dto.request;

import jakarta.validation.constraints.*;
import lombok.Data;

/**
 * 预览与正式切片统一按文档内序号分页。
 */
@Data
public class ChunkPageRequest {
    @NotNull
    @Min(1)
    private Integer pageNum = 1;
    @NotNull
    @Min(1)
    @Max(100)
    private Integer pageSize = 10;
}
