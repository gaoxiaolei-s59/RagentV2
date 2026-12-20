package org.puregxl.ragent.rag.knowledge.ingestion.splitter.structure;

import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.text.TextSplitterRegistry;
import org.springframework.stereotype.Component;

/** Markdown 使用 CommonMark 识别的标题层级分章。 */
@Component
public class MarkdownDocumentSplitter extends HeadingDocumentSplitter {
    public MarkdownDocumentSplitter(TextSplitterRegistry algorithms) {
        super(algorithms);
    }

    @Override
    public boolean supports(DocumentSource source) {
        return "md".equals(source.getFileExtension());
    }
}
