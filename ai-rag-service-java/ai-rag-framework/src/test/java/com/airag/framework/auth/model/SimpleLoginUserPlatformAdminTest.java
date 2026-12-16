package com.airag.framework.auth.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 平台超管标记在登录会话模型中的保留（独立链路，与团队 RBAC 正交）。 */
class SimpleLoginUserPlatformAdminTest {

    @Test
    void platformAdminFlagSurvivesSafeCopy() {
        SimpleLoginUser user = new SimpleLoginUser();
        user.setUserId("1");
        user.setRole("user"); // 数据库用户 role 恒为 user，超管由独立字段决定
        user.setPlatformAdmin(true);

        SimpleLoginUser copy = user.safeCopy();
        assertTrue(copy.isPlatformAdmin());
        assertEquals("user", copy.getRole(), "超管身份不应篡改登录 role，保持与团队 RBAC 正交");
        assertEquals("1", copy.getUserId());
    }

    @Test
    void defaultIsNotPlatformAdmin() {
        SimpleLoginUser user = new SimpleLoginUser();
        assertFalse(user.isPlatformAdmin());
        assertFalse(user.safeCopy().isPlatformAdmin());
    }
}
