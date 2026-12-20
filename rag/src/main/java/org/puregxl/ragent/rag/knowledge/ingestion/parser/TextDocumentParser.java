package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import org.puregxl.ragent.rag.knowledge.ingestion.model.*;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

@Component
public class TextDocumentParser implements DocumentParser {
    @Override
    public boolean supports(DocumentSource source) {
        return "txt".equals(source.getFileExtension());
    }

    @Override
    public List<DocumentSection> parse(DocumentSource source, InputStream input) throws IOException {
        SectionCollector sections = new SectionCollector();
        sections.add(SectionCollector.text(input), null, null);
        return sections.result();
    }
}
