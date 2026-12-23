package org.puregxl.ragent.framework.retrieval.model;

import lombok.Value;

import java.util.List;

/** 一次独立检索的结果，包含实际查询文本和检索总耗时。 */
@Value
public class RetrievalResult {
    String query;

    /** 同分时按切片 ID 升序排列，零命中时为空列表。 */
    List<KnowledgeHit> hits;

    /** 从校验请求到读取切片的耗时，单位毫秒。 */
    long elapsedMs;
}
