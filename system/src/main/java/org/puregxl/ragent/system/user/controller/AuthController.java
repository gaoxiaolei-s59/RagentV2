package org.puregxl.ragent.system.user.controller;

import org.springframework.context.annotation.Profile;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.system.user.dto.request.LoginRequest;
import org.puregxl.ragent.system.user.dto.response.LoginResponse;
import org.puregxl.ragent.system.user.service.AuthService;
import org.puregxl.ragent.framework.convention.Result;
import org.puregxl.ragent.framework.web.Results;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@Profile("pgsql")
public class AuthController {

    private final AuthService authService;

    /**
     * 用户登录接口
     * @param request 用户名和密码
     * @return 登录凭证及用户概要
     */
    @PostMapping("/auth/login")
    public Result<LoginResponse> login(@jakarta.validation.Valid @RequestBody LoginRequest request) {
        return Results.success(authService.login(request));
    }


    /**
     * 用户退出登录。
     * 注销请求头 s-token 对应的登录凭证，保留该用户的历史问答。
     */
    @PostMapping("/auth/logout")
    public Result<Void> logout() {
        authService.logout();
        return Results.success();
    }


}
