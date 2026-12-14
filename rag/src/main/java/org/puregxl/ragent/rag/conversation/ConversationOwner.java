package org.puregxl.ragent.rag.conversation;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 在请求线程读取身份，异步生成和停止操作共享同一归属规则。 */
@Component
@RequiredArgsConstructor
public class ConversationOwner {
    private final HttpServletRequest request;

    public String current() {
        Object loginId = StpUtil.getLoginIdDefaultNull();
        return loginId == null ? "session:" + request.getSession().getId() : "user:" + loginId;
    }
}
