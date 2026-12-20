package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.sl.usermodel.*;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

@Component
public class PowerPointDocumentParser implements DocumentParser {
    @Override
    public boolean supports(DocumentSource source) {
        return List.of("ppt", "pptx").contains(source.getFileExtension());
    }

    @Override
    public List<DocumentSection> parse(DocumentSource source, InputStream input) throws IOException {
        SectionCollector sections = new SectionCollector();
        try (SlideShow<?, ?> slides = "ppt".equals(source.getFileExtension())
                ? new HSLFSlideShow(input) : new XMLSlideShow(input)) {
            int page = 0;
            for (Slide<?, ?> slide : slides.getSlides()) {
                StringBuilder text = new StringBuilder();
                append(slide, text);
                sections.add(text.toString().strip(), ++page, slide.getTitle());
            }
        }
        return sections.result();
    }

    private void append(ShapeContainer<?, ?> container, StringBuilder target) {
        for (Shape<?, ?> shape : container.getShapes()) {
            if (shape instanceof TextShape<?, ?> text) {
                target.append(text.getText()).append('\n');
            } else if (shape instanceof TableShape<?, ?> table) {
                for (int row = 0; row < table.getNumberOfRows(); row++) {
                    for (int col = 0; col < table.getNumberOfColumns(); col++) {
                        TableCell<?, ?> cell = table.getCell(row, col);
                        if (cell != null) {
                            target.append(cell.getText()).append('\t');
                        }
                    }
                    target.append('\n');
                }
            } else if (shape instanceof GroupShape<?, ?> group) {
                append(group, target);
            }
        }
    }
}
