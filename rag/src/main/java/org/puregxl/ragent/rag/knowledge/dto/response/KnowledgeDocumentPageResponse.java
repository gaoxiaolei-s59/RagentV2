package org.puregxl.ragent.rag.knowledge.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.List;

/** 文档分页结果，排除逻辑删除记录。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeDocumentPageResponse {
    /** 当前页码。 */
    private long pageNum;
    /** 每页条数。 */
    private long pageSize;
    /** 符合条件的总记录数。 */
    private long total;
    /** 按创建时间、ID 倒序排列的文档。 */
    private List<KnowledgeDocumentResponse> records;
}
