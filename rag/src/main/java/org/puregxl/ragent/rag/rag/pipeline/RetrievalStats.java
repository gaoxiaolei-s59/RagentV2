package org.puregxl.ragent.rag.rag.pipeline;

import lombok.Value;

/** 本轮各检索阶段的观测数据，不记录问题、历史或候选正文。 */
@Value
public class RetrievalStats {
    boolean rewritten;
    long rewriteMs;
    long recallMs;
    long rerankMs;
    int hitCount;
    int relevantCount;

    public long elapsedMs() {
        return rewriteMs + recallMs + rerankMs;
    }
}
