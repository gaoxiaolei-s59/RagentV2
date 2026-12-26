package org.puregxl.ragent.rag.knowledge.dto.request;

import lombok.Data;
import org.puregxl.ragent.framework.retrieval.model.RetrievalMode;
import org.puregxl.ragent.framework.validation.ChatQuestion;

/**
 * 管理员试检索。用户身份取自登录上下文，知识库取自路径。
 */
@Data
public class KnowledgeRetrievalRequest {
    @ChatQuestion
    private String query;

    /** 省略时使用 VECTOR。 */
    private RetrievalMode mode;

    /** 最终返回的切片数量上限。 */
    private Integer topK;

    /** 只过滤向量候选，纯关键词模式不接受此参数。 */
    private Double scoreThreshold;
}
