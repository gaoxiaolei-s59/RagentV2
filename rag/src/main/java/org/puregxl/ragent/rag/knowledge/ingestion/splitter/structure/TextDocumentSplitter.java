package org.puregxl.ragent.rag.knowledge.ingestion.splitter.structure;

import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.text.TextSplitterRegistry;
import org.springframework.stereotype.Component;

/** TXT 将整个文件视为一个正文单元，按自然段递归切分。 */
@Component
public class TextDocumentSplitter extends AbstractDocumentSplitter {
    public TextDocumentSplitter(TextSplitterRegistry algorithms) {
        super(algorithms);
    }

    @Override
    public boolean supports(DocumentSource source) {
        return "txt".equals(source.getFileExtension());
    }
}
