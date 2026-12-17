package org.puregxl.ragent.rag.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.puregxl.ragent.framework.convention.RetrievedChunk;

import java.util.List;

/**
 * 根据用户问题对已召回的文档片段重新排序。
 */
@Data
public class RagRerankRequest {

    /** 用于判断候选片段相关性的查询文本。 */
    @NotBlank(message = "查询文本不能为空")
    private String query;

    /** 待排序的文档片段，保留各片段的文档标识和正文。 */
    @NotNull(message = "候选片段列表不能为空")
    private List<RetrievedChunk> candidates;

    /** 重排后期望保留的片段数量。 */
    private int topN;
}
