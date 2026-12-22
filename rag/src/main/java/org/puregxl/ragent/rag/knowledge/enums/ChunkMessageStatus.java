package org.puregxl.ragent.rag.knowledge.enums;

/** 当前阶段的 RocketMQ 投递状态。切分、入库进度单独使用 ChunkTaskStatus。 */
public enum ChunkMessageStatus {
    /** 事务已记录投递意图，等待首次发送或失败重试。 */
    PENDING,
    /** 一个发送线程已领取本次发送资格。 */
    SENDING,
    /** Broker 已确认，或消费端已经领取任务。 */
    SENT,
    /** 连续发送失败达到上限，需要手动重试。 */
    FAILED
}
