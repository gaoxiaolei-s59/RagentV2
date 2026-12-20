package org.puregxl.ragent.rag.knowledge.ingestion.splitter.structure;

import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.text.TextSplitterRegistry;
import org.springframework.stereotype.Component;

import java.util.List;

/** Word 按标题分章，普通段落及表格按阅读顺序留在当前章节。 */
@Component
public class WordDocumentSplitter extends HeadingDocumentSplitter {
    public WordDocumentSplitter(TextSplitterRegistry algorithms) {
        super(algorithms);
    }

    @Override
    public boolean supports(DocumentSource source) {
        return List.of("doc", "docx").contains(source.getFileExtension());
    }
}
