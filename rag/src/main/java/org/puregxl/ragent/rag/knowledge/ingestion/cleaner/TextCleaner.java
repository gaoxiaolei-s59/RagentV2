package org.puregxl.ragent.rag.knowledge.ingestion.cleaner;

/**
 * 解析与切片之间的可选清洗步骤。
 * 只处理单个内容块的正文，页码、标题和块的顺序由编排层保留。
 */
public interface TextCleaner {

    /** 返回清洗后的正文，供后续切片使用。 */
    String clean(String content);
}
