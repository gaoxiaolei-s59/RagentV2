package org.puregxl.ragent.rag.knowledge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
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
    private Instant leaseUntil;
    private Instant expiresAt;
    private Instant createTime;
}
