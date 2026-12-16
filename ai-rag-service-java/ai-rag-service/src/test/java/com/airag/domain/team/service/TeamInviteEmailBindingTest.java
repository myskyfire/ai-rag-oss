package com.airag.domain.team.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 邀请码邮箱绑定校验单测（纯函数）。 */
class TeamInviteEmailBindingTest {

    @Test
    void noBindingAllowsAnyone() {
        assertTrue(TeamDomainService.emailMatchesBinding("zhang@company.com", null, null));
        assertTrue(TeamDomainService.emailMatchesBinding(null, null, null));
    }

    @Test
    void exactEmailMatch() {
        assertTrue(TeamDomainService.emailMatchesBinding("ZHANG@company.com", "zhang@company.com", null));
        assertFalse(TeamDomainService.emailMatchesBinding("li@company.com", "zhang@company.com", null));
    }

    @Test
    void domainMatchAcceptsAtPrefixInput() {
        // 域名允许输入 @company.com 或 company.com，均归一化为 company.com
        assertTrue(TeamDomainService.emailMatchesBinding("li@company.com", null, "@company.com"));
        assertTrue(TeamDomainService.emailMatchesBinding("li@company.com", null, "company.com"));
        assertFalse(TeamDomainService.emailMatchesBinding("li@other.com", null, "company.com"));
    }

    @Test
    void bothConstraintsMustHold() {
        assertTrue(TeamDomainService.emailMatchesBinding("zhang@company.com", "zhang@company.com", "company.com"));
        assertFalse(TeamDomainService.emailMatchesBinding("zhang@other.com", "zhang@company.com", "company.com"));
    }

    @Test
    void missingEmailFailsWhenBindingPresent() {
        assertFalse(TeamDomainService.emailMatchesBinding(null, "zhang@company.com", null));
        assertFalse(TeamDomainService.emailMatchesBinding("  ", null, "company.com"));
    }
}
