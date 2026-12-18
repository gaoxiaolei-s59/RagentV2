package org.puregxl.ragent.rag.rag.core.memory;

import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;

import java.util.List;

/**
 * 加载当前轮之前的上下文，按发送给模型的顺序返回，当前问题由 Pipeline 追加。
 */
public interface MemoryService {

    /**
     * @param key 当前用户与会话标识
     * @param currentSequence 本轮问题的序号，避免把当前问题重复放入历史消息
     * @return 按提问时间从早到晚排列的历史消息，无可用记忆时返回空列表
     */
    List<ChatMessage> load(ConversationKey key, long currentSequence);

    /** 非空回答成功保存后，异步检查当前会话是否需要更新摘要。 */
    void onTurnCompleted(ConversationKey key);
}
