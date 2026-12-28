package org.puregxl.ragent.rag.conversation;

import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.conversation.dto.request.ConversationPageRequest;
import org.puregxl.ragent.rag.conversation.dto.response.ChatTurnResponse;
import org.puregxl.ragent.rag.conversation.dto.response.ConversationPageResponse;
import org.puregxl.ragent.rag.conversation.dto.response.ConversationResponse;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.model.ChatCitation;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;

import java.util.List;

/**
 * 存储以完整问答轮次为单位，避免并发时把不同请求的问答配在一起。
 * PostgreSQL 按登录用户隔离会话和历史记录。
 */
public interface ConversationStore {

    /** 显式创建空会话，用于用户在首次提问前指定标题。 */
    void create(ConversationKey key, String title);

    /** 只查询指定所有者的会话，按更新时间倒序、会话 ID 升序分页。 */
    ConversationPageResponse<ConversationResponse> list(String ownerId, ConversationPageRequest paging);

    /** 更新标题及会话的最近更新时间。 */
    void rename(ConversationKey key, String title);

    /** 删除会话和全部轮次，后续到达的模型回调不能重建已删除的记录。 */
    void delete(ConversationKey key);

    /** 查询会话的全部生成状态，按轮次序号从新到旧分页。 */
    ConversationPageResponse<ChatTurnResponse> history(ConversationKey key, ConversationPageRequest paging);

    /**
     * 首次提问自动建会话，为当前问题保存一条生成中的记录。
     *
     * @param key 当前用户及会话标识
     * @param taskId 生成任务 ID，用于停止生成及回写回答
     * @param traceId 本轮链路追踪 ID
     * @param question 用户提交的原始问题
     * @return 会话内单调递增的轮次序号
     */
    long begin(ConversationKey key, String taskId, String traceId, String question);

    /**
     * 仅更新仍在生成中的匹配任务，重复或迟到的回调不会覆盖已保存的终态。
     *
     * @param key 发起提问时确定的会话归属
     * @param taskId 要结束的生成任务 ID
     * @param answer 已收到的回答正文，不含思考过程
     * @param status 本轮最终状态
     * @return 只有首次成功写入终态时返回 true，删除或迟到的任务不能更新记忆
     */
    boolean finish(ConversationKey key, String taskId, String answer, ChatTurnStatus status);

    /** 知识库问答结束时，使用同一轮次的条件更新原子写入答案与引用。 */
    boolean finish(ConversationKey key, String taskId, String answer, ChatTurnStatus status,
                   Long knowledgeBaseId, List<ChatCitation> citations);

    /**
     * 为短期记忆查询已完成且有回答正文的轮次，最新的在前。
     *
     * @param key 当前用户及会话标识
     * @param before 当前轮次序号，查询结果不包含本轮及之后的提问
     * @param limit 最多返回的历史轮数
     * @return 满足记忆条件的问答记录
     */
    List<ChatTurnResponse> recent(ConversationKey key, long before, int limit);

    /** 会话不存在和归属不匹配时返回相同错误，避免泄露其他用户的会话信息。 */
    static ClientException unavailable() {
        return new ClientException("会话不存在或无权访问");
    }

    /** 自动建会话时取首个问题的前 32 个 Unicode 码点，避免截断表情字符。 */
    static String initialTitle(String question) {
        String title = question.strip();
        return title.substring(0, title.offsetByCodePoints(0, Math.min(32, title.codePointCount(0, title.length()))));
    }
}
