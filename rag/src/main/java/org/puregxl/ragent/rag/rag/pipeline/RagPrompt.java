package org.puregxl.ragent.rag.rag.pipeline;

import lombok.Value;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.rag.conversation.model.ChatCitation;

import java.util.List;

/**
 * 模型消息与引用编号必须来自同一次预算裁剪。
 */
@Value
public class RagPrompt {
    List<ChatMessage> messages;
    List<ChatCitation> sources;
}
