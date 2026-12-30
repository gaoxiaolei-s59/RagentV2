package org.puregxl.ragent.rag.rag.pipeline;

import org.puregxl.ragent.framework.convention.RetrievedChunk;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.infra.rerank.RerankService;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.puregxl.ragent.rag.rag.core.retrieval.retriever.RetrievalContext.checkCancelled;

/** 用精排分数筛选证据。保留原切片对象及其排名、版本和原文位置，供后续引用。 */
@Service
public class EvidenceReranker {
    private final RerankService rerank;
    private final KnowledgeChunkMapper chunks;
    private final int candidateLimit;
    private final int topN;
    private final float minRelevance;

    public EvidenceReranker(RerankService rerank, KnowledgeChunkMapper chunks,
                            @Value("${rag.retrieval.rerank-candidates:15}") int candidateLimit,
                            @Value("${rag.retrieval.rerank-top-n:5}") int topN,
                            @Value("${rag.retrieval.min-relevance:0.5}") float minRelevance) {
        Assert.isTrue(topN > 0 && topN <= candidateLimit && candidateLimit <= 50,
                "精排数量必须满足 1 ≤ topN ≤ 候选数 ≤ 50");
        Assert.isTrue(minRelevance >= 0 && minRelevance <= 1, "精排阈值必须在 0 到 1 之间");
        this.rerank = rerank;
        this.chunks = chunks;
        this.candidateLimit = candidateLimit;
        this.topN = topN;
        this.minRelevance = minRelevance;
    }

    public int candidateLimit() {
        return candidateLimit;
    }

    public List<KnowledgeHit> rank(Long baseId, String query, List<KnowledgeHit> hits) {
        checkCancelled();
        Map<String, KnowledgeHit> byId = new LinkedHashMap<>();
        for (KnowledgeHit hit : hits) {
            if (StringUtils.hasText(hit.getContent())) {
                byId.putIfAbsent(hit.getChunkId(), hit);
            }
        }
        if (byId.isEmpty()) {
            return List.of();
        }
        List<RetrievedChunk> candidates = byId.values().stream().map(this::candidate).toList();
        int limit = Math.min(topN, candidates.size());
        List<RetrievedChunk> ranked = rerank.rerank(query, candidates, limit);
        checkCancelled();
        if (ranked == null || ranked.isEmpty() || ranked.size() > limit) {
            throw new IllegalStateException("精排返回的候选数量无效");
        }
        List<KnowledgeHit> relevant = new ArrayList<>();
        for (RetrievedChunk item : ranked) {
            KnowledgeHit hit = byId.remove(item.getId());
            Float score = item.getScore();
            if (hit == null || score == null || !Float.isFinite(score) || score < 0 || score > 1) {
                throw new IllegalStateException("精排返回未知或重复的切片，或缺少有效分数");
            }
            if (score >= minRelevance) {
                relevant.add(hit);
            }
        }
        if (relevant.isEmpty()) {
            return List.of();
        }
        // 远程精排期间可能发生停用、删除或重新发布。按精排顺序保留仍可见的原切片。
        List<Long> ids = relevant.stream().map(hit -> Long.valueOf(hit.getChunkId())).toList();
        Set<Long> visible = new HashSet<>(chunks.selectPublishedIds(baseId, ids));
        return relevant.stream().filter(hit -> visible.contains(Long.valueOf(hit.getChunkId()))).toList();
    }

    private RetrievedChunk candidate(KnowledgeHit hit) {
        String text = StringUtils.hasText(hit.getHeading())
                ? hit.getHeading() + "\n" + hit.getContent() : hit.getContent();
        // 输入分数留空，防止将 RRF 分数或透传客户端的原值误用为精排分数。
        return new RetrievedChunk(hit.getChunkId(), hit.getDocumentId(), text, null);
    }
}
