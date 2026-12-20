package org.puregxl.ragent.bootstrap.knowledge;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.framework.config.DataBaseConfiguration;
import org.puregxl.ragent.framework.web.GlobalExceptionHandler;
import org.puregxl.ragent.rag.knowledge.config.KnowledgeDataSourceConfiguration;
import org.puregxl.ragent.rag.knowledge.config.KnowledgeStorageProperties;
import org.puregxl.ragent.rag.knowledge.controller.KnowledgeDocumentController;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeBase;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeBaseMapper;
import org.puregxl.ragent.rag.knowledge.service.KnowledgeDocumentService;
import org.puregxl.ragent.rag.knowledge.service.impl.KnowledgeDocumentServiceImpl;
import org.puregxl.ragent.rag.knowledge.storage.DocumentStorage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实 PostgreSQL 验证文档管理、所属关系及级联删除；测试数据随事务回滚。 */
@SpringJUnitConfig(classes = {KnowledgeDataSourceConfiguration.class, DataBaseConfiguration.class,
        KnowledgeDocumentServiceImpl.class, KnowledgeDocumentManagementPgsqlIntegrationTest.Dependencies.class},
        initializers = ConfigDataApplicationContextInitializer.class)
@ActiveProfiles("pgsql")
@Transactional
@EnabledIfSystemProperty(named = "knowledge.pgsql.test", matches = "true")
class KnowledgeDocumentManagementPgsqlIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    static class Dependencies {
        @Bean DocumentStorage storage() { return mock(DocumentStorage.class); }
        @Bean KnowledgeStorageProperties properties() { return new KnowledgeStorageProperties(); }
    }

    @Autowired KnowledgeBaseMapper baseMapper;
    @Autowired KnowledgeDocumentService service;
    @Autowired DataSource dataSource;
    @Autowired DocumentStorage storage;
    JdbcTemplate jdbc;
    MockMvc mvc;
    long baseId;
    long otherBaseId;
    long documentId;
    String path;

    @BeforeEach void setup() {
        reset(storage);
        jdbc = new JdbcTemplate(dataSource);
        KnowledgeBase base = new KnowledgeBase();
        base.setName("文档管理测试库"); baseMapper.insert(base); baseId = base.getId();
        KnowledgeBase other = new KnowledgeBase();
        other.setName("另一个测试库"); baseMapper.insert(other); otherBaseId = other.getId();
        documentId = insertDocument(baseId, "原名称", true);
        path = "/knowledge-base/" + baseId + "/docs";
        mvc = MockMvcBuilders.standaloneSetup(new KnowledgeDocumentController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    long insertDocument(long kbId, String name, boolean enabled) {
        long id = IdWorker.getId();
        jdbc.update("INSERT INTO knowledge_document(id,knowledge_base_id,name,original_filename,file_extension,"
                        + "content_type,file_size,storage_key,sha256,chunk_size,chunk_overlap,enabled) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                id, kbId, name, "original.txt", "txt", "text/plain", 5, "test/" + id, "a".repeat(64), 800, 100, enabled);
        return id;
    }

    @Test void detailAndRenamePreserveFileAndDisabledState() throws Exception {
        jdbc.update("UPDATE knowledge_document SET enabled=false WHERE id=?", documentId);
        mvc.perform(put(path + "/" + documentId).contentType("application/json").content("{\"name\":\" 新名称 \"}"))
                .andExpect(jsonPath("$.code").value("0"));
        mvc.perform(get(path + "/" + documentId))
                .andExpect(jsonPath("$.data.id").value(Long.toString(documentId)))
                .andExpect(jsonPath("$.data.name").value("新名称"))
                .andExpect(jsonPath("$.data.originalFilename").value("original.txt"))
                .andExpect(jsonPath("$.data.enabled").value(false));
        verifyNoInteractions(storage);
    }

    @Test void pagesWithinBaseWithFiltersAndStableOrdering() throws Exception {
        insertDocument(baseId, "筛选文档", false);
        insertDocument(otherBaseId, "筛选文档", false);
        long deleted = insertDocument(baseId, "筛选文档", false);
        jdbc.update("UPDATE knowledge_document SET del_flag=1 WHERE id=?", deleted);
        mvc.perform(get(path).param("name", "筛选").param("enabled", "false").param("processStatus", "PENDING"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].name").value("筛选文档"));
        mvc.perform(get(path).param("pageNum", "2").param("pageSize", "1"))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.records[0].id").value(Long.toString(documentId)));
    }

    @Test void rejectsOperationsThroughAnotherBase() throws Exception {
        String foreignPath = "/knowledge-base/" + otherBaseId + "/docs/" + documentId;
        mvc.perform(get(foreignPath)).andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(get(foreignPath + "/download")).andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(get(foreignPath + "/preview")).andExpect(jsonPath("$.code").value("A000001"));
        verifyNoInteractions(storage);
        mvc.perform(put(foreignPath).contentType("application/json").content("{\"name\":\"错误修改\"}"))
                .andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(patch(foreignPath + "/enabled").contentType("application/json").content("{\"enabled\":false}"))
                .andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(delete(foreignPath)).andExpect(jsonPath("$.code").value("A000001"));
        assertThat(jdbc.queryForObject("SELECT name FROM knowledge_document WHERE id=?", String.class, documentId)).isEqualTo("原名称");
    }

    @Test void togglePreservesChunksAndDisabledBaseAllowsManagement() throws Exception {
        long chunkId = insertChunk(documentId);
        jdbc.update("UPDATE knowledge_base SET enabled=false WHERE id=?", baseId);
        mvc.perform(patch(path + "/" + documentId + "/enabled").contentType("application/json").content("{\"enabled\":false}"))
                .andExpect(jsonPath("$.code").value("0"));
        mvc.perform(get(path + "/" + documentId)).andExpect(jsonPath("$.data.enabled").value(false));
        assertThat(jdbc.queryForObject("SELECT enabled FROM knowledge_chunk WHERE id=?", Boolean.class, chunkId)).isTrue();
        mvc.perform(patch(path + "/" + documentId + "/enabled").contentType("application/json").content("{\"enabled\":true}"))
                .andExpect(jsonPath("$.code").value("0"));
    }

    long insertChunk(long docId) {
        long id = IdWorker.getId();
        jdbc.update("INSERT INTO knowledge_chunk(id,knowledge_base_id,document_id,chunk_no,content,content_hash) VALUES(?,?,?,?,?,?)",
                id, baseId, docId, 1, "正文", "b".repeat(64));
        return id;
    }

    @Test void deletesOnlyDocumentAndItsChunksAndKeepsFile() throws Exception {
        long chunkId = insertChunk(documentId);
        long otherDocument = insertDocument(baseId, "保留文档", true);
        long otherChunk = insertChunk(otherDocument);
        mvc.perform(delete(path + "/" + documentId)).andExpect(jsonPath("$.code").value("0"));
        assertThat(jdbc.queryForObject("SELECT del_flag FROM knowledge_document WHERE id=?", Integer.class, documentId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT del_flag FROM knowledge_chunk WHERE id=?", Integer.class, chunkId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT del_flag FROM knowledge_chunk WHERE id=?", Integer.class, otherChunk)).isZero();
        mvc.perform(get(path + "/" + documentId)).andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(get(path + "/" + documentId + "/download")).andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(get(path + "/" + documentId + "/preview")).andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(get(path)).andExpect(jsonPath("$.data.total").value(1));
        verifyNoInteractions(storage);
    }

    @Test void validatesInputAndRejectsDeletedParent() throws Exception {
        mvc.perform(get(path).param("pageSize", "101")).andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(put(path + "/" + documentId).contentType("application/json").content("{\"name\":\" \"}"))
                .andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(patch(path + "/" + documentId + "/enabled").contentType("application/json").content("{}"))
                .andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(get(path + "/0")).andExpect(jsonPath("$.code").value("A000001"));
        baseMapper.deleteById(baseId);
        mvc.perform(get(path + "/" + documentId)).andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(get(path)).andExpect(jsonPath("$.code").value("A000001"));
    }
}
