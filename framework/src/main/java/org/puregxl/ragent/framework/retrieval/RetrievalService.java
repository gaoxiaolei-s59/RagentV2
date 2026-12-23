package org.puregxl.ragent.framework.retrieval;

import org.puregxl.ragent.framework.retrieval.model.RetrievalRequest;
import org.puregxl.ragent.framework.retrieval.model.RetrievalResult;

/** RAG 和 Agent 共用的知识检索入口，只返回证据，不生成答案。 */
public interface RetrievalService {

    /**
     * 检索已发布的切片。无相关资料时返回空命中列表，权限、模型和存储异常向调用方传递。
     *
     * @param request 服务端绑定用户和知识库范围后的查询
     * @return 按相关性降序排列的来源和正文
     */
    RetrievalResult retrieve(RetrievalRequest request);
}
