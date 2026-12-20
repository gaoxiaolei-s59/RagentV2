package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import org.commonmark.node.Heading;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.text.TextContentRenderer;
import org.puregxl.ragent.rag.knowledge.ingestion.model.*;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** 只将顶层标题作为章节边界，代码围栏内的井号保留在正文中。 */
@Component
public class MarkdownDocumentParser implements DocumentParser {
    @Override
    public boolean supports(DocumentSource source) {
        return "md".equals(source.getFileExtension());
    }

    @Override
    public List<DocumentSection> parse(DocumentSource source, InputStream input) throws IOException {
        Node root = Parser.builder().build().parse(SectionCollector.text(input));
        TextContentRenderer renderer = TextContentRenderer.builder().build();
        SectionCollector sections = new SectionCollector();
        for (Node node = root.getFirstChild(); node != null; node = node.getNext()) {
            Integer level = node instanceof Heading heading ? heading.getLevel() : null;
            sections.add(DocumentSection.builder().headingLevel(level).content(renderer.render(node)).build());
        }
        return sections.result();
    }
}
