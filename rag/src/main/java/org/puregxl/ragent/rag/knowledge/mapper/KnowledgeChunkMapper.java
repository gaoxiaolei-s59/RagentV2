package org.puregxl.ragent.rag.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeChunk;

import java.util.List;

/** 正式切片的持久化与检索。 */
public interface KnowledgeChunkMapper extends BaseMapper<KnowledgeChunk> {

    /** 按余弦距离取指定知识库的前 K 条切片，查询时重新核对模型和可见状态。 */
    List<KnowledgeHit> searchByVector(@Param("knowledgeBaseId") Long knowledgeBaseId,
                                      @Param("modelId") String modelId,
                                      @Param("queryVector") float[] queryVector,
                                      @Param("topK") int topK,
                                      @Param("scoreThreshold") double scoreThreshold);

    /** 标题和正文使用同一套分词规则，返回全文匹配分数最高的候选。 */
    List<KnowledgeHit> searchByKeyword(@Param("knowledgeBaseId") Long knowledgeBaseId,
                                       @Param("modelId") String modelId,
                                       @Param("query") String query,
                                       @Param("topK") int topK);

    /** 引用只能通过当前用户拥有的问答轮次回查，不接收客户端传入的切片 ID。 */
    KnowledgeHit findCitation(@Param("ownerId") String ownerId, @Param("conversationId") String conversationId,
                              @Param("taskId") String taskId, @Param("ref") int ref);

    /** 远程精排完成后复查候选的当前发布状态。 */
    List<Long> selectPublishedIds(@Param("knowledgeBaseId") Long knowledgeBaseId, @Param("ids") List<Long> ids);

    /** 两路查询可能跨越一次重新发布，融合后核对候选是否仍然可见。 */
    List<Long> selectVisibleIds(@Param("knowledgeBaseId") Long knowledgeBaseId,
                                @Param("modelId") String modelId,
                                @Param("ids") List<Long> ids);
}
