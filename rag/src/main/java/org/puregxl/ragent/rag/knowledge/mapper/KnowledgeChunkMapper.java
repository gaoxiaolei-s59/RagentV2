package org.puregxl.ragent.rag.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeChunk;

import java.util.List;

/** 正式切片的持久化与向量检索。 */
public interface KnowledgeChunkMapper extends BaseMapper<KnowledgeChunk> {

    /** 按余弦距离取指定知识库的前 K 条切片，查询时重新核对模型和可见状态。 */
    List<KnowledgeHit> searchByVector(@Param("knowledgeBaseId") Long knowledgeBaseId,
                                      @Param("modelId") String modelId,
                                      @Param("queryVector") float[] queryVector,
                                      @Param("topK") int topK,
                                      @Param("scoreThreshold") double scoreThreshold);
}
