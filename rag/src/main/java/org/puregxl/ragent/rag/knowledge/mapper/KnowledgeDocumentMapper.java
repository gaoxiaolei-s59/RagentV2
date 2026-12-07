package org.puregxl.ragent.rag.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeDocument;

/** 文档持久化接口，供上传、分页、详情及文档与知识库级联逻辑删除使用。 */
public interface KnowledgeDocumentMapper extends BaseMapper<KnowledgeDocument> {
}
