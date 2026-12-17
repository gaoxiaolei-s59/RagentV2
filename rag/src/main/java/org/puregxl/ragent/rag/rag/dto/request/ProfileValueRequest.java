package org.puregxl.ragent.rag.rag.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 当前账号的单个画像字段，字段名由 URL 指定。 */
@Data
public class ProfileValueRequest {
    @NotBlank(message = "画像内容不能为空")
    @Size(max = 160, message = "画像内容最多 160 个字符")
    private String value;
}
