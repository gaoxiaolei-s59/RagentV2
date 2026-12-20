package org.puregxl.ragent.rag.knowledge.ingestion.pipeline;

import org.puregxl.ragent.rag.knowledge.ingestion.cleaner.TextCleaner;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentChunk;
import org.puregxl.ragent.rag.knowledge.ingestion.model.DocumentSource;
import org.puregxl.ragent.rag.knowledge.ingestion.model.SplitOptions;
import org.puregxl.ragent.rag.knowledge.ingestion.parser.DocumentParser;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.DocumentSplitter;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * 单份文档从原始文件流到切片列表的编排入口。
 * <ol>
 *     <li>通过 {@link DocumentParser#supports} 选择解析器，提取有序内容块。</li>
 *     <li>按需使用 {@link TextCleaner} 清洗每个内容块的正文。</li>
 *     <li>将全部内容块和文档切片参数交给 {@link DocumentSplitter}。</li>
 * </ol>
 * 文件下载、任务状态、切片入库及向量化由外层业务负责。
 */
public interface DocumentIngestionPipeline {

    /**
     * @param source 原文件信息
     * @param input 原始文件流，由调用方打开并在处理结束后关闭
     * @param options 文档上传时确定的切片参数
     * @return 当前文档的有序切片
     * @throws IOException 文件读取或解析失败
     */
    List<DocumentChunk> execute(DocumentSource source, InputStream input, SplitOptions options) throws IOException;
}
