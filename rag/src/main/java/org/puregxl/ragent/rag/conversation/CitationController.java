package org.puregxl.ragent.rag.conversation;

import cn.dev33.satoken.exception.NotRoleException;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.convention.Result;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.framework.web.Results;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** 只允许当前管理员打开自己这一轮已登记、且仍然有效的原文。 */
@RestController
@Profile("pgsql")
@RequiredArgsConstructor
public class CitationController {
    private final KnowledgeChunkMapper chunks;

    @GetMapping("/rag/v3/conversations/{id}/messages/{taskId}/citations/{ref}")
    public Result<KnowledgeHit> source(@PathVariable String id, @PathVariable String taskId, @PathVariable int ref) {
        String owner = UserContext.getUserId();
        if (!"admin".equals(UserContext.getUserContext().getRole())) {
            throw new NotRoleException("admin");
        }
        KnowledgeHit source = chunks.findCitation(owner, id, taskId, ref);
        if (source == null) {
            throw new ClientException("引用已失效，资料可能已更新、停用或无权访问");
        }
        return Results.success(source);
    }
}
