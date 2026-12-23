package org.puregxl.ragent.rag.knowledge.dto.request;

import lombok.Data;
import org.puregxl.ragent.framework.validation.ChatQuestion;

/**
 * 管理员试检索。用户身份取自登录上下文，知识库取自路径。
 */
@Data
public class KnowledgeRetrievalRequest {
    @ChatQuestion
    private String query;

    /**
     * 最大返回数量和最低相似度由检索服务统一校验。
     */
    private Integer topK;
    private Double scoreThreshold;
}
