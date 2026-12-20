package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

@Component
public class PdfDocumentParser implements DocumentParser {
    @Override
    public boolean supports(DocumentSource source) {
        return List.of("pdf").contains(source.getFileExtension());
    }

    @Override
    public List<DocumentSection> parse(DocumentSource source, InputStream input) throws IOException {
        SectionCollector sections = new SectionCollector();
        try (RandomAccessReadBuffer data = new RandomAccessReadBuffer(input); PDDocument pdf = Loader.loadPDF(data)) {
            if (pdf.isEncrypted() || !pdf.getCurrentAccessPermission().canExtractContent()) {
                throw new ClientException("无法提取受保护的 PDF，请上传可读取的版本");
            }
            // 一次遍历所有页面。包含空白页时仍保留原文页号。
            PDFTextStripper stripper = new PDFTextStripper() {
                private final java.io.StringWriter pageText = new java.io.StringWriter();

                @Override
                protected void startPage(PDPage page) throws IOException {
                    pageText.getBuffer().setLength(0);
                    output = pageText;
                    super.startPage(page);
                }

                @Override
                protected void endPage(PDPage page) throws IOException {
                    super.endPage(page);
                    sections.add(pageText.toString().strip(), getCurrentPageNo(), null);
                }
            };
            stripper.setSortByPosition(true);
            // PDFBox 根据行间距和缩进识别段落。保留空行供页内递归切块使用。
            stripper.setParagraphEnd("\n");
            stripper.writeText(pdf, java.io.Writer.nullWriter());
            if (sections.result().isEmpty()) {
                throw new ClientException("PDF 未提取到文字，扫描件请先完成 OCR");
            }
        }
        return sections.result();
    }
}
