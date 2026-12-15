package org.puregxl.ragent.rag.conversation.model;

import lombok.Value;
import org.puregxl.ragent.framework.exception.ClientException;

/**
 * 在请求线程确定会话归属，供异步生成、记忆加载和结果回写共用。
 * 两个字段均相同才视为同一会话，防止仅凭会话 ID 访问其他用户的数据。
 */
@Value
public class ConversationKey {

    /** 从请求上下文取得的登录用户 ID，不能由前端指定。 */
    String ownerId;

    /** 客户端沿用或服务端首次创建的会话 ID。 */
    String conversationId;

    public ConversationKey(String ownerId, String conversationId) {
        if (conversationId == null || conversationId.isBlank() || conversationId.length() > 128) {
            throw new ClientException("会话 ID 不能为空且最多 128 个字符");
        }
        this.ownerId = ownerId;
        this.conversationId = conversationId;
    }
}
