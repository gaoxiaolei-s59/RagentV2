package org.puregxl.ragent.rag.rag.core.retrieval;

import cn.dev33.satoken.exception.NotRoleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.context.UserInfoDTO;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.exception.ServiceException;
import org.puregxl.ragent.framework.retrieval.RetrievalService;
import org.puregxl.ragent.framework.retrieval.model.RetrievalMode;
import org.puregxl.ragent.framework.retrieval.model.RetrievalRequest;
import org.puregxl.ragent.framework.retrieval.model.RetrievalResult;
import org.puregxl.ragent.infra.embedding.EmbeddingService;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeBase;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeBaseMapper;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;
import org.puregxl.ragent.rag.rag.core.retrieval.fusion.RrfFusionService;
import org.puregxl.ragent.rag.rag.core.retrieval.retriever.KeywordRetriever;
import org.puregxl.ragent.rag.rag.core.retrieval.retriever.VectorRetriever;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DefaultRetrievalServiceTest {
    private final EmbeddingService embeddings = mock(EmbeddingService.class);
    private final KnowledgeBaseMapper bases = mock(KnowledgeBaseMapper.class);
    private final KnowledgeChunkMapper chunks = mock(KnowledgeChunkMapper.class);
    private final RetrievalService service = new DefaultRetrievalService(bases, chunks,
            new VectorRetriever(embeddings, chunks), new KeywordRetriever(chunks),
            new RrfFusionService(60), Runnable::run, 20);
    private final RetrievalRequest request = RetrievalRequest.builder()
            .userId("alice").knowledgeBaseIds(List.of(7L)).query("  讨论室  ").build();
    private final KnowledgeBase base = new KnowledgeBase();

    @BeforeEach
    void setup() {
        UserContext.setUserContext(UserInfoDTO.builder().userId("alice").role("admin").build());
        base.setId(7L);
        base.setEmbeddingModelId("qwen3-vl-embedding-8b");
        base.setEmbeddingDimension(4096);
        when(bases.selectById(7L)).thenReturn(base);
    }

    @AfterEach
    void clear() {
        UserContext.removeUserContext();
        Thread.interrupted();
    }

    @Test
    void requiresAuthenticatedAdminEvenForDirectServiceCalls() {
        UserContext.removeUserContext();
        assertThatThrownBy(() -> service.retrieve(request)).isInstanceOf(ClientException.class);
        UserContext.setUserContext(UserInfoDTO.builder().userId("alice").role("user").build());
        assertThatThrownBy(() -> service.retrieve(request)).isInstanceOf(NotRoleException.class);
        UserContext.setUserContext(UserInfoDTO.builder().userId("bob").role("admin").build());
        assertThatThrownBy(() -> service.retrieve(request)).isInstanceOf(NotRoleException.class);
        verifyNoInteractions(bases, embeddings, chunks);
    }

    @Test
    void rejectsInvalidScopeAndLimitsBeforeDatabaseOrModelAccess() {
        request.setKnowledgeBaseIds(List.of());
        assertInvalid();
        request.setKnowledgeBaseIds(List.of(7L, 9L));
        assertInvalid();
        request.setKnowledgeBaseIds(List.of(7L));
        request.setTopK(0);
        assertInvalid();
        request.setTopK(51);
        assertInvalid();
        request.setTopK(5);
        request.setScoreThreshold(Double.NaN);
        assertInvalid();
        request.setScoreThreshold(-1.1);
        assertInvalid();
        request.setScoreThreshold(1.1);
        assertInvalid();
        request.setMode(RetrievalMode.KEYWORD);
        request.setScoreThreshold(0.1);
        assertInvalid();
        request.setScoreThreshold(null);
        request.setQuery("  ");
        assertInvalid();
        verifyNoInteractions(bases, embeddings, chunks);
    }

    private void assertInvalid() {
        assertThatThrownBy(() -> service.retrieve(request)).isInstanceOf(ClientException.class);
    }

    @Test
    void refusesUnavailableBaseAndSkipsModelForUnpublishedBase() {
        base.setEnabled(false);
        assertInvalid();
        base.setEnabled(true);
        base.setEmbeddingDimension(768);
        assertInvalid();
        base.setEmbeddingDimension(null);
        base.setEmbeddingModelId(null);
        assertThat(service.retrieve(request).getHits()).isEmpty();
        when(bases.selectById(7L)).thenReturn(null);
        assertInvalid();
        verifyNoInteractions(embeddings, chunks);
    }

    @Test
    void pinsModelPreservesQueryAndUsesDefaultTopK() {
        when(embeddings.embed("讨论室", "qwen3-vl-embedding-8b")).thenReturn(Collections.nCopies(4096, 1f));
        RetrievalResult result = service.retrieve(request);
        assertThat(result.getQuery()).isEqualTo("讨论室");
        assertThat(result.getHits()).isEmpty();
        assertThat(result.getElapsedMs()).isNotNegative();
        verify(chunks).searchByVector(eq(7L), eq("qwen3-vl-embedding-8b"), any(float[].class), eq(5), eq(-1.0));
    }

    @Test
    void invalidOrMissingVectorAndRemoteErrorsAreNotReportedAsNoHits() {
        List<Float> bad = new ArrayList<>(Collections.nCopies(4096, 1f));
        bad.set(17, Float.NaN);
        when(embeddings.embed(anyString(), anyString()))
                .thenReturn(null).thenReturn(List.of(1f)).thenReturn(bad)
                .thenReturn(Collections.nCopies(4096, 0f))
                .thenThrow(new IllegalStateException("offline"));
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> service.retrieve(request)).isInstanceOf(ServiceException.class);
        }
        assertThatThrownBy(() -> service.retrieve(request)).hasMessage("offline");
        verifyNoInteractions(chunks);
    }

    @Test
    void hybridExpandsEachChannelForLargeTopKAndKeepsKeywordErrorsVisible() {
        request.setMode(RetrievalMode.HYBRID);
        request.setTopK(35);
        when(embeddings.embed(anyString(), anyString())).thenReturn(Collections.nCopies(4096, 1f));
        when(chunks.searchByKeyword(7L, base.getEmbeddingModelId(), "讨论室", 35))
                .thenThrow(new IllegalStateException("keyword unavailable"));
        assertThatThrownBy(() -> service.retrieve(request)).hasMessage("keyword unavailable");
        verify(chunks).searchByVector(eq(7L), eq(base.getEmbeddingModelId()), any(float[].class), eq(35), eq(-1.0));
    }

    @Test
    void shutdownRejectsKeywordWorkInsteadOfDroppingAnUnfinishedFuture() {
        ThreadPoolTaskExecutor executor = new RetrievalConfiguration().keywordRetrievalExecutor();
        executor.initialize();
        executor.shutdown();
        FutureTask<Integer> keywords = new FutureTask<>(() -> 1);
        assertThatThrownBy(() -> executor.execute(keywords)).isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void cancellationDuringEmbeddingPreventsSqlSearch() {
        when(embeddings.embed(anyString(), anyString())).thenAnswer(call -> {
            Thread.currentThread().interrupt();
            return Collections.nCopies(4096, 1f);
        });
        assertThatThrownBy(() -> service.retrieve(request)).isInstanceOf(CancellationException.class);
        verifyNoInteractions(chunks);
    }
}
