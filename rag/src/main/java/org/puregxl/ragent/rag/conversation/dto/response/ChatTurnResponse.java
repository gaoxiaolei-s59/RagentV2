package org.puregxl.ragent.rag.conversation.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Value;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.model.ChatCitation;

import java.time.Instant;
import java.util.List;

/**
 * 一轮问答的只读快照。历史列表保留所有状态，短期记忆只选取已完成且有正文的轮次。
 */
@Value
@Builder(toBuilder = true)
@AllArgsConstructor
public class ChatTurnResponse {

    /** 会话内从 1 开始的序号，按提问顺序分配，回答完成顺序不影响该值。 */
    long sequence;

    /** 本轮生成任务 ID，停止生成时传给停止接口。 */
    String taskId;

    /** 本轮链路追踪 ID，用于关联生成日志和排查异常。 */
    String traceId;

    /** 用户本轮提交的问题原文。 */
    String question;

    /** 助手回答正文，不包含思考过程。取消或超时时可能只有部分内容。 */
    String answer;

    /** 雪花 ID 保持为字符串，避免前端丢失精度。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String knowledgeBaseId;

    /** 按首次引用顺序返回，本轮未使用的候选不对外暴露。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    List<ChatCitation> citations;

    /** 本轮生成状态，用于区分生成中、完成、取消、失败和超时。 */
    ChatTurnStatus status;

    /** 本轮开始生成的时间。 */
    Instant createdAt;
}
