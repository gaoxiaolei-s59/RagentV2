package org.puregxl.ragent.rag.knowledge.ingestion.model;

import lombok.Builder;
import lombok.Getter;

/**
 * 按原文阅读顺序提取的内容块，例如 PDF 的一页或 Markdown 的一个章节。
 * 内容块保留来源信息，后续切片可以拆分一个块，也可以合并相邻块。
 */
@Getter
@Builder(toBuilder = true)
public class DocumentSection {

    /** 内容块正文。 */
    private final String content;

    /** 原文页码，从 1 开始。没有固定分页的文档可为空。 */
    private final Integer pageNumber;

    /** 幻灯片标题或结构切块时生成的章节路径，无法提取时为空。 */
    private final String heading;

    /** 仅标题段落有级别，1 为最高级。正文和表格留空，由切块器关联上下文。 */
    private final Integer headingLevel;

    /** 表格记录位置，行号从 1 开始。普通段落不设置这两个字段。 */
    private final String sheetName;
    private final Integer rowNumber;
}
