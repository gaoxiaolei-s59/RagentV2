package org.puregxl.ragent.rag.knowledge.ingestion.splitter;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.springframework.stereotype.Component;

import java.util.List;

/** 文件格式决定结构边界，用户选定的文本算法在结构内部生效。 */
@Component
@RequiredArgsConstructor
public class DocumentSplitterRegistry {
    private final List<DocumentSplitter> splitters;

    public DocumentSplitter resolve(DocumentSource source) {
        List<DocumentSplitter> matches = splitters.stream().filter(splitter -> splitter.supports(source)).toList();
        if (matches.isEmpty()) {
            throw new ClientException("该文件格式尚未配置切块器");
        }
        if (matches.size() != 1) {
            throw new IllegalStateException("文件格式对应多个切块器 " + source.getFileExtension());
        }
        return matches.get(0);
    }
}
