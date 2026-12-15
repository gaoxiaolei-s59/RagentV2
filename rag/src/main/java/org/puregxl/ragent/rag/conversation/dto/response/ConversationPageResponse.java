package org.puregxl.ragent.rag.conversation.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Value;

import java.util.List;

/**
 * 会话列表和历史问答的分页结果。
 *
 * @param <T> 列表中的一条会话信息或一轮问答
 */
@Value
@Builder
@AllArgsConstructor
public class ConversationPageResponse<T> {

    /** 当前页码，从 1 开始。 */
    int pageNum;

    /** 请求的每页条数，最后一页的实际记录数可能更少。 */
    int pageSize;

    /** 当前用户可见的会话总数，或指定会话的问答轮次总数。 */
    long total;

    /** 当前页的记录，最新的会话或问答排在前面。 */
    List<T> records;
}
