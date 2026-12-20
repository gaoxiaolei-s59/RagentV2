package org.puregxl.ragent.rag.knowledge.ingestion.splitter.structure;

import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.text.TextSplitterRegistry;
import org.springframework.stereotype.Component;

/** PDF 以解析器给出的原始页为边界，在页内优先按自然段切分。 */
@Component
public class PdfDocumentSplitter extends AbstractDocumentSplitter {
    public PdfDocumentSplitter(TextSplitterRegistry algorithms) {
        super(algorithms);
    }

    @Override
    public boolean supports(DocumentSource source) {
        return "pdf".equals(source.getFileExtension());
    }
}
