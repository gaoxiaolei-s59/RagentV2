package org.puregxl.ragent.rag.knowledge.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改文档展示名称，不替换原文件或改动解析参数。
 */
@Data
public class KnowledgeDocumentUpdateRequest {
    /**
     * 必填展示名称，保存时去除首尾空白。
     */
    @NotBlank(message = "文档名称不能为空")
    @Size(max = 255, message = "文档名称不能超过255个字符")
    private String name;
}
