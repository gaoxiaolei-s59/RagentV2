package org.puregxl.ragent.rag.rag.core.retrieval.retriever;

import lombok.Value;

import java.util.concurrent.CancellationException;

/** 授权和校验完成后传给各路召回的只读参数，不依赖工作线程的登录上下文。 */
@Value
public class RetrievalContext {
    /** 正式切片的 pgvector 存储维度。 */
    public static final int DIMENSION = 4096;

    Long knowledgeBaseId;
    String modelId;
    String query;

    /** 单路候选数量，混合检索时可以大于最终返回数量。 */
    int limit;

    /** 仅向量召回使用的最低余弦相似度。 */
    double scoreThreshold;

    public static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("知识库检索已取消");
        }
    }
}
