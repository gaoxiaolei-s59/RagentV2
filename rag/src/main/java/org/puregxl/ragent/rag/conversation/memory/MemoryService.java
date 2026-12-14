package org.puregxl.ragent.rag.conversation.memory;

import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.rag.conversation.ConversationStore.Key;

import java.util.List;

/** 加载当前轮之前的上下文，按发送给模型的顺序返回，当前问题由 Pipeline 追加。 */
public interface MemoryService {
    List<ChatMessage> load(Key key, long currentSequence);
}
