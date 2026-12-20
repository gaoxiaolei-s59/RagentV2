package org.puregxl.ragent.rag.knowledge;

import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.knowledge.ingestion.model.*;
import org.puregxl.ragent.rag.knowledge.ingestion.pipeline.DefaultDocumentIngestionPipeline;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

class DocumentIngestionTest {
    private static final AnnotationConfigApplicationContext CONTEXT =
            new AnnotationConfigApplicationContext("org.puregxl.ragent.rag.knowledge.ingestion");
    private final DefaultDocumentIngestionPipeline pipeline = CONTEXT.getBean(DefaultDocumentIngestionPipeline.class);

    @AfterAll
    static void closeContext() {
        CONTEXT.close();
    }

    private List<DocumentChunk> parse(String extension, byte[] bytes, SplitStrategy strategy, int size, int overlap)
            throws IOException {
        return pipeline.execute(DocumentSource.builder().fileExtension(extension).build(),
                new ByteArrayInputStream(bytes), SplitOptions.builder().strategy(strategy)
                        .chunkSize(size).chunkOverlap(overlap).build());
    }

    @Test
    void defaultsToAutoAndKeepsManualStrategies() {
        for (String extension : List.of("txt", "md", "pdf", "doc", "docx", "ppt", "pptx", "csv", "xls", "xlsx")) {
            assertThat(SplitStrategy.resolve(extension, null).name()).isEqualTo("AUTO");
            assertThat(SplitStrategy.resolve(extension, SplitStrategy.FIXED_SIZE)).isEqualTo(SplitStrategy.FIXED_SIZE);
        }
    }

    @Test
    void autoKeepsFullMarkdownPathsWithoutEmptyParentChunks() throws Exception {
        String markdown = "# Redis\n## 类型\n### String\nA\n### Hash\nB\n## 持久化\n### RDB\nC\n"
                + "```\n# 代码\n```\n### RDB\nD";
        List<DocumentChunk> chunks = parse("md", markdown.getBytes(StandardCharsets.UTF_8), null, 80, 4);
        assertThat(chunks).extracting(DocumentChunk::getHeading).containsExactly(
                "Redis > 类型 > String", "Redis > 类型 > Hash", "Redis > 持久化 > RDB", "Redis > 持久化 > RDB");
        assertThat(chunks.get(2).getContent()).contains("C", "# 代码").doesNotContain("\nD");
        assertThat(chunks.get(3).getContent()).endsWith("D");
    }

    @Test
    void autoKeepsHeadingOnEveryPartWithoutSplittingOffTheTitle() throws Exception {
        byte[] bytes = "# 章\n## 节\nabcdefghij".getBytes(StandardCharsets.UTF_8);
        List<DocumentChunk> parts = parse("md", bytes, SplitStrategy.AUTO, 6, 2);
        assertThat(parts).extracting(DocumentChunk::getHeading).containsExactly("章 > 节", "章 > 节");
        assertThat(parts).extracting(DocumentChunk::getContent).containsExactly("abcdef", "efghij");
    }

    @Test
    void recursiveOverlapDoesNotLoseTextAcrossLevels() throws Exception {
        String input = "abc😀def。甲乙丙丁！\n\nhello world.\n第二段正文abcdefghij";
        for (int overlap = 0; overlap < 9; overlap++) {
            List<DocumentChunk> parts = parse("txt", input.getBytes(StandardCharsets.UTF_8),
                    SplitStrategy.AUTO, 9, overlap);
            StringBuilder joined = new StringBuilder();
            for (DocumentChunk part : parts) {
                String text = part.getContent();
                assertThat(text.codePointCount(0, text.length())).isLessThanOrEqualTo(9);
                int repeated = Math.min(overlap, joined.codePointCount(0, joined.length()));
                String prefix = joined.substring(joined.offsetByCodePoints(joined.length(), -repeated));
                assertThat(text).startsWith(prefix);
                joined.append(text.substring(prefix.length()));
            }
            assertThat(joined.toString()).isEqualTo(input);
        }
    }

    @Test
    void autoReadsWordHeadingStylesAndOutlineLevels() throws Exception {
        try (XWPFDocument word = new XWPFDocument()) {
            XWPFParagraph root = word.createParagraph();
            root.setStyle("Heading1");
            root.createRun().setText("产品");
            XWPFParagraph child = word.createParagraph();
            child.setStyle("标题 2");
            child.createRun().setText("规格");
            word.createTable(1, 1).getRow(0).getCell(0).setText("重量");
            XWPFParagraph sibling = word.createParagraph();
            sibling.getCTP().addNewPPr().addNewOutlineLvl().setVal(java.math.BigInteger.ONE);
            sibling.createRun().setText("价格");
            word.createParagraph().createRun().setText("报价");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            word.write(bytes);
            List<DocumentChunk> chunks = parse("docx", bytes.toByteArray(), null, 80, 4);
            assertThat(chunks).extracting(DocumentChunk::getHeading).containsExactly("产品 > 规格", "产品 > 价格");
            assertThat(chunks.get(0).getContent()).contains("重量").doesNotContain("报价");
            assertThat(chunks.get(1).getContent()).contains("报价");
        }
    }

    @Test
    void recursiveSplitKeepsShortParagraphThenDescendsIntoLongSentenceAndWords() throws Exception {
        byte[] data = "甲\n\n你好世界。abc defghijkl".getBytes(StandardCharsets.UTF_8);
        List<DocumentChunk> chunks = parse("txt", data, SplitStrategy.RECURSIVE, 8, 0);
        assertThat(chunks).extracting(DocumentChunk::getContent)
                .containsExactly("甲\n\n", "你好世界。", "abc ", "defghijk", "l");
        assertThat(parse("txt", data, null, 8, 0)).extracting(DocumentChunk::getContent)
                .containsExactlyElementsOf(chunks.stream().map(DocumentChunk::getContent).toList());
        assertThat(parse("txt", data, SplitStrategy.FIXED_SIZE, 8, 0).get(0).getContent()).isEqualTo("甲\n\n你好世界。");
    }

    @Test
    void autoPacksWholeRowsButManualTextModesPreserveIndividualRows() throws Exception {
        byte[] data = "名称\n甲\n乙\n1234567890😀".getBytes(StandardCharsets.UTF_8);
        List<DocumentChunk> chunks = parse("csv", data, null, 10, 2);
        assertThat(chunks).extracting(DocumentChunk::getContent)
                .containsExactly("名称：甲\n\n名称：乙", "名称：1234567", "67890😀");
        assertThat(chunks.get(0).getMetadata()).containsEntry("startRow", 2).containsEntry("endRow", 3);
        assertThat(chunks.get(2).getMetadata()).containsEntry("startRow", 4).containsEntry("endRow", 4);
        for (SplitStrategy strategy : List.of(SplitStrategy.FIXED_SIZE, SplitStrategy.RECURSIVE)) {
            assertThat(parse("csv", data, strategy, 80, 2)).hasSize(3);
        }
    }

    @Test
    void autoSplitsLongSlidesWithinOriginalPageOnly() throws Exception {
        try (XMLSlideShow slides = new XMLSlideShow()) {
            slides.createSlide().createTextBox().setText("abcdefghijk");
            slides.createSlide().createTextBox().setText("second");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            slides.write(bytes);
            List<DocumentChunk> chunks = parse("pptx", bytes.toByteArray(), null, 6, 1);
            assertThat(chunks).extracting(DocumentChunk::getStartPage).containsExactly(1, 1, 2);
            assertThat(chunks).extracting(DocumentChunk::getContent).containsExactly("abcdef", "fghijk", "second");
        }
    }

    @Test
    void splitsByCodePointAndKeepsExactOverlap() throws Exception {
        List<DocumentChunk> result = parse("txt", "你好😀abcdef".getBytes(StandardCharsets.UTF_8),
                SplitStrategy.FIXED_SIZE, 4, 1);
        assertThat(result).extracting(DocumentChunk::getContent).containsExactly("你好😀a", "abcd", "def");
        assertThat(result).extracting(DocumentChunk::getChunkNo).containsExactly(1, 2, 3);
    }

    @Test
    void markdownKeepsHeadingAndDoesNotCrossChapters() throws Exception {
        List<DocumentChunk> result = parse("md", "# 第一章\n\n正文一\n\n## 第二章\n正文二".getBytes(StandardCharsets.UTF_8),
                SplitStrategy.RECURSIVE, 800, 100);
        assertThat(result).extracting(DocumentChunk::getHeading).containsExactly("第一章", "第二章");
        assertThat(result.get(0).getContent()).contains("正文一").doesNotContain("正文二");
    }

    @Test
    void csvPreservesQuotedRowsAndHeaders() throws Exception {
        List<DocumentChunk> result = parse("csv",
                "姓名,备注\n张三,\"甲,乙\"\n李四,\"第一行\n第二行\"".getBytes(StandardCharsets.UTF_8),
                null, 24, 0);
        assertThat(result).hasSize(2);
        assertThat(result.get(0).getContent()).contains("姓名", "备注", "甲,乙");
        assertThat(result.get(1).getContent()).contains("姓名", "李四", "第二行");
        assertThat(result.get(1).getMetadata()).containsEntry("startRow", 3);
    }

    @Test
    void autoSplitsPdfWithinPageByParagraphAndKeepsPageNumbers() throws Exception {
        try (PDDocument pdf = new PDDocument()) {
            for (String label : List.of("First", "Next")) {
                PDPage page = new PDPage();
                pdf.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(pdf, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 14);
                    content.newLineAtOffset(60, 720);
                    content.showText(label);
                    content.newLineAtOffset(0, -80);
                    content.showText("Paragraph");
                    content.endText();
                }
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            pdf.save(bytes);
            List<DocumentChunk> chunks = parse("pdf", bytes.toByteArray(), SplitStrategy.AUTO, 10, 0);
            assertThat(chunks).extracting(DocumentChunk::getStartPage).containsExactly(1, 1, 2, 2);
            assertThat(chunks).extracting(DocumentChunk::getContent)
                    .containsExactly("First\n\n", "Paragraph", "Next\n\n", "Paragraph");
        }
    }

    @Test
    void extractsPdfWithOriginalPageNumberAndRejectsScans() throws Exception {
        try (PDDocument pdf = new PDDocument()) {
            pdf.addPage(new PDPage());
            ByteArrayOutputStream scan = new ByteArrayOutputStream();
            pdf.save(scan);
            assertThatThrownBy(() -> parse("pdf", scan.toByteArray(), null, 800, 100))
                    .isInstanceOf(ClientException.class).hasMessageContaining("OCR");
            PDPage page = new PDPage();
            pdf.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(pdf, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 14);
                content.newLineAtOffset(60, 720);
                content.showText("Second page");
                content.endText();
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            pdf.save(bytes);
            List<DocumentChunk> result = parse("pdf", bytes.toByteArray(), null, 800, 100);
            assertThat(result).extracting(DocumentChunk::getContent).containsExactly("Second page");
            assertThat(result.get(0).getStartPage()).isEqualTo(2);
        }
    }

    @Test
    void extractsBothExcelFormatsWithoutMixingSheets() throws Exception {
        for (String format : List.of("xlsx", "xls")) {
            try (Workbook book = format.equals("xlsx") ? new XSSFWorkbook() : new HSSFWorkbook()) {
                for (String name : List.of("开发", "销售")) {
                    Sheet sheet = book.createSheet(name);
                    sheet.createRow(0).createCell(0).setCellValue("部门");
                    sheet.createRow(2).createCell(0).setCellValue(name);
                }
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                book.write(bytes);
                List<DocumentChunk> result = parse(format, bytes.toByteArray(), null, 800, 100);
                assertThat(result).extracting(DocumentChunk::getContent).containsExactly("部门：开发", "部门：销售");
                assertThat(result.get(0).getMetadata()).containsEntry("sheet", "开发").containsEntry("startRow", 3);
            }
        }
    }

    @Test
    void readsSlideTextInBothPowerPointFormats() throws Exception {
        try (XMLSlideShow slides = new XMLSlideShow(); HSLFSlideShow legacy = new HSLFSlideShow()) {
            ByteArrayOutputStream modern = new ByteArrayOutputStream();
            slides.createSlide().createTextBox().setText("slide one");
            slides.write(modern);
            assertThat(parse("pptx", modern.toByteArray(), null, 800, 100).get(0).getContent()).contains("slide one");
            ByteArrayOutputStream binary = new ByteArrayOutputStream();
            legacy.createSlide().createTextBox().setText("first");
            legacy.write(binary);
            assertThat(parse("ppt", binary.toByteArray(), null, 800, 100).get(0).getContent()).contains("first");
        }
    }

    @Test
    void extractsWordParagraphsAndTablesInOrder() throws Exception {
        try (XWPFDocument word = new XWPFDocument()) {
            word.createParagraph().createRun().setText("合同");
            word.createTable(1, 1).getRow(0).getCell(0).setText("总金额");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            word.write(out);
            List<DocumentChunk> result = parse("docx", out.toByteArray(), null, 800, 100);
            assertThat(result.get(0).getContent()).containsSubsequence("合同", "总金额");
        }
    }

    @Test
    void recursiveSplitRespectsSentenceBoundaryAndLimitsExtremeOverlap() throws Exception {
        List<DocumentChunk> parts = parse("txt", "你好世界。后续文字足够长".getBytes(StandardCharsets.UTF_8),
                SplitStrategy.RECURSIVE, 8, 1);
        assertThat(parts.get(0).getContent()).isEqualTo("你好世界。");
        assertThat(parts.get(1).getContent()).startsWith("。后续");
        assertThatThrownBy(() -> parse("txt", "a".repeat(10100).getBytes(StandardCharsets.UTF_8),
                SplitStrategy.FIXED_SIZE, 10, 9)).isInstanceOf(ClientException.class).hasMessageContaining("10000");
    }

    @Test
    void keepsRawTextWhenCleaningIsDisabled() throws Exception {
        byte[] data = "first  \r\n\n\nsecond".getBytes(StandardCharsets.UTF_8);
        DocumentSource source = DocumentSource.builder().fileExtension("txt").build();
        SplitOptions options = SplitOptions.builder().chunkSize(80).cleanText(false).build();
        List<DocumentChunk> raw = pipeline.execute(source, new ByteArrayInputStream(data), options);
        assertThat(raw.get(0).getContent()).isEqualTo(new String(data, StandardCharsets.UTF_8));
        List<DocumentChunk> cleaned = pipeline.execute(source, new ByteArrayInputStream(data),
                options.toBuilder().cleanText(true).build());
        assertThat(cleaned.get(0).getContent()).isEqualTo("first\n\nsecond");
    }

    @Test
    void rejectsInvalidInput() {
        assertThatThrownBy(() -> parse("txt", new byte[0], null, 8, 0)).isInstanceOf(ClientException.class);
        assertThatThrownBy(() -> parse("txt", new byte[]{65}, null, 8, 8)).isInstanceOf(ClientException.class);
        assertThatThrownBy(() -> parse("exe", new byte[]{65}, null, 8, 0)).isInstanceOf(ClientException.class);
        assertThatThrownBy(() -> parse("txt", new byte[]{65}, SplitStrategy.TABLE, 8, 0)).isInstanceOf(ClientException.class);
    }
}
