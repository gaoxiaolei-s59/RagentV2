package org.puregxl.ragent.rag.knowledge;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.exception.ServiceException;
import org.puregxl.ragent.rag.knowledge.config.KnowledgeStorageConfiguration;
import org.puregxl.ragent.rag.knowledge.config.KnowledgeStorageProperties;
import org.puregxl.ragent.rag.knowledge.dto.request.KnowledgeDocumentUploadRequest;
import org.puregxl.ragent.rag.knowledge.dto.response.KnowledgeDocumentResponse;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeBase;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeDocument;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeBaseMapper;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeDocumentMapper;
import org.puregxl.ragent.rag.knowledge.service.KnowledgeDocumentFile;
import org.puregxl.ragent.rag.knowledge.service.impl.KnowledgeDocumentServiceImpl;
import org.puregxl.ragent.rag.knowledge.storage.DocumentStorage;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.util.unit.DataSize;
import software.amazon.awssdk.services.s3.S3Client;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 文档服务测试，覆盖上传补偿、原文件访问校验及下载和预览的内容类型。
 */
class KnowledgeDocumentServiceTest {
    @TempDir
    Path temporaryDirectory;
    private KnowledgeBaseMapper baseMapper;
    private KnowledgeDocumentMapper documentMapper;
    private DocumentStorage storage;
    private PlatformTransactionManager transactionManager;
    private KnowledgeDocumentServiceImpl service;
    private KnowledgeBase base;
    private KnowledgeStorageProperties properties;

    @BeforeEach
    void setUp() {
        baseMapper = mock(KnowledgeBaseMapper.class);
        documentMapper = mock(KnowledgeDocumentMapper.class);
        storage = mock(DocumentStorage.class);
        transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        base = new KnowledgeBase();
        base.setId(1L);
        base.setName("测试库");
        when(baseMapper.selectById(1L)).thenReturn(base);
        when(baseMapper.selectActiveForUpdate(1L)).thenReturn(base);
        when(documentMapper.insert(any(KnowledgeDocument.class))).thenReturn(1);
        properties = new KnowledgeStorageProperties();
        properties.setTemporaryDirectory(temporaryDirectory);
        service = new KnowledgeDocumentServiceImpl(baseMapper, documentMapper, storage, properties, transactionManager, mock(KnowledgeChunkMapper.class));
    }

    @Test
    void uploadsBytesAndPersistsMetadataWithEffectiveChunkSettings() throws Exception {
        AtomicReference<byte[]> stored = new AtomicReference<>();
        doAnswer(invocation -> {
            stored.set(Files.readAllBytes(invocation.getArgument(1, Path.class)));
            return null;
        }).when(storage).upload(anyString(), any(Path.class), anyString());
        KnowledgeDocumentUploadRequest request = new KnowledgeDocumentUploadRequest();
        request.setName("自定义展示名称");
        request.setChunkSize(500);
        request.setChunkOverlap(50);
        KnowledgeDocumentResponse result = service.uploadKnowledgeDocument(1L, request, file("example.txt", "hello"));
        assertThat(stored.get()).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));
        assertThat(result.getId()).isNotBlank();
        assertThat(result.getKnowledgeBaseId()).isEqualTo("1");
        assertThat(result.getName()).isEqualTo("自定义展示名称");
        assertThat(result.getOriginalFilename()).isEqualTo("example.txt");
        assertThat(result.getSha256()).isEqualTo("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824");
        assertThat(result.getFileSize()).isEqualTo(5);
        assertThat(result.getChunkSize()).isEqualTo(500);
        assertThat(result.getChunkOverlap()).isEqualTo(50);
        assertThat(result.getProcessStatus().name()).isEqualTo("PENDING");
        verify(documentMapper).insert(any(KnowledgeDocument.class));
        verify(transactionManager).commit(any());
        assertTemporaryFilesRemoved();
    }

    @Test
    void downloadsByStoredKeyAndKeepsTheOriginalFilename() throws Exception {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setId(2L);
        document.setKnowledgeBaseId(1L);
        document.setName("展示名");
        document.setOriginalFilename("原件.pdf");
        document.setStorageKey("knowledge/1/2.pdf");
        document.setFileSize(2L);
        when(documentMapper.selectOne(any())).thenReturn(document);
        when(storage.openStream("knowledge/1/2.pdf")).thenReturn(new ByteArrayInputStream(new byte[]{1, 2}));

        KnowledgeDocumentFile file = service.download(1L, 2L);
        try (InputStream input = file.getInputStream()) {
            assertThat(file.getOriginalFilename()).isEqualTo("原件.pdf");
            assertThat(file.getFileSize()).isEqualTo(2L);
            assertThat(input.readAllBytes()).containsExactly(1, 2);
        }
        verifyNoInteractions(transactionManager);
    }

    @Test
    void previewUsesTrustedTypesAndRejectsUnsupportedFilesBeforeReadingStorage() throws Exception {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setStorageKey("knowledge/1/2.md");
        document.setFileExtension("docx");
        document.setOriginalFilename("说明.docx");
        document.setContentType("text/html");
        document.setFileSize(3L);
        when(documentMapper.selectOne(any())).thenReturn(document);
        assertThatThrownBy(() -> service.preview(1L, 2L)).isInstanceOf(ClientException.class)
                .hasMessageContaining("下载");
        verifyNoInteractions(storage);
        for (String type : List.of("md", "txt", "csv")) {
            document.setFileExtension(type);
            document.setOriginalFilename("说明." + type);
            when(storage.openStream(document.getStorageKey())).thenReturn(new ByteArrayInputStream(new byte[3]));
            KnowledgeDocumentFile file = service.preview(1L, 2L);
            try (InputStream input = file.getInputStream()) {
                assertThat(file.getContentType()).isEqualTo("text/plain;charset=UTF-8");
                assertThat(input.readAllBytes()).hasSize(3);
            }
        }
    }

    @Test
    void readsOriginalThroughS3ClientAndHandlesMissingObject() throws Exception {
        // 通过本地 HTTP 服务验证真实 SDK 的桶路径、流式读取及错误映射，不连接真实 RustFS。
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] bytes = "文档原件".getBytes(StandardCharsets.UTF_8);
        server.createContext("/", exchange -> {
            try (exchange) {
                if ("GET".equals(exchange.getRequestMethod())
                        && "/documents/knowledge/1/2.txt".equals(exchange.getRequestURI().getPath())) {
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } else {
                    exchange.sendResponseHeaders(404, -1);
                }
            }
        });
        server.start();
        properties.setBucket("documents");
        properties.setEndpoint(URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
        KnowledgeStorageConfiguration config = new KnowledgeStorageConfiguration();
        try (S3Client client = config.documentS3Client(properties)) {
            DocumentStorage objects = config.documentStorage(client, properties);
            try (InputStream stream = objects.openStream("knowledge/1/2.txt")) {
                assertThat(stream.readAllBytes()).isEqualTo(bytes);
            }
            assertThatThrownBy(() -> objects.openStream("missing.txt"))
                    .isInstanceOf(ServiceException.class).hasMessageContaining("原文件读取失败");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void checksPdfSignatureAndPreservesTheEntireStream() throws Exception {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setOriginalFilename("测试.pdf");
        document.setFileExtension("pdf");
        document.setStorageKey("knowledge/1/2.pdf");
        byte[] bytes = "%PDF-1.7".getBytes(StandardCharsets.US_ASCII);
        document.setFileSize((long) bytes.length);
        when(documentMapper.selectOne(any())).thenReturn(document);
        ByteArrayInputStream invalid = spy(new ByteArrayInputStream(new byte[8]));
        when(storage.openStream(document.getStorageKey())).thenReturn(invalid, new ByteArrayInputStream(bytes));
        assertThatThrownBy(() -> service.preview(1L, 2L)).isInstanceOf(ClientException.class);
        verify(invalid).close();
        KnowledgeDocumentFile file = service.preview(1L, 2L);
        try (InputStream input = file.getInputStream()) {
            assertThat(file.getContentType()).isEqualTo("application/pdf");
            assertThat(input.readAllBytes()).isEqualTo(bytes);
        }
    }

    @Test
    void refusesMissingOrDisabledDocumentsBeforeOpeningStorage() {
        assertThatThrownBy(() -> service.download(9L, 2L)).isInstanceOf(ClientException.class);
        assertThatThrownBy(() -> service.download(1L, 2L)).isInstanceOf(ClientException.class);
        KnowledgeDocument document = new KnowledgeDocument();
        document.setEnabled(false);
        when(documentMapper.selectOne(any())).thenReturn(document);
        assertThatThrownBy(() -> service.download(1L, 2L)).isInstanceOf(ClientException.class);
        assertThatThrownBy(() -> service.preview(1L, 2L)).isInstanceOf(ClientException.class);
        base.setEnabled(false);
        document.setEnabled(true);
        assertThatThrownBy(() -> service.download(1L, 2L)).isInstanceOf(ClientException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void rejectsMissingEmptyUnsupportedOrUnsafeFileBeforeUploading() {
        for (MockMultipartFile file : new MockMultipartFile[]{null, file("empty.txt", ""), file("program.exe", "x"),
                file("../escape.txt", "x"), file("..\\escape.txt", "x"), file("name\r\nheader.txt", "x")}) {
            assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), file))
                    .isInstanceOf(ClientException.class);
        }
        verifyNoInteractions(storage, documentMapper);
    }

    @Test
    void rejectsMissingOrDisabledKnowledgeBase() {
        when(baseMapper.selectById(1L)).thenReturn(null);
        assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), file("x.txt", "x")))
                .isInstanceOf(ClientException.class);
        when(baseMapper.selectById(1L)).thenReturn(base);
        base.setEnabled(false);
        assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), file("x.txt", "x")))
                .isInstanceOf(ClientException.class);
        verifyNoInteractions(storage, documentMapper);
    }

    @Test
    void validatesEffectiveOverlapAgainstKnowledgeBaseDefault() {
        base.setChunkSize(50);
        assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), file("x.txt", "x")))
                .isInstanceOf(ClientException.class).hasMessageContaining("重叠");
        verifyNoInteractions(storage, documentMapper);
    }

    @Test
    void deletesUploadedObjectWhenDatabaseInsertFails() throws Exception {
        when(documentMapper.insert(any(KnowledgeDocument.class))).thenThrow(new IllegalStateException("insert failed"));
        assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), file("x.txt", "x")))
                .hasMessageContaining("insert failed");
        verify(storage).delete(anyString());
        verify(transactionManager).rollback(any());
        assertTemporaryFilesRemoved();
    }

    @Test
    void rechecksParentAfterStorageUploadAndCompensatesIfDeleted() throws Exception {
        when(baseMapper.selectActiveForUpdate(1L)).thenReturn(null);
        assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), file("x.txt", "x")))
                .isInstanceOf(ClientException.class);
        verify(storage).delete(anyString());
        verify(documentMapper, never()).insert(any(KnowledgeDocument.class));
        assertTemporaryFilesRemoved();
    }

    @Test
    void cleansUpPossibleObjectAfterStorageFailureAndDoesNotInsertDocument() throws Exception {
        doThrow(new IllegalStateException("storage failed")).when(storage).upload(anyString(), any(Path.class), anyString());
        assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), file("x.txt", "x")))
                .hasMessageContaining("storage failed");
        verify(storage).delete(anyString());
        verifyNoInteractions(documentMapper);
        assertTemporaryFilesRemoved();
    }

    @Test
    void limitsActualStreamBytesEvenIfReportedSizeIsSmaller() throws Exception {
        properties.setMaxFileSize(DataSize.ofBytes(2));
        MockMultipartFile misleadingFile = new MockMultipartFile("file", "x.txt", "text/plain", new byte[]{1, 2, 3}) {
            @Override
            public long getSize() {
                return 1;
            }
        };
        assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), misleadingFile))
                .isInstanceOf(ClientException.class).hasMessageContaining("大小");
        verifyNoInteractions(storage, documentMapper);
        assertTemporaryFilesRemoved();
    }

    @Test
    void preservesOriginalFailureWhenCompensationAlsoFails() throws Exception {
        when(documentMapper.insert(any(KnowledgeDocument.class))).thenThrow(new IllegalStateException("insert failed"));
        doThrow(new IllegalStateException("cleanup failed")).when(storage).delete(anyString());
        assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), file("x.txt", "x")))
                .hasMessageContaining("insert failed").satisfies(error -> {
                    assertThat(error.getSuppressed()).hasSize(1);
                    assertThat(error.getSuppressed()[0]).hasMessageContaining("cleanup failed");
                });
        assertTemporaryFilesRemoved();
    }

    @Test
    void compensatesWhenTransactionCommitFailsAfterInsert() throws Exception {
        doThrow(new IllegalStateException("commit failed")).when(transactionManager).commit(any());
        assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), file("x.txt", "x")))
                .hasMessageContaining("commit failed");
        verify(documentMapper).insert(any(KnowledgeDocument.class));
        verify(storage).delete(anyString());
        assertTemporaryFilesRemoved();
    }

    @Test
    void compensatesWhenKnowledgeBaseBecomesDisabledDuringUpload() throws Exception {
        KnowledgeBase disabled = new KnowledgeBase();
        disabled.setId(1L);
        disabled.setEnabled(false);
        when(baseMapper.selectActiveForUpdate(1L)).thenReturn(disabled);
        assertThatThrownBy(() -> service.uploadKnowledgeDocument(1L, new KnowledgeDocumentUploadRequest(), file("x.txt", "x")))
                .isInstanceOf(ClientException.class).hasMessageContaining("禁用");
        verify(storage).delete(anyString());
        verify(documentMapper, never()).insert(any(KnowledgeDocument.class));
        assertTemporaryFilesRemoved();
    }

    private MockMultipartFile file(String name, String text) {
        return new MockMultipartFile("file", name, "text/plain", text.getBytes(StandardCharsets.UTF_8));
    }

    private void assertTemporaryFilesRemoved() throws Exception {
        try (Stream<Path> files = Files.list(temporaryDirectory)) {
            assertThat(files).isEmpty();
        }
    }
}
