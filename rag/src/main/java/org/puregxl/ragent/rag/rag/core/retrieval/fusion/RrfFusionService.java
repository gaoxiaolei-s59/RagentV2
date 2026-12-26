package org.puregxl.ragent.rag.rag.core.retrieval.fusion;

import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reciprocal Rank Fusion。只用名次计算贡献，各路原始分数保留用于解释命中。 */
@Service
@Profile("pgsql")
public class RrfFusionService {
    private final int k;

    public RrfFusionService(@Value("${rag.retrieval.rrf-k:60}") int k) {
        Assert.isTrue(k > 0, "RRF 平滑常数必须为正数");
        this.k = k;
    }

    /** 切片按 ID 去重。同一路重复出现时，仅采用首次命中的名次和分数。 */
    public List<KnowledgeHit> fuse(List<KnowledgeHit> vector, List<KnowledgeHit> keyword) {
        Map<String, KnowledgeHit> merged = new HashMap<>();
        for (int i = 0; i < vector.size(); i++) {
            KnowledgeHit source = vector.get(i);
            KnowledgeHit hit = merged.computeIfAbsent(source.getChunkId(), id -> copy(source));
            if (hit.getVectorRank() == null) {
                hit.setVectorRank(i + 1);
                hit.setVectorScore(source.getScore());
            }
        }
        for (int i = 0; i < keyword.size(); i++) {
            KnowledgeHit source = keyword.get(i);
            KnowledgeHit hit = merged.computeIfAbsent(source.getChunkId(), id -> copy(source));
            if (hit.getKeywordRank() == null) {
                hit.setKeywordRank(i + 1);
                hit.setKeywordScore(source.getScore());
            }
        }
        for (KnowledgeHit hit : merged.values()) {
            hit.setScore(contribution(hit.getVectorRank()) + contribution(hit.getKeywordRank()));
        }
        return merged.values().stream()
                .sorted(Comparator.comparing(KnowledgeHit::getScore).reversed()
                        .thenComparingLong(hit -> Long.parseLong(hit.getChunkId())))
                .toList();
    }

    private double contribution(Integer rank) {
        return rank == null ? 0.0 : 1.0 / ((long) k + rank);
    }

    private KnowledgeHit copy(KnowledgeHit source) {
        KnowledgeHit hit = new KnowledgeHit();
        BeanUtils.copyProperties(source, hit);
        return hit;
    }
}
