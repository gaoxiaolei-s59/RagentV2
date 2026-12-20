package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 在提取时检查总量，限制单次预览的内存和待入库文本大小。 */
final class SectionCollector {
    static final int MAX_CHARS = 4_000_000;
    private final List<DocumentSection> sections = new ArrayList<>();
    private int characters;

    void add(String content, Integer page, String heading) {
        add(DocumentSection.builder().content(content).pageNumber(page).heading(heading).build());
    }

    void add(DocumentSection section) {
        String content = section.getContent();
        if (content == null || content.isBlank()) {
            return;
        }
        characters += content.length() + (section.getHeading() == null ? 0 : section.getHeading().length());
        if (characters > MAX_CHARS || sections.size() >= 100_000) {
            throw new ClientException("文档正文或内容块过多，请拆分文件后重试");
        }
        if (content.indexOf(0) >= 0) {
            throw new ClientException("正文包含非法空字符，请检查文件编码");
        }
        sections.add(section);
    }

    List<DocumentSection> result() {
        return sections;
    }

    /** 文本文件按 UTF-8 严格解码，兼容 BOM。 */
    static String text(InputStream input) throws IOException {
        InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder());
        StringBuilder result = new StringBuilder();
        char[] buffer = new char[8192];
        int count;
        while ((count = reader.read(buffer)) != -1) {
            if (result.length() + count > MAX_CHARS) {
                throw new ClientException("文本超过 400 万字符，请拆分文件");
            }
            result.append(buffer, 0, count);
        }
        if (!result.isEmpty() && result.charAt(0) == '\uFEFF') {
            result.deleteCharAt(0);
        }
        return result.toString();
    }
}
