package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.util.List;

@Component
public class CsvDocumentParser implements DocumentParser {
    @Override
    public boolean supports(DocumentSource source) {
        return List.of("csv").contains(source.getFileExtension());
    }

    @Override
    public List<DocumentSection> parse(DocumentSource source, InputStream input) throws IOException {
        SectionCollector sections = new SectionCollector();
        TableRows rows = new TableRows(sections, null);
        try (CSVParser csv = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(false).get()
                .parse(new StringReader(SectionCollector.text(input)))) {
            for (CSVRecord record : csv) {
                rows.add(Math.toIntExact(record.getRecordNumber()), record.toList());
            }
        }
        return sections.result();
    }
}
