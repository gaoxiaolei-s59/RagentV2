package org.puregxl.ragent.rag.knowledge.ingestion.splitter.structure;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentChunk;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.model.SplitOptions;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.text.TextSplitter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 每次试切独立创建，统一管理来源、序号和资源上限。 */
@RequiredArgsConstructor
final class ChunkCollector {
    @Getter
    private final SplitOptions options;
    private final TextSplitter algorithm;
    @Getter
    private final List<DocumentChunk> chunks = new ArrayList<>();
    private int characters;

    /** 每次只切分一个结构单元，重叠文本不会带入下一章、下一页或下一行。 */
    void split(DocumentSection section) {
        algorithm.split(section.getContent(), options, content -> add(content, section, section));
    }

    /** 已经按完整行打包的表格直接写入，保留首尾行号。 */
    void add(String content, DocumentSection first, DocumentSection last) {
        // 超高重叠下，连续空白也可能产生大量窗口，先计入处理上限再过滤。
        characters += content.length();
        boolean blank = content.isBlank();
        if (!blank && first.getHeading() != null) {
            characters += first.getHeading().length();
        }
        if (chunks.size() >= 10_000 || characters > 8_000_000) {
            throw new ClientException("超过 10000 个切片或切片文本过大，请增大切片长度或减小重叠");
        }
        if (blank) {
            return;
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (first.getSheetName() != null) {
            metadata.put("sheet", first.getSheetName());
        }
        if (first.getRowNumber() != null) {
            metadata.put("startRow", first.getRowNumber());
            metadata.put("endRow", last.getRowNumber());
        }
        chunks.add(DocumentChunk.builder().chunkNo(chunks.size() + 1).content(content)
                .startPage(first.getPageNumber()).endPage(last.getPageNumber())
                .heading(first.getHeading()).metadata(metadata).build());
    }
}
