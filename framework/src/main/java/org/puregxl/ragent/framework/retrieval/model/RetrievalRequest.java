package org.puregxl.ragent.framework.retrieval.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 由服务端构造的检索请求，用户身份必须与当前登录上下文一致。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievalRequest {
    /** 本轮对话或工具调用的所属用户，不接受模型或客户端指定身份。 */
    private String userId;

    /** 本轮允许检索的范围。首版要求明确指定一个库，空集合不表示全部。 */
    private List<Long> knowledgeBaseIds;

    /** 实际用于检索的问题，可以是调用方改写后的查询。 */
    private String query;

    /** 省略时沿用向量检索。 */
    private RetrievalMode mode;

    /** 返回数量上限，省略时取 5，最大 50。 */
    private Integer topK;

    /** 向量通道的余弦相似度下限，包含边界。省略时保留全部有效分数。 */
    private Double scoreThreshold;
}
