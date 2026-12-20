package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class ExcelDocumentParser implements DocumentParser {
    @Override
    public boolean supports(DocumentSource source) {
        return List.of("xls", "xlsx").contains(source.getFileExtension());
    }

    @Override
    public List<DocumentSection> parse(DocumentSource source, InputStream input) throws IOException {
        SectionCollector sections = new SectionCollector();
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        // 只读工作簿缓存的公式结果，不执行公式或解析外部引用。
        formatter.setUseCachedValuesForFormulaCells(true);
        try (Workbook book = WorkbookFactory.create(input)) {
            for (Sheet sheet : book) {
                TableRows rows = new TableRows(sections, sheet.getSheetName());
                for (Row row : sheet) {
                    if (row.getLastCellNum() > 1024) {
                        throw new ClientException("工作表列数超过 1024，请拆分后重试");
                    }
                    ArrayList<String> cells = new ArrayList<>();
                    for (int i = 0; i < row.getLastCellNum(); i++) {
                        cells.add(formatter.formatCellValue(row.getCell(i)));
                    }
                    rows.add(row.getRowNum() + 1, cells);
                }
            }
        }
        return sections.result();
    }
}
