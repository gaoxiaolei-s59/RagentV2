package org.puregxl.ragent.rag.conversation;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.convention.Result;
import org.puregxl.ragent.framework.web.Results;
import org.puregxl.ragent.rag.conversation.ConversationStore.Key;
import org.puregxl.ragent.rag.conversation.ConversationStore.Page;
import org.puregxl.ragent.rag.conversation.ConversationStore.Paging;
import org.puregxl.ragent.rag.conversation.ConversationStore.Session;
import org.puregxl.ragent.rag.conversation.ConversationStore.Turn;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/rag/v3/conversations")
@RequiredArgsConstructor
public class ConversationController {
    private final ConversationStore store;
    private final ConversationOwner owner;

    public record Title(@NotBlank(message = "会话标题不能为空")
                        @Size(max = 128, message = "会话标题最多 128 个字符") String title) {}

    @PostMapping
    public Result<String> create(@Valid @RequestBody(required = false) Title request) {
        String id = UUID.randomUUID().toString();
        store.create(new Key(owner.current(), id), request == null ? "新会话" : request.title().strip());
        return Results.success(id);
    }

    @GetMapping
    public Result<Page<Session>> list(@RequestParam(defaultValue = "1") int pageNum,
                                      @RequestParam(defaultValue = "10") int pageSize) {
        return Results.success(store.list(owner.current(), new Paging(pageNum, pageSize)));
    }

    @GetMapping("/{id}/messages")
    public Result<Page<Turn>> history(@PathVariable String id,
                                      @RequestParam(defaultValue = "1") int pageNum,
                                      @RequestParam(defaultValue = "10") int pageSize) {
        return Results.success(store.history(new Key(owner.current(), id), new Paging(pageNum, pageSize)));
    }

    @PutMapping("/{id}")
    public Result<Void> rename(@PathVariable String id, @Valid @RequestBody Title request) {
        store.rename(new Key(owner.current(), id), request.title().strip());
        return Results.success();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable String id) {
        store.delete(new Key(owner.current(), id));
        return Results.success();
    }
}
