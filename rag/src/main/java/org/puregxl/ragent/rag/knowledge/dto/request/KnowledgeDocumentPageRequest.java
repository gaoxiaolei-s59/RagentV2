package org.puregxl.ragent.rag.knowledge.dto.request;

import jakarta.validation.constraints.*;
import lombok.Data;
import org.puregxl.ragent.rag.knowledge.enums.DocumentProcessStatus;

/**
 * 文档分页条件，由所属知识库路径限定查询范围。
 */
@Data
public class KnowledgeDocumentPageRequest {
    /**
     * 页码，从 1 开始。
     */
    @NotNull
    @Min(value = 1, message = "页码必须大于0")
    private Integer pageNum = 1;

    /**
     * 每页最多 100 条。
     */
    @NotNull
    @Min(value = 1, message = "每页条数必须大于0")
    @Max(value = 100, message = "每页最多100条")
    private Integer pageSize = 10;

    /**
     * 可选展示名称关键词。
     */
    @Size(max = 255, message = "查询名称不能超过255个字符")
    private String name;

    /**
     * 可选文档自身启用状态。
     */
    private Boolean enabled;

    /**
     * 可选解析状态，例如 PENDING、PROCESSING、READY、FAILED。
     */
    private DocumentProcessStatus processStatus;
}
