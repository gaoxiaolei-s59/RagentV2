package org.puregxl.ragent.rag.rag.core.memory;

import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;

import java.time.Instant;
import java.util.List;

/**
 * 加载当前轮之前的上下文，按发送给模型的顺序返回，当前问题由 Pipeline 追加。
 */
public interface MemoryService {

    /** 只反馈本轮用户明确发出的记忆请求，不在 SSE 中回传画像原文。 */
    enum ProfileUpdate {
        NONE, SAVED, NOT_SAVED
    }

    /**
     * @param key 当前用户与会话标识
     * @param currentSequence 本轮问题的序号，避免把当前问题重复放入历史消息
     * @return 按提问时间从早到晚排列的历史消息，无可用记忆时返回空列表
     */
    List<ChatMessage> load(ConversationKey key, long currentSequence);

    /** 完整正文提交后处理显式画像指令，并在独立线程中推进会话摘要。 */
    ProfileUpdate onTurnCompleted(ConversationKey key, String question, Instant requestedAt);
}
