package org.puregxl.ragent.rag.conversation.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 会话列表和历史问答共用的分页查询参数，由 GET 请求的查询字符串绑定。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ConversationPageRequest {

    /** 页码从 1 开始，首页展示最近更新的会话或最新的问答。 */
    @NotNull(message = "页码不能为空")
    @Min(value = 1, message = "页码必须大于 0")
    private Integer pageNum = 1;

    /** 每页默认 10 条，查询历史时一条代表一轮问答。 */
    @NotNull(message = "每页条数不能为空")
    @Min(value = 1, message = "每页条数必须大于 0")
    @Max(value = 100, message = "每页最多 100 条")
    private Integer pageSize = 10;
}
