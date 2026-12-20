package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;

import java.util.List;
import java.util.StringJoiner;

/** 每个工作表独立识别首个非空表头，将列名与单元格一起写入每条记录。 */
@RequiredArgsConstructor
final class TableRows {
    private final SectionCollector sections;
    private final String sheet;
    private List<String> headers;

    void add(int number, List<String> values) {
        if (values.size() > 1024) {
            throw new ClientException("表格列数超过 1024");
        }
        if (values.stream().allMatch(String::isBlank)) {
            return;
        }
        if (headers == null) {
            headers = values;
            return;
        }
        StringJoiner text = new StringJoiner("\n");
        for (int i = 0; i < values.size(); i++) {
            if (!values.get(i).isBlank()) {
                String name = i < headers.size() && !headers.get(i).isBlank() ? headers.get(i) : "列" + (i + 1);
                text.add(name + "：" + values.get(i));
            }
        }
        sections.add(DocumentSection.builder().sheetName(sheet).rowNumber(number)
                .content(text.toString()).build());
    }
}
