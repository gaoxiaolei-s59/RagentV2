package org.puregxl.ragent.framework.retrieval.model;

import lombok.Data;

import java.util.Map;

/** 一条可引用的正式切片。雪花 ID 用字符串传输，避免前端丢失精度。 */
@Data
public class KnowledgeHit {
    private String knowledgeBaseId;
    private String documentId;
    private String documentName;

    /** 本次命中的发布版本，历史切片可能没有批次。 */
    private String batchId;
    private String chunkId;

    /** 原文正文和所在的章节路径。 */
    private String content;
    private String heading;

    /** 分页文档保留起止页，表格通过 metadata 保留工作表和行号。 */
    private Integer startPage;
    private Integer endPage;
    private Map<String, Object> metadata;

    /** 混合检索时记录两路原始分数和从 1 开始的名次，未命中的通道为空。 */
    private Double vectorScore;
    private Integer vectorRank;
    private Double keywordScore;
    private Integer keywordRank;

    /** 当前模式的排序分数，分别为余弦相似度、ts_rank 或 RRF 分数。 */
    private Double score;
}
