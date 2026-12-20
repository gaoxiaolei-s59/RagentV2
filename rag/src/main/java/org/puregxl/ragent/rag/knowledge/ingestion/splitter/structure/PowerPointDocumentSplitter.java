package org.puregxl.ragent.rag.knowledge.ingestion.splitter.structure;

import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.text.TextSplitterRegistry;
import org.springframework.stereotype.Component;

import java.util.List;

/** 每张幻灯片独立成块，单页超长时每个子块都保留页码与标题。 */
@Component
public class PowerPointDocumentSplitter extends AbstractDocumentSplitter {
    public PowerPointDocumentSplitter(TextSplitterRegistry algorithms) {
        super(algorithms);
    }

    @Override
    public boolean supports(DocumentSource source) {
        return List.of("ppt", "pptx").contains(source.getFileExtension());
    }
}
