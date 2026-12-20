package org.puregxl.ragent.rag.knowledge.enums;

/**
 * PREVIEW 表示快照已就绪但尚未确认，只有 PENDING 和过期的 PROCESSING 可领取。
 */
public enum ChunkTaskStatus {
    PREVIEW, PENDING, PROCESSING, READY, FAILED
}
