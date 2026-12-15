package org.puregxl.ragent.rag.conversation;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.convention.Result;
import org.puregxl.ragent.framework.web.Results;
import org.puregxl.ragent.rag.conversation.dto.request.ConversationPageRequest;
import org.puregxl.ragent.rag.conversation.dto.request.ConversationTitleRequest;
import org.puregxl.ragent.rag.conversation.dto.response.ChatTurnResponse;
import org.puregxl.ragent.rag.conversation.dto.response.ConversationPageResponse;
import org.puregxl.ragent.rag.conversation.dto.response.ConversationResponse;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * 管理当前用户的会话和历史问答。所有操作均使用服务端解析的用户身份。
 * 用户也可以直接调用流式问答接口，由首个问题自动创建会话。
 */
@RestController
@RequestMapping("/rag/v3/conversations")
@RequiredArgsConstructor
public class ConversationController {

    private final ConversationStore store;

    /**
     * 创建一个尚无问答记录的会话。
     *
     * @param request 可选标题，省略请求体时使用“新会话”
     * @return 新会话 ID，后续提问通过 conversationId 传入
     */
    @PostMapping
    public Result<String> create(@Valid @RequestBody(required = false) ConversationTitleRequest request) {
        String id = UUID.randomUUID().toString();
        String title = request == null ? "新会话" : request.getTitle().strip();
        store.create(new ConversationKey(UserContext.getUserId(), id), title);
        return Results.success(id);
    }

    /**
     * 分页查询当前用户的会话，按最近更新时间倒序排列。
     *
     * @param request 页码和每页会话数
     * @return 当前页的会话信息及会话总数
     */
    @GetMapping
    public Result<ConversationPageResponse<ConversationResponse>> list(
            @Valid @ModelAttribute ConversationPageRequest request) {
        return Results.success(store.list(UserContext.getUserId(), request));
    }

    /**
     * 按完整问答轮次查询历史，包含未完成的轮次及其生成状态。
     *
     * @param id 当前用户的会话 ID
     * @param request 页码和每页问答轮数
     * @return 按轮次序号倒序排列的历史记录及总轮数
     */
    @GetMapping("/{id}/messages")
    public Result<ConversationPageResponse<ChatTurnResponse>> history(
            @PathVariable String id, @Valid @ModelAttribute ConversationPageRequest request) {
        return Results.success(store.history(new ConversationKey(UserContext.getUserId(), id), request));
    }

    /**
     * 修改会话标题，保留原有问答记录。
     *
     * @param id 当前用户的会话 ID
     * @param request 新标题，不能为空或纯空白
     * @return 操作成功时不返回业务数据
     */
    @PutMapping("/{id}")
    public Result<Void> rename(@PathVariable String id, @Valid @RequestBody ConversationTitleRequest request) {
        store.rename(new ConversationKey(UserContext.getUserId(), id), request.getTitle().strip());
        return Results.success();
    }

    /**
     * 删除会话及全部历史记录。正在生成的任务需单独调用停止接口取消。
     *
     * @param id 当前用户的会话 ID
     * @return 操作成功时不返回业务数据
     */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable String id) {
        store.delete(new ConversationKey(UserContext.getUserId(), id));
        return Results.success();
    }
}
