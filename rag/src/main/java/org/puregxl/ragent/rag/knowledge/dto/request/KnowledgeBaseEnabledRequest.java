package org.puregxl.ragent.rag.knowledge.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 修改知识库自身的启用状态，不覆盖下属文档各自的启用设置。
 */
@Data
public class KnowledgeBaseEnabledRequest {

    /**
     * true 表示启用，false 表示禁用。必须明确传入，避免误将缺失值当作禁用。
     */
    @NotNull(message = "启用状态不能为空")
    private Boolean enabled;
}
