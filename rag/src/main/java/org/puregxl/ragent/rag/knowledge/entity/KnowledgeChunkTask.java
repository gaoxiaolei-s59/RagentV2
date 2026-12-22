package org.puregxl.ragent.rag.knowledge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import org.puregxl.ragent.rag.knowledge.enums.ChunkMessageStatus;
import org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;

import java.time.Instant;

/**
 * 一次试切对应一个发布任务。即使预览内容已清理，也可查询发布结果。
 */
@Data
@TableName("knowledge_chunk_task")
public class KnowledgeChunkTask {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long knowledgeBaseId;
    private Long documentId;
    private String ownerId;

    /**
     * 原文件或正式批次改变时，旧快照不可再次覆盖新结果。
     */
    private String sourceHash;
    private Long previousBatchId;
    private SplitStrategy strategy;
    private Integer chunkSize;
    private Integer chunkOverlap;
    private Boolean cleanText;
    private Integer total;

    private ChunkTaskStatus status;
    private String errorMessage;
    /**
     * 每次领取都递增，超时线程不可写入其他工作线程的结果。
     */
    private Integer attempt = 0;
    /**
     * 切分与发布各自的阶段进度，已向量化数量只在批次落盘后递增。
     */
    private Integer progress = 0;
    private Integer embedded = 0;
    /** 当前阶段的投递状态、连续失败次数和下一次允许发送的时间。 */
    private ChunkMessageStatus messageStatus;
    private Integer sendFailures = 0;
    private Instant nextRetryTime;
    /** 每次抢占发送资格时更新，只有持有当前令牌的发送线程才能回写。 */
    private String sendToken;
    /**
     * 消费者领取任务后的执行租约。排队时为空。
     */
    private Instant leaseUntil;
    private Instant expiresAt;
    private Instant createTime;
}
