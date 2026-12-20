package com.airag.controller.request;

/** 个人资料更新请求：仅允许修改展示名与邮箱，手机号暂不开放在线修改。 */
public class UpdateProfileRequest {

    /** 显示名称 */
    private String displayName;

    /** 邮箱（唯一，作为对外身份锚点） */
    private String email;

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
}
