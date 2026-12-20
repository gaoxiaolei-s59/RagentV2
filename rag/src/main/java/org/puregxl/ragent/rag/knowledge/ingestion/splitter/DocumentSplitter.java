package org.puregxl.ragent.rag.knowledge.ingestion.splitter;

import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentChunk;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.puregxl.ragent.rag.knowledge.ingestion.model.SplitOptions;

import java.util.List;

/** 按原始文件类型确定文档结构边界，与解析器共用文件来源信息。 */
public interface DocumentSplitter {

    boolean supports(DocumentSource source);

    /**
     * 按文档整体切片，跨内容块时保留切片对应的来源范围。
     *
     * @param sections 按阅读顺序排列的内容块
     * @param options 当前文档的切片长度和重叠长度
     * @return 按文档顺序编号的切片
     */
    List<DocumentChunk> split(List<DocumentSection> sections, SplitOptions options);
}
