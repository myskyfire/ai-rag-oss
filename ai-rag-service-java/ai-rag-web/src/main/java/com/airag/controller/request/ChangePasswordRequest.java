package com.airag.controller.request;

/** 修改密码请求：必须校验原密码，避免会话被劫持后直接改密。 */
public class ChangePasswordRequest {

    /** 原密码明文 */
    private String oldPassword;

    /** 新密码明文 */
    private String newPassword;

    public String getOldPassword() { return oldPassword; }
    public void setOldPassword(String oldPassword) { this.oldPassword = oldPassword; }
    public String getNewPassword() { return newPassword; }
    public void setNewPassword(String newPassword) { this.newPassword = newPassword; }
}
