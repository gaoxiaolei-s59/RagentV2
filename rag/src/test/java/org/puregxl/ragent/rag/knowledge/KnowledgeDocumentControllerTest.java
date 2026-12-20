package org.puregxl.ragent.rag.knowledge;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.web.GlobalExceptionHandler;
import org.puregxl.ragent.rag.knowledge.controller.KnowledgeDocumentController;
import org.puregxl.ragent.rag.knowledge.dto.response.KnowledgeDocumentPageResponse;
import org.puregxl.ragent.rag.knowledge.dto.response.KnowledgeDocumentResponse;
import org.puregxl.ragent.rag.knowledge.enums.DocumentProcessStatus;
import org.puregxl.ragent.rag.knowledge.service.KnowledgeDocumentService;
import org.puregxl.ragent.rag.knowledge.service.KnowledgeDocumentFile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 独立验证文档路由、字段绑定和统一响应，无需启动数据库或 RustFS。 */
class KnowledgeDocumentControllerTest {
    private static final String ROOT = "/knowledge-base/1/docs";
    private final KnowledgeDocumentService service = mock(KnowledgeDocumentService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new KnowledgeDocumentController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void uploadsAndQueriesDocumentsUnderTheSameKnowledgeBase() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "example.txt", "text/plain", new byte[]{1});
        KnowledgeDocumentResponse document = KnowledgeDocumentResponse.builder().id("2").knowledgeBaseId("1")
                .processStatus(DocumentProcessStatus.PENDING).build();
        when(service.uploadKnowledgeDocument(eq(1L), argThat(request -> request.getChunkSize() == 500
                && request.getChunkOverlap() == 50 && "说明".equals(request.getName())), same(file)))
                .thenReturn(document);
        when(service.detail(1L, 2L)).thenReturn(document);
        when(service.page(eq(1L), argThat(request -> request.getProcessStatus() == DocumentProcessStatus.PENDING
                && request.getPageNum() == 1 && request.getPageSize() == 10)))
                .thenReturn(new KnowledgeDocumentPageResponse(1, 10, 1, List.of(document)));

        mvc.perform(multipart(ROOT + "/upload").file(file).param("name", "说明")
                        .param("chunkSize", "500").param("chunkOverlap", "50"))
                .andExpect(jsonPath("$.data.id").value("2")).andExpect(jsonPath("$.data.id").isString());
        mvc.perform(get(ROOT + "/2")).andExpect(jsonPath("$.data.knowledgeBaseId").value("1"));
        mvc.perform(get(ROOT).param("processStatus", "PENDING"))
                .andExpect(jsonPath("$.data.records[0].id").value("2"));
    }

    @Test
    void routesDocumentManagementByBothIds() throws Exception {
        mvc.perform(put(ROOT + "/2").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"新名称\"}"))
                .andExpect(jsonPath("$.code").value("0"));
        mvc.perform(patch(ROOT + "/2/enabled").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(jsonPath("$.code").value("0"));
        mvc.perform(delete(ROOT + "/2")).andExpect(jsonPath("$.code").value("0"));
        verify(service).update(eq(1L), eq(2L), argThat(request -> "新名称".equals(request.getName())));
        verify(service).setEnabled(1L, 2L, false);
        verify(service).delete(1L, 2L);
    }

    @Test
    void downloadsOriginalBytesWithUtf8FilenameAndClosesStream() throws Exception {
        byte[] bytes = {0, 42, -1};
        ByteArrayInputStream input = spy(new ByteArrayInputStream(bytes));
        when(service.download(1L, 2L)).thenReturn(new KnowledgeDocumentFile("项目 说明.pdf", bytes.length, "application/octet-stream", input));

        MockHttpServletResponse response = mvc.perform(get(ROOT + "/2/download"))
                .andExpect(status().isOk()).andExpect(content().bytes(bytes))
                .andExpect(content().contentType(MediaType.APPLICATION_OCTET_STREAM))
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, bytes.length))
                .andReturn().getResponse();
        ContentDisposition disposition = ContentDisposition.parse(response.getHeader(HttpHeaders.CONTENT_DISPOSITION));
        assertThat(disposition.isAttachment()).isTrue();
        assertThat(disposition.getFilename()).isEqualTo("项目 说明.pdf");
        verify(input).close();
    }

    @Test
    void previewsTextInlineWithoutRenderingMarkdownOrHtml() throws Exception {
        byte[] bytes = "<script>示例</script>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        ByteArrayInputStream input = spy(new ByteArrayInputStream(bytes));
        when(service.preview(1L, 2L)).thenReturn(new KnowledgeDocumentFile("文档.md", bytes.length,
                "text/plain;charset=UTF-8", input));
        MockHttpServletResponse response = mvc.perform(get(ROOT + "/2/preview"))
                .andExpect(content().contentType("text/plain;charset=UTF-8"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(bytes)).andReturn().getResponse();
        assertThat(ContentDisposition.parse(response.getHeader(HttpHeaders.CONTENT_DISPOSITION)).isInline()).isTrue();
        verify(input).close();
    }

    @Test
    void downloadFailureDoesNotReturnAnAttachment() throws Exception {
        when(service.download(1L, 2L)).thenThrow(new ClientException("文档不存在"));
        mvc.perform(get(ROOT + "/2/download"))
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                .andExpect(jsonPath("$.code").value("A000001"));
    }

    @Test
    void resetsDownloadHeadersWhenReadingFailsBeforeCommit() throws Exception {
        InputStream input = mock(InputStream.class);
        when(input.transferTo(any())).thenThrow(new IOException("read failed"));
        when(service.download(1L, 2L)).thenReturn(new KnowledgeDocumentFile("original.txt", 10, "application/octet-stream", input));
        mvc.perform(get(ROOT + "/2/download"))
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
        verify(input).close();
    }

    @Test
    void rejectsInvalidParametersBeforeCallingService() throws Exception {
        mvc.perform(get(ROOT).param("pageSize", "101")).andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(put(ROOT + "/2").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\" \"}"))
                .andExpect(jsonPath("$.code").value("A000001"));
        mvc.perform(patch(ROOT + "/2/enabled").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(jsonPath("$.code").value("A000001"));
        verifyNoInteractions(service);
    }
}
