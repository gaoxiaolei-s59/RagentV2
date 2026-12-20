package org.puregxl.ragent.rag.knowledge.ingestion.splitter.structure;

import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.puregxl.ragent.rag.knowledge.ingestion.model.SplitOptions;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.text.TextSplitterRegistry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/** Excel 和 CSV 按工作表合并相邻完整记录。长行单独切分，所有子块沿用该行行号。 */
@Component
public class TableDocumentSplitter extends AbstractDocumentSplitter {
    public TableDocumentSplitter(TextSplitterRegistry algorithms) {
        super(algorithms);
    }

    @Override
    public boolean supports(DocumentSource source) {
        return SplitStrategy.isTable(source.getFileExtension());
    }

    @Override
    void collect(List<DocumentSection> rows, ChunkCollector output) {
        SplitOptions options = output.getOptions();
        if (options.getStrategy() != SplitStrategy.AUTO && options.getStrategy() != SplitStrategy.TABLE) {
            // 用户显式选择文本算法时逐行切分，防止跨行后丢失来源。
            super.collect(rows, output);
            return;
        }
        int start = 0;
        while (start < rows.size()) {
            DocumentSection first = rows.get(start);
            StringBuilder text = new StringBuilder(first.getContent());
            int length = text.codePointCount(0, text.length());
            if (length > options.getChunkSize()) {
                output.split(first);
                start++;
                continue;
            }
            int end = start + 1;
            while (end < rows.size()) {
                DocumentSection next = rows.get(end);
                int extra = 2 + next.getContent().codePointCount(0, next.getContent().length());
                if (!Objects.equals(first.getSheetName(), next.getSheetName()) || length + extra > options.getChunkSize()) {
                    break;
                }
                text.append("\n\n").append(next.getContent());
                length += extra;
                end++;
            }
            output.add(text.toString(), first, rows.get(end - 1));
            start = end;
        }
    }
}
