package com.airag.controller.request;

/**
 * 登录请求体。
 *
 * @author Copilot
 * @since 2026-07-01
 */
public class LoginRequest {

    private String username;
    private String password;

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
}
