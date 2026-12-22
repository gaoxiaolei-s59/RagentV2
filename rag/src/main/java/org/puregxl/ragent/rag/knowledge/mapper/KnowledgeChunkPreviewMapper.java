package org.puregxl.ragent.rag.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeChunkPreview;

import java.util.List;

public interface KnowledgeChunkPreviewMapper extends BaseMapper<KnowledgeChunkPreview> {

    /** 从已向量化的最后一个切片之后取下一批，只读取模型输入和回写向量所需的字段。 */
    List<KnowledgeChunkPreview> selectEmbeddingBatch(@Param("taskId") Long taskId,
                                                     @Param("afterChunkNo") int afterChunkNo,
                                                     @Param("batchSize") int batchSize);

    /** 按切片序号读取待发布的正文、来源和向量。正式切片使用新主键，不复制预览 ID。 */
    List<KnowledgeChunkPreview> selectPublishBatch(@Param("taskId") Long taskId,
                                                   @Param("afterChunkNo") int afterChunkNo,
                                                   @Param("batchSize") int batchSize);
}
