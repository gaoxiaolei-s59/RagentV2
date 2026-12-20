package org.puregxl.ragent.rag.knowledge.dto.response;

import lombok.*;
import org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus;

/**
 * 发布按整批提交，完成前不对外暴露部分写入的数据。
 */
@Getter
@Builder
public class ChunkTaskResponse {
    private String taskId;
    private ChunkTaskStatus status;
    private int total;
    private int published;
    private int attempt;
    private String errorMessage;
}
