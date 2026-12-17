package org.puregxl.ragent.rag.rag.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.convention.Result;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.web.Results;
import org.puregxl.ragent.rag.rag.core.memory.profile.ProfileCommand;
import org.puregxl.ragent.rag.rag.core.memory.profile.UserProfileService;
import org.puregxl.ragent.rag.rag.dto.request.ProfileValueRequest;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;

/** 仅管理当前登录用户的长期画像，修改不重写历史问答。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/rag/v3/memory/profile")
public class UserProfileController {

    private final UserProfileService profiles;

    @GetMapping
    public Result<Map<String, String>> list() {
        return Results.success(profiles.list(UserContext.getUserId()));
    }

    @PutMapping("/{key}")
    public Result<Void> update(@PathVariable String key, @Valid @RequestBody ProfileValueRequest request) {
        if (!profiles.remember(UserContext.getUserId(), ProfileCommand.change(key, request.getValue()), Instant.now())) {
            throw new ClientException("该字段已有更新，请重新加载后再试");
        }
        return Results.success();
    }

    @DeleteMapping("/{key}")
    public Result<Void> delete(@PathVariable String key) {
        if (!profiles.forget(UserContext.getUserId(), key)) {
            throw new ClientException("该字段已有更新，请重新加载后再试");
        }
        return Results.success();
    }
}
