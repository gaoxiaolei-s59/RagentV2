package org.puregxl.ragent.rag.conversation.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 创建会话和重命名共用的标题参数。
 * 创建时可以省略整个请求体，此时使用默认标题“新会话”。
 */
@Data
public class ConversationTitleRequest {

    /** 展示在会话列表中的标题，保存时去除首尾空白。 */
    @NotBlank(message = "会话标题不能为空")
    @Size(max = 128, message = "会话标题最多 128 个字符")
    private String title;
}
