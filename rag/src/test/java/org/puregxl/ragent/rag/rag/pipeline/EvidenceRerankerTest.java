package org.puregxl.ragent.rag.rag.pipeline;

import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.convention.RetrievedChunk;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.infra.rerank.RerankService;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class EvidenceRerankerTest {
    private final RerankService client = mock(RerankService.class);
    private final KnowledgeChunkMapper chunks = mock(KnowledgeChunkMapper.class);
    private final EvidenceReranker ranker = new EvidenceReranker(client, chunks, 15, 5, 0.5f);

    @Test
    void usesModelOrderAndOriginalSourcesAfterCutoffAndVisibilityChecks() {
        KnowledgeHit first = hit("1");
        KnowledgeHit last = hit("4");
        when(client.rerank(eq("问题"), anyList(), eq(4))).thenAnswer(call -> {
            List<RetrievedChunk> candidates = call.getArgument(1);
            assertEquals("位置\n原文1", candidates.get(0).getText());
            assertNull(candidates.get(0).getScore());
            return List.of(score("4", 0.99f), score("3", 0.89f), score("1", 0.5f), score("2", 0.49f));
        });
        when(chunks.selectPublishedIds(10L, List.of(4L, 3L, 1L))).thenReturn(List.of(1L, 4L));
        assertEquals(List.of(last, first), ranker.rank(10L, "问题", List.of(first, hit("2"), hit("3"), last, last)));
    }

    @Test
    void skipsEmptyRecallAndBlocksUnscoredResults() {
        assertEquals(List.of(), ranker.rank(10L, "问题", List.of()));
        verifyNoInteractions(client);
        when(client.rerank(anyString(), anyList(), anyInt())).thenAnswer(call -> call.getArgument(1));
        assertThrows(IllegalStateException.class, () -> ranker.rank(10L, "问题", List.of(hit("1"))));
        verifyNoInteractions(chunks);
    }

    private KnowledgeHit hit(String id) {
        KnowledgeHit hit = new KnowledgeHit();
        hit.setChunkId(id);
        hit.setHeading("位置");
        hit.setContent("原文" + id);
        hit.setScore(0.02);
        return hit;
    }

    private RetrievedChunk score(String id, float score) {
        return new RetrievedChunk(id, "外部文档", "外部文本", score);
    }
}
