package org.puregxl.ragent.rag.knowledge.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 阶段由生产者指定，消费端必须同时匹配 Topic、事件阶段和任务等待状态。 */
@Getter
@RequiredArgsConstructor
public enum ChunkStage {
    /** 解析原文件，生成临时切片。 */
    PREVIEW(ChunkTaskStatus.QUEUED, ChunkTaskStatus.SPLITTING),
    /** 生成切片向量，发布正式批次。 */
    EMBEDDING(ChunkTaskStatus.PENDING, ChunkTaskStatus.PROCESSING);

    private final ChunkTaskStatus queued;
    private final ChunkTaskStatus running;
}
