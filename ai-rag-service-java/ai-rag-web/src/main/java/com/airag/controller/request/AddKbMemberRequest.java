package com.airag.controller.request;

import jakarta.validation.constraints.NotNull;

public class AddKbMemberRequest {

    @NotNull(message = "userId must not be null")
    private Long userId;

    private String memberRole;

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getMemberRole() { return memberRole; }
    public void setMemberRole(String memberRole) { this.memberRole = memberRole; }
}
