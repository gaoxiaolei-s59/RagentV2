package org.puregxl.ragent.rag.knowledge.ingestion.splitter.structure;

import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentChunk;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.model.SplitOptions;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.DocumentSplitter;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.text.TextSplitterRegistry;

import java.util.List;

/** 解析器已按页或整篇正文输出时直接逐块处理。章节和表格自行组织结构单元。 */
abstract class AbstractDocumentSplitter implements DocumentSplitter {
    private final TextSplitterRegistry algorithms;

    AbstractDocumentSplitter(TextSplitterRegistry algorithms) {
        this.algorithms = algorithms;
    }

    @Override
    public final List<DocumentChunk> split(List<DocumentSection> sections, SplitOptions options) {
        ChunkCollector output = new ChunkCollector(options, algorithms.resolve(options.getStrategy()));
        collect(sections, output);
        return output.getChunks();
    }

    void collect(List<DocumentSection> sections, ChunkCollector output) {
        sections.forEach(output::split);
    }
}
