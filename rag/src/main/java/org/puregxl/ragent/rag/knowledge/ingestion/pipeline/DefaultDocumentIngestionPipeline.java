package org.puregxl.ragent.rag.knowledge.ingestion.pipeline;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.knowledge.ingestion.cleaner.TextCleaner;
import org.puregxl.ragent.rag.knowledge.ingestion.model.*;
import org.puregxl.ragent.rag.knowledge.ingestion.parser.DocumentParser;
import org.puregxl.ragent.rag.knowledge.ingestion.parser.DocumentParserRegistry;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.DocumentSplitter;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.DocumentSplitterRegistry;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;
import org.springframework.stereotype.Component;

import java.io.*;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipInputStream;

/**
 * 纯解析与切片过程。存储访问、任务状态和事务由调用方管理。
 */
@Component
@RequiredArgsConstructor
public class DefaultDocumentIngestionPipeline implements DocumentIngestionPipeline {
    private static final int MAX_BYTES = 50 * 1024 * 1024;
    private final DocumentParserRegistry parsers;
    private final TextCleaner cleaner;
    private final DocumentSplitterRegistry splitters;

    @Override
    public List<DocumentChunk> execute(DocumentSource source, InputStream input, SplitOptions options) throws IOException {
        int size = options.getChunkSize();
        if (size < 1 || size > 100_000 || options.getChunkOverlap() < 0 || options.getChunkOverlap() >= size) {
            throw new ClientException("切片长度须为 1 到 100000，重叠须非负且小于切片长度");
        }
        DocumentParser parser = parsers.resolve(source);
        SplitStrategy strategy = SplitStrategy.resolve(source.getFileExtension(), options.getStrategy());
        DocumentSplitter splitter = splitters.resolve(source);
        byte[] data = input.readNBytes(MAX_BYTES + 1);
        if (data.length > MAX_BYTES) {
            throw new ClientException("切片原文件不能超过 50 MB");
        }
        if (Set.of("docx", "pptx", "xlsx").contains(source.getFileExtension())) {
            checkArchive(data);
        }
        List<DocumentSection> sections;
        try (ByteArrayInputStream copy = new ByteArrayInputStream(data)) {
            sections = parser.parse(source, copy);
        } catch (ClientException failure) {
            throw failure;
        } catch (RuntimeException | IOException failure) {
            throw new ClientException("文件解析失败，请检查文件格式、加密状态或 UTF-8 编码");
        }
        if (options.isCleanText()) {
            sections = sections.stream().map(section -> section.toBuilder()
                    .content(cleaner.clean(section.getContent())).build()).toList();
        }
        if (sections.isEmpty()) {
            throw new ClientException("文档没有可切分的正文");
        }
        List<DocumentChunk> chunks = splitter.split(sections, options.toBuilder().strategy(strategy).build());
        if (chunks.isEmpty()) {
            throw new ClientException("未生成有效切片");
        }
        return chunks;
    }

    /**
     * 按实际解压字节数计量，避免只信任 ZIP 目录中的大小声明。
     */
    private void checkArchive(byte[] data) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int entries = 0;
            while (zip.getNextEntry() != null) {
                if (++entries > 5000) {
                    throw new ClientException("Office 文档内部条目过多");
                }
                int n;
                while ((n = zip.read(buffer)) != -1) {
                    total += n;
                    if (total > 128L * 1024 * 1024) {
                        throw new ClientException("Office 文档解压后超过 128 MB");
                    }
                }
            }
        }
    }
}
