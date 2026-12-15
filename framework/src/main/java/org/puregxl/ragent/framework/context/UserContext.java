package org.puregxl.ragent.framework.context;

import org.puregxl.ragent.framework.exception.ClientException;

/**
 * 当前请求线程的登录信息，由登录拦截器设置并在请求结束或转入异步处理时清理。
 * 提交异步任务前应先读取用户 ID，并随任务参数传递。
 */
public final class UserContext {

    private static final ThreadLocal<UserInfoDTO> THREAD_LOCAL = new ThreadLocal<>();

    private UserContext() {
    }

    /** 绑定已通过认证的用户。 */
    public static void setUserContext(UserInfoDTO userContext) {
        THREAD_LOCAL.set(userContext);
    }

    /** 获取当前用户信息。尚未绑定或已清理时返回 null。 */
    public static UserInfoDTO getUserContext() {
        return THREAD_LOCAL.get();
    }

    /**
     * 获取当前登录用户在 t_user 表中的原始 ID。
     *
     * @throws ClientException 当前线程没有登录信息或用户 ID 为空
     */
    public static String getUserId() {
        UserInfoDTO user = getUserContext();
        if (user == null || user.getUserId() == null || user.getUserId().isBlank()) {
            throw new ClientException("用户未登录");
        }
        return user.getUserId();
    }

    /** 释放线程上的用户信息，避免线程池复用时读到上一次请求的身份。 */
    public static void removeUserContext() {
        THREAD_LOCAL.remove();
    }
}
