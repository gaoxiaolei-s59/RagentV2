package org.puregxl.ragent.rag.knowledge.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 文档自身启用状态，不覆盖切片各自的启用设置。
 */
@Data
public class KnowledgeDocumentEnabledRequest {
    /**
     * 必须明确指定 true 或 false。
     */
    @NotNull(message = "启用状态不能为空")
    private Boolean enabled;
}
