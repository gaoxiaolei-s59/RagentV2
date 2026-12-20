package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.springframework.stereotype.Component;

import java.util.List;

/** 每种上传格式只能命中一个解析器。 */
@Component
@RequiredArgsConstructor
public class DocumentParserRegistry {
    private final List<DocumentParser> parsers;

    public DocumentParser resolve(DocumentSource source) {
        List<DocumentParser> matches = parsers.stream().filter(parser -> parser.supports(source)).toList();
        if (matches.isEmpty()) {
            throw new ClientException("暂不支持该文件格式");
        }
        if (matches.size() != 1) {
            throw new IllegalStateException("文件格式对应多个解析器");
        }
        return matches.get(0);
    }
}
