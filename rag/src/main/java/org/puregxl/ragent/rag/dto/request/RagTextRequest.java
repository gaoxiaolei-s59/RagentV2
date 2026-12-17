package org.puregxl.ragent.rag.dto.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 基础问答、文本向量化和 Token 计数接口共用的请求参数。
 */
@Data
public class RagTextRequest {

    /** 待处理的原始文本，问答接口将其作为用户问题。 */
    @NotBlank(message = "文本不能为空")
    private String text;
}
