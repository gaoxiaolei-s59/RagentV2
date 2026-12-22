package org.puregxl.ragent.rag.knowledge.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.puregxl.ragent.rag.knowledge.config.ChunkMetadataHandler;
import org.puregxl.ragent.rag.knowledge.config.ChunkVectorHandler;
import org.puregxl.ragent.rag.knowledge.enums.ChunkVectorStatus;

import java.util.Map;

/**
 * 文档切片；正文和 pgvector 向量在同一事务中发布。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "knowledge_chunk", autoResultMap = true)
public class KnowledgeChunk extends BaseKnowledgeEntity {

    /**
     * 所属知识库 ID，必须与关联文档的知识库一致。
     */
    private Long knowledgeBaseId;

    /**
     * 所属文档 ID，对应 knowledge_document.id。
     */
    private Long documentId;

    /**
     * 切片所属的正式发布批次。旧版切片可为空。
     */
    private Long batchId;

    /**
     * 文档中的来源位置，表格等非分页文档使用 metadata 保存工作表和行号。
     */
    private Integer startPage;
    private Integer endPage;
    private String heading;
    @TableField(typeHandler = ChunkMetadataHandler.class)
    private Map<String, Object> metadata;

    /**
     * 文档内从 1 开始的片段序号。
     */
    private Integer chunkNo;

    /**
     * 切片正文，使用 PostgreSQL TEXT 保存。
     */
    private String content;

    /**
     * 正文的估算 Token 数，尚未计算时为 0。
     */
    private Integer tokenCount = 0;

    /**
     * 当前正文 SHA-256 的 64 位十六进制字符串。
     */
    private String contentHash;

    /**
     * 分页和详情不加载向量，只有发布快照时显式查询。
     */
    @TableField(select = false, typeHandler = ChunkVectorHandler.class)
    private float[] embedding;

    /**
     * 当前正文的向量索引状态，新增或正文变更后应为 PENDING。
     */
    private ChunkVectorStatus vectorStatus = ChunkVectorStatus.PENDING;

    /**
     * 向量化或索引失败原因，成功处理后由业务清空。
     */
    private String errorMessage;
}
