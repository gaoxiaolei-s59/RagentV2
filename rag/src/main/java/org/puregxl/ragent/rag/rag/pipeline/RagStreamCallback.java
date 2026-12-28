package org.puregxl.ragent.rag.rag.pipeline;

import org.puregxl.ragent.infra.chat.StreamCallback;
import org.puregxl.ragent.rag.conversation.model.ChatCitation;

import java.util.List;

/** 在模型输出之前登记本轮可引用的来源。模型客户端仍然只依赖通用 StreamCallback。 */
public interface RagStreamCallback extends StreamCallback {
    void onRetrieval(int hitCount, long elapsedMs, List<ChatCitation> sources);

    boolean isFinished();
}
