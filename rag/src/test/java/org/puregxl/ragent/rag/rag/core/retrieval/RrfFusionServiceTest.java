package org.puregxl.ragent.rag.rag.core.retrieval;

import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.rag.rag.core.retrieval.fusion.RrfFusionService;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

class RrfFusionServiceTest {
    private final RrfFusionService fusion = new RrfFusionService(60);

    @Test
    void usesOneBasedRanksAndCountsEachChunkOncePerChannel() {
        List<KnowledgeHit> vector = List.of(hit("1", 0.98), hit("2", 0.7), hit("3", 0.6));
        List<KnowledgeHit> keyword = List.of(hit("3", 100), hit("2", 55), hit("5", 1), hit("1", 0.1));
        List<KnowledgeHit> result = fusion.fuse(vector, keyword);
        assertThat(result).extracting(KnowledgeHit::getChunkId).containsExactly("3", "2", "1", "5");
        KnowledgeHit best = result.get(0);
        assertThat(best.getScore()).isCloseTo(1.0 / 63 + 1.0 / 61, within(1e-12));
        assertThat(best.getKeywordRank()).isEqualTo(1);
        assertThat(best.getVectorRank()).isEqualTo(3);
        assertThat(best.getVectorScore()).isEqualTo(0.6);
        assertThat(best.getKeywordScore()).isEqualTo(100);
        assertThat(result.get(3).getVectorRank()).isNull();
        assertThat(vector.get(2).getScore()).isEqualTo(0.6);
    }

    @Test
    void handlesDuplicateRowsTiesAndEmptyLists() {
        List<KnowledgeHit> vector = List.of(hit("10", 1), hit("10", 0.9));
        List<KnowledgeHit> result = fusion.fuse(vector, List.of(hit("2", 0.1)));
        assertThat(result).extracting(KnowledgeHit::getChunkId).containsExactly("2", "10");
        assertThat(result.get(1).getScore()).isEqualTo(1.0 / 61);
        assertThat(fusion.fuse(List.of(), List.of())).isEmpty();
        assertThat(fusion.fuse(vector, List.of())).hasSize(1);
    }

    private KnowledgeHit hit(String id, double score) {
        KnowledgeHit hit = new KnowledgeHit();
        hit.setChunkId(id);
        hit.setScore(score);
        return hit;
    }
}
