package com.airag.domain.team.dto;

/** 转让团队所有权命令（仅 OWNER，需显式确认）。 */
public class TransferOwnerCommand {

    /** 新拥有者的 userId，必须是团队在册成员。 */
    private Long newOwnerId;

    /** 二次确认标记，必须为 true 才执行，防误操作。 */
    private Boolean confirm;

    public Long getNewOwnerId() { return newOwnerId; }
    public void setNewOwnerId(Long newOwnerId) { this.newOwnerId = newOwnerId; }
    public Boolean getConfirm() { return confirm; }
    public void setConfirm(Boolean confirm) { this.confirm = confirm; }
}
