package org.puregxl.ragent.rag.conversation.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Value;

import java.time.Instant;

/**
 * 会话列表中的一项，包含会话标识、标题和最近更新时间。
 */
@Value
@Builder
@AllArgsConstructor
public class ConversationResponse {

    /** 会话 ID，前端在追问、查询历史、重命名和删除时使用。 */
    String conversationId;

    /** 会话展示标题，直接发起问答时从首个问题中截取。 */
    String title;

    /** 创建、提问或重命名时更新，用于会话列表倒序排列。 */
    Instant updatedAt;
}
