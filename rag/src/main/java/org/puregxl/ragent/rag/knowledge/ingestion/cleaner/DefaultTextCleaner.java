package org.puregxl.ragent.rag.knowledge.ingestion.cleaner;

import org.springframework.stereotype.Component;

import java.util.Iterator;

/** 保留缩进和段落边界，只清理换行、行尾空白和过多空行。 */
@Component
public class DefaultTextCleaner implements TextCleaner {
    @Override
    public String clean(String content) {
        StringBuilder text = new StringBuilder(content.length());
        boolean blank = false;
        for (Iterator<String> lines = content.lines().iterator(); lines.hasNext();) {
            String line = lines.next().stripTrailing();
            if (line.isEmpty()) {
                blank = true;
                continue;
            }
            if (!text.isEmpty()) {
                text.append(blank ? "\n\n" : "\n");
            }
            text.append(line);
            blank = false;
        }
        return text.toString();
    }
}
