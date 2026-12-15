package org.puregxl.ragent.framework.context;

import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

/** 当前请求的用户信息，不包含密码和登录凭证。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserInfoDTO {
    /**
     * 用户 ID，对应 t_user.id
     */
    private String userId;

    /** 用户名。 */
    private String userName;

    /**
     * 用户头像地址
     */
    private String avatar;

    /**
     * 角色：admin / user
     */
    private String role;
}
