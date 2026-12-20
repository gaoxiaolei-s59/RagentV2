package org.puregxl.ragent.rag.knowledge.ingestion.splitter.structure;

import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.text.TextSplitterRegistry;

import java.util.List;
import java.util.TreeMap;

/** Markdown 与 Word 共用标题层级规则，标题级别由各自的解析器提供。 */
abstract class HeadingDocumentSplitter extends AbstractDocumentSplitter {
    HeadingDocumentSplitter(TextSplitterRegistry algorithms) {
        super(algorithms);
    }

    @Override
    void collect(List<DocumentSection> sections, ChunkCollector output) {
        boolean auto = output.getOptions().getStrategy() == SplitStrategy.AUTO;
        TreeMap<Integer, String> path = new TreeMap<>();
        for (int start = 0; start < sections.size(); ) {
            DocumentSection first = sections.get(start);
            Integer level = first.getHeadingLevel();
            if (level != null) {
                // 新标题替换同级与所有下级，允许从一级直接跳到三级。
                path.tailMap(level).clear();
                path.put(level, first.getContent().strip());
            }
            int end = start + 1;
            while (end < sections.size() && sections.get(end).getHeadingLevel() == null) {
                end++;
            }
            // 紧接子标题的空父章节只贡献路径。无正文的叶子标题仍可独立检索。
            boolean parentOnly = auto && level != null && end == start + 1 && end < sections.size()
                    && sections.get(end).getHeadingLevel() > level;
            if (!parentOnly) {
                String heading = null;
                if (!path.isEmpty()) {
                    heading = auto ? String.join(" > ", path.values()) : path.lastEntry().getValue();
                }
                // AUTO 的每个子块都携带完整 heading，正文无需再切一次标题。
                int body = auto && level != null && end > start + 1 ? start + 1 : start;
                StringBuilder content = new StringBuilder(sections.get(body).getContent());
                for (int index = body + 1; index < end; index++) {
                    content.append("\n\n").append(sections.get(index).getContent());
                }
                output.split(first.toBuilder().heading(heading).content(content.toString()).build());
            }
            start = end;
        }
    }
}
