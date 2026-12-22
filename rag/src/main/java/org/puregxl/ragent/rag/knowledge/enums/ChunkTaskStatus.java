package org.puregxl.ragent.rag.knowledge.enums;

/** 试切与正式发布分别排队。试切失败没有可供发布的快照。 */
public enum ChunkTaskStatus {
    QUEUED, SPLITTING, SPLIT_FAILED, PREVIEW,
    PENDING, PROCESSING, READY, FAILED
}
