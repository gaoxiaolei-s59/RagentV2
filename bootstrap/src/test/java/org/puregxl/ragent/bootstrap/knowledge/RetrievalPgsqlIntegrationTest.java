package org.puregxl.ragent.bootstrap.knowledge;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.framework.config.DataBaseConfiguration;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.context.UserInfoDTO;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.retrieval.RetrievalService;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.framework.retrieval.model.RetrievalMode;
import org.puregxl.ragent.framework.retrieval.model.RetrievalRequest;
import org.puregxl.ragent.framework.web.GlobalExceptionHandler;
import org.puregxl.ragent.infra.embedding.EmbeddingService;
import org.puregxl.ragent.rag.knowledge.config.KnowledgeDataSourceConfiguration;
import org.puregxl.ragent.rag.knowledge.controller.KnowledgeRetrievalController;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeBase;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeChunk;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeDocument;
import org.puregxl.ragent.rag.knowledge.enums.ChunkVectorStatus;
import org.puregxl.ragent.rag.knowledge.enums.DocumentProcessStatus;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeBaseMapper;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeDocumentMapper;
import org.puregxl.ragent.rag.rag.core.retrieval.RetrievalConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** 使用真实 pgvector 计算距离，只替换远端模型。每个用例在事务中独立回滚。 */
@SpringJUnitConfig(classes = {KnowledgeDataSourceConfiguration.class, DataBaseConfiguration.class,
        RetrievalConfiguration.class, KnowledgeRetrievalController.class},
        initializers = ConfigDataApplicationContextInitializer.class)
@ActiveProfiles("pgsql")
@EnabledIfSystemProperty(named = "retrieval.pgsql.test", matches = "true")
@Transactional
class RetrievalPgsqlIntegrationTest {
    @Autowired KnowledgeBaseMapper bases;
    @Autowired KnowledgeDocumentMapper documents;
    @Autowired KnowledgeChunkMapper chunks;
    @Autowired RetrievalService service;
    @Autowired KnowledgeRetrievalController controller;
    @MockitoBean EmbeddingService embeddings;
    private final KnowledgeBase base = new KnowledgeBase();
    private KnowledgeDocument document;
    private RetrievalRequest request;

    @BeforeEach
    void setup() {
        UserContext.setUserContext(UserInfoDTO.builder().userId("alice").role("admin").build());
        base.setName("海岬图书馆");
        base.setEmbeddingModelId("qwen3-vl-embedding-8b");
        base.setEmbeddingDimension(4096);
        bases.insert(base);
        document = document(base.getId());
        request = RetrievalRequest.builder().userId("alice").knowledgeBaseIds(List.of(base.getId()))
                .query("四个人能用讨论室吗？").build();
        List<Float> query = new ArrayList<>(Collections.nCopies(4096, 0f));
        query.set(0, 1f);
        when(embeddings.embed(request.getQuery(), base.getEmbeddingModelId())).thenReturn(query);
    }

    @AfterEach
    void clear() {
        UserContext.removeUserContext();
    }

    private KnowledgeDocument document(Long kb) {
        KnowledgeDocument doc = new KnowledgeDocument();
        doc.setKnowledgeBaseId(kb);
        doc.setName("座位预约");
        doc.setOriginalFilename("预约.md");
        doc.setContentType("text/markdown");
        doc.setFileExtension("md");
        doc.setStorageKey("test/" + kb);
        doc.setSha256("a".repeat(64));
        doc.setFileSize(100L);
        doc.setChunkSize(500);
        doc.setChunkOverlap(50);
        doc.setProcessStatus(DocumentProcessStatus.PROCESSING);
        documents.insert(doc);
        return doc;
    }

    private KnowledgeChunk chunk(KnowledgeDocument doc, float first, float second) {
        float[] vector = new float[4096];
        vector[0] = first;
        vector[1] = second;
        KnowledgeChunk chunk = new KnowledgeChunk();
        chunk.setKnowledgeBaseId(doc.getKnowledgeBaseId());
        chunk.setDocumentId(doc.getId());
        chunk.setBatchId(123L);
        chunk.setChunkNo(1);
        chunk.setHeading("选择区域 > 讨论区");
        chunk.setStartPage(3);
        chunk.setEndPage(4);
        chunk.setMetadata(Map.of("startRow", 7));
        chunk.setContent("讨论室每间可容纳 6 人");
        chunk.setContentHash("b".repeat(64));
        chunk.setEmbedding(vector);
        chunk.setVectorStatus(ChunkVectorStatus.READY);
        return chunk;
    }

    @Test
    void keywordSearchPreservesIdentifiersAndFindsChineseInHeadingOrBody() {
        KnowledgeChunk audio = chunk(document, 0, 1);
        audio.setHeading("影音资料室");
        audio.setContent("请先前往 HJ-07 取号。错误码 ERR_10086。");
        chunks.insert(audio);
        KnowledgeChunk other = chunk(document, 1, 0);
        other.setContent("HJ-070 和 HJ-08 今天几点开放？ERR_10087");
        chunks.insert(other);
        request.setMode(RetrievalMode.KEYWORD);
        for (String query : List.of("hj-07几点开放？", "err_10086", "影音资料", "前往")) {
            request.setQuery(query);
            assertThat(service.retrieve(request).getHits()).as(query)
                    .extracting(KnowledgeHit::getChunkId).containsExactly(audio.getId().toString());
        }
        request.setQuery("! ' | & ( ) : *");
        assertThat(service.retrieve(request).getHits()).isEmpty();
        verifyNoInteractions(embeddings);
    }

    @Test
    void hybridSearchCombinesBothRankingsBeforeTopKAndPreservesSources() {
        KnowledgeChunk unrelated = chunk(document, 1, 0);
        unrelated.setContent("借阅证");
        unrelated.setHeading(null);
        chunks.insert(unrelated);
        KnowledgeChunk relevant = chunk(document, 0, 1);
        chunks.insert(relevant);
        request.setMode(RetrievalMode.HYBRID);
        request.setTopK(1);
        KnowledgeHit hit = service.retrieve(request).getHits().get(0);
        assertThat(hit.getChunkId()).isEqualTo(relevant.getId().toString());
        assertThat(hit.getScore()).isCloseTo(1.0 / 61 + 1.0 / 62, within(1e-12));
        assertThat(hit.getVectorRank()).isEqualTo(2);
        assertThat(hit.getKeywordRank()).isEqualTo(1);
        assertThat(hit.getMetadata()).containsEntry("startRow", 7L);
        request.setScoreThreshold(0.9);
        request.setTopK(5);
        assertThat(service.retrieve(request).getHits()).anySatisfy(keywordOnly -> {
            assertThat(keywordOnly.getChunkId()).isEqualTo(relevant.getId().toString());
            assertThat(keywordOnly.getVectorRank()).isNull();
            assertThat(keywordOnly.getKeywordRank()).isOne();
        });
    }

    @Test
    void ranksByCosineThenIdAndRetainsEvidenceDuringRepublication() {
        KnowledgeChunk other = chunk(document, 3, 4);
        chunks.insert(other);
        KnowledgeChunk first = chunk(document, 1, 0);
        chunks.insert(first);
        KnowledgeChunk second = chunk(document, 2, 0);
        chunks.insert(second);
        chunks.insert(chunk(document, -1, 0));
        request.setTopK(3);
        List<KnowledgeHit> hits = service.retrieve(request).getHits();
        assertThat(hits).extracting(KnowledgeHit::getChunkId).containsExactly(
                first.getId().toString(), second.getId().toString(), other.getId().toString());
        assertThat(hits.get(2).getScore()).isCloseTo(0.6, within(0.00001));
        KnowledgeHit hit = hits.get(0);
        assertThat(hit.getKnowledgeBaseId()).isEqualTo(base.getId().toString());
        assertThat(hit.getDocumentId()).isEqualTo(document.getId().toString());
        assertThat(hit.getDocumentName()).isEqualTo("座位预约");
        assertThat(hit.getHeading()).isEqualTo(first.getHeading());
        assertThat(hit.getContent()).isEqualTo(first.getContent());
        assertThat(hit.getMetadata()).containsEntry("startRow", 7L);
        assertThat(hit.getStartPage()).isEqualTo(3);
        assertThat(hit.getEndPage()).isEqualTo(4);
        assertThat(hit.getBatchId()).isEqualTo("123");
        document.setProcessStatus(DocumentProcessStatus.FAILED);
        documents.updateById(document);
        request.setScoreThreshold(1.0);
        assertThat(service.retrieve(request).getHits()).hasSize(2);
        request.setTopK(1);
        assertThat(service.retrieve(request).getHits()).hasSize(1);
    }

    @Test
    void filtersOtherBasesDisabledDeletedUnreadyAndMissingOrZeroVectors() {
        KnowledgeBase other = new KnowledgeBase();
        other.setName("另一个库");
        other.setEmbeddingModelId(base.getEmbeddingModelId());
        other.setEmbeddingDimension(4096);
        bases.insert(other);
        chunks.insert(chunk(document(other.getId()), 1, 0));
        KnowledgeChunk disabled = chunk(document, 1, 0);
        disabled.setEnabled(false);
        chunks.insert(disabled);
        KnowledgeChunk deleted = chunk(document, 1, 0);
        chunks.insert(deleted);
        chunks.deleteById(deleted.getId());
        KnowledgeChunk pending = chunk(document, 1, 0);
        pending.setVectorStatus(ChunkVectorStatus.PENDING);
        chunks.insert(pending);
        KnowledgeChunk missing = chunk(document, 1, 0);
        missing.setEmbedding(null);
        chunks.insert(missing);
        request.setMode(RetrievalMode.KEYWORD);
        assertThat(service.retrieve(request).getHits()).isEmpty();
        request.setMode(RetrievalMode.VECTOR);
        chunks.insert(chunk(document, 0, 0));
        assertThat(service.retrieve(request).getHits()).isEmpty();
        request.setMode(RetrievalMode.HYBRID);

        chunks.insert(chunk(document, 1, 0));
        document.setEnabled(false);
        documents.updateById(document);
        assertThat(service.retrieve(request).getHits()).isEmpty();
        document.setEnabled(true);
        documents.updateById(document);
        documents.deleteById(document.getId());
        assertThat(service.retrieve(request).getHits()).isEmpty();
        bases.deleteById(base.getId());
        assertThatThrownBy(() -> service.retrieve(request)).isInstanceOf(ClientException.class);
    }

    @Test
    void rechecksBaseAfterEmbedding() {
        recheckAfterEmbedding(RetrievalMode.VECTOR);
    }

    @Test
    void hybridDropsEarlierKeywordHitsIfBaseDisabledDuringEmbedding() {
        recheckAfterEmbedding(RetrievalMode.HYBRID);
    }

    private void recheckAfterEmbedding(RetrievalMode mode) {
        chunks.insert(chunk(document, 1, 0));
        request.setMode(RetrievalMode.KEYWORD);
        assertThat(service.retrieve(request).getHits()).hasSize(1);
        request.setMode(mode);
        when(embeddings.embed(request.getQuery(), base.getEmbeddingModelId())).thenAnswer(call -> {
            base.setEnabled(false);
            bases.updateById(base);
            return Collections.nCopies(4096, 1f);
        });
        assertThat(service.retrieve(request).getHits()).isEmpty();
    }

    @Test
    void httpUsesSessionIdentityAndPathScope() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        KnowledgeChunk saved = chunk(document, 1, 0);
        chunks.insert(saved);
        String path = "/knowledge-base/" + base.getId() + "/retrieve";
        String body = "{\"query\":\"四个人能用讨论室吗？\",\"topK\":1}";
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(jsonPath("$.data.hits[0].chunkId").value(saved.getId().toString()))
                .andExpect(jsonPath("$.data.hits[0].score").value(1.0))
                .andExpect(jsonPath("$.data.hits[0].embedding").doesNotExist());
        String hybrid = """
                {"query":"四个人能用讨论室吗？","mode":"HYBRID","topK":1}
                """;
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(hybrid))
                .andExpect(jsonPath("$.data.hits[0].vectorRank").value(1))
                .andExpect(jsonPath("$.data.hits[0].keywordRank").value(1));
        UserContext.setUserContext(UserInfoDTO.builder().userId("bob").role("user").build());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(hybrid))
                .andExpect(jsonPath("$.message").value("权限不足"))
                .andExpect(jsonPath("$.data").doesNotExist());
        verify(embeddings, times(2)).embed(anyString(), anyString());
    }
}
