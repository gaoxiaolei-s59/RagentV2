package org.puregxl.ragent.rag.conversation.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Value;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;

import java.time.Instant;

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

    /** 本轮生成状态，用于区分生成中、完成、取消、失败和超时。 */
    ChatTurnStatus status;

    /** 本轮开始生成的时间。 */
    Instant createdAt;
}
