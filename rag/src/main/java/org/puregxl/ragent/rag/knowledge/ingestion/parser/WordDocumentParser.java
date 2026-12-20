package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.model.StyleDescription;
import org.apache.poi.hwpf.model.StyleSheet;
import org.apache.poi.hwpf.usermodel.Paragraph;
import org.apache.poi.hwpf.usermodel.Range;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPrGeneral;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从 Word 的大纲级别、样式名称或样式 ID 识别标题，表格保留在原文位置。 */
@Component
public class WordDocumentParser implements DocumentParser {
    private static final Pattern HEADING = Pattern.compile("(?i)(?:heading|标题)\\s*([1-9])");

    @Override
    public boolean supports(DocumentSource source) {
        return List.of("doc", "docx").contains(source.getFileExtension());
    }

    @Override
    public List<DocumentSection> parse(DocumentSource source, InputStream input) throws IOException {
        SectionCollector sections = new SectionCollector();
        if ("doc".equals(source.getFileExtension())) {
            try (HWPFDocument word = new HWPFDocument(input)) {
                Range range = word.getRange();
                for (int i = 0; i < range.numParagraphs(); i++) {
                    Paragraph paragraph = range.getParagraph(i);
                    sections.add(DocumentSection.builder().headingLevel(level(word, paragraph))
                            .content(paragraph.text().replace('\u0007', '\t')).build());
                }
            }
        } else {
            try (XWPFDocument word = new XWPFDocument(input)) {
                for (IBodyElement element : word.getBodyElements()) {
                    if (element instanceof XWPFParagraph paragraph) {
                        sections.add(DocumentSection.builder().headingLevel(level(word, paragraph))
                                .content(paragraph.getText()).build());
                    } else if (element instanceof XWPFTable table) {
                        sections.add(table.getText(), null, null);
                    }
                }
            }
        }
        return sections.result();
    }

    private Integer level(HWPFDocument word, Paragraph paragraph) {
        int index = paragraph.getStyleIndex();
        StyleSheet styles = word.getStyleSheet();
        if (index >= 0 && index < styles.numStyles()) {
            StyleDescription style = styles.getStyleDescription(index);
            Integer level = style == null ? null : headingNumber(style.getName());
            if (level != null) {
                return level;
            }
        }
        return outline(paragraph.getLvl());
    }

    private Integer level(XWPFDocument word, XWPFParagraph paragraph) {
        CTPPr properties = paragraph.getCTP().getPPr();
        if (properties != null && properties.isSetOutlineLvl()) {
            return outline(properties.getOutlineLvl().getVal().intValue());
        }
        String id = paragraph.getStyle();
        if (id == null) {
            return null;
        }
        XWPFStyle style = word.getStyles() == null ? null : word.getStyles().getStyle(id);
        if (style != null) {
            CTPPrGeneral format = style.getCTStyle().getPPr();
            if (format != null && format.isSetOutlineLvl()) {
                return outline(format.getOutlineLvl().getVal().intValue());
            }
            Integer level = headingNumber(style.getName());
            if (level != null) {
                return level;
            }
        }
        return headingNumber(id);
    }

    /** Word 大纲级别 0 到 8 对应一到九级标题，9 是普通正文。 */
    private Integer outline(int value) {
        return value >= 0 && value <= 8 ? value + 1 : null;
    }

    private Integer headingNumber(String name) {
        if (name == null) {
            return null;
        }
        Matcher matcher = HEADING.matcher(name.strip());
        return matcher.matches() ? Integer.valueOf(matcher.group(1)) : null;
    }
}
