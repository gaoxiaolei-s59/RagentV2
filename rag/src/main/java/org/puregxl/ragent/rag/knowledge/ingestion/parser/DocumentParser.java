package org.puregxl.ragent.rag.knowledge.ingestion.parser;

import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSection;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** 文档解析策略。不同文件格式可以分别提供实现，统一输出有序的内容块。 */
public interface DocumentParser {

    /** 根据文件描述判断是否支持该格式，选择解析器时不消耗文件流。 */
    boolean supports(DocumentSource source);

    /**
     * 读取原文件，按阅读顺序提取正文及可用的页码、章节标题。
     *
     * @param source 原文件信息
     * @param input 位于文件起始位置的输入流，由调用方负责关闭
     * @return 按原文顺序排列的内容块
     * @throws IOException 文件读取或格式解析失败
     */
    List<DocumentSection> parse(DocumentSource source, InputStream input) throws IOException;
}
