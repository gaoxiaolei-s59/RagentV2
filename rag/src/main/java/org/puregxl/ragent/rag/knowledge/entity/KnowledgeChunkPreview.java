package org.puregxl.ragent.rag.knowledge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import org.puregxl.ragent.rag.knowledge.config.ChunkMetadataHandler;
import org.puregxl.ragent.rag.knowledge.config.ChunkVectorHandler;

import java.util.Map;

/**
 * 预览快照。只允许整批生成和清理，确认后按原顺序复制到正式表。
 */
@Data
@TableName(value = "knowledge_chunk_preview", autoResultMap = true)
public class KnowledgeChunkPreview {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long taskId;
    private Integer chunkNo;
    private String content;
    private Integer tokenCount;
    private String contentHash;

    /** 分页和详情不加载向量，只有发布快照时显式查询。 */
    @TableField(select = false, typeHandler = ChunkVectorHandler.class)
    private float[] embedding;

    /**
     * 文档中的来源位置，表格等非分页文档使用 metadata 保存工作表和行号。
     */
    private Integer startPage;
    private Integer endPage;
    private String heading;
    @TableField(typeHandler = ChunkMetadataHandler.class)
    private Map<String, Object> metadata;
}
