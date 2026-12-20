package org.puregxl.ragent.rag.knowledge.dto.request;

import jakarta.validation.constraints.*;
import lombok.Data;

/**
 * 确认只提交快照 ID，不能在请求中替换正文。
 */
@Data
public class ChunkConfirmRequest {
    @NotNull
    @Positive
    private Long previewId;
}
