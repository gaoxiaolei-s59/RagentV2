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
    /** 当前阶段完成度。确认入库后单独计算向量化和发布进度。 */
    private int progress;
    private int embedded;
    private int published;
    private int attempt;
    private String errorMessage;
}
