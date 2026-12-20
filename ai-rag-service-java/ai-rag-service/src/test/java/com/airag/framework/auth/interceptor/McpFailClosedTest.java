package com.airag.framework.auth.interceptor;

import com.airag.domain.identity.model.UnifiedIdentity;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import com.airag.framework.auth.config.CrossSystemProperties;
import com.airag.framework.auth.service.UserInfoResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * P0：MCP 端点 fail-closed 鉴权契约测试。
 *
 * <p>锁定修复：历史上 /mcp/** 解析失败无条件放行（fail-open），越权靠"数据过滤为空"兜底。
 * 本测试确保无身份请求在拦截器直接 401，且正常带 token 的请求仍放行。</p>
 */
@Tag("security-regression")
class McpFailClosedTest {

    private CrossSystemAuthInterceptor interceptor;
    private UnifiedIdentityProvider identityProvider;
    private CrossSystemProperties properties;
    private UserInfoResolver userInfoResolver;

    @BeforeEach
    void setUp() {
        interceptor = new CrossSystemAuthInterceptor();
        identityProvider = mock(UnifiedIdentityProvider.class);
        properties = new CrossSystemProperties();
        userInfoResolver = mock(UserInfoResolver.class);
        ReflectionTestUtils.setField(interceptor, "unifiedIdentityProvider", identityProvider);
        ReflectionTestUtils.setField(interceptor, "crossSystemProperties", properties);
        ReflectionTestUtils.setField(interceptor, "userInfoResolver", userInfoResolver);
    }

    private MockHttpServletRequest mcpRequest() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/mcp");
        req.setServletPath("/mcp");
        return req;
    }

    @Test
    void MCP无身份无token返回401() throws Exception {
        when(identityProvider.getCurrentIdentity()).thenReturn(null);
        MockHttpServletRequest req = mcpRequest();
        MockHttpServletResponse resp = new MockHttpServletResponse();

        boolean pass = interceptor.preHandle(req, resp, new Object());

        assertFalse(pass, "无身份 MCP 请求必须被拒绝");
        assertEquals(401, resp.getStatus());
        assertTrue(resp.getContentAsString().contains("401"));
    }

    @Test
    void MCP无效token返回401() throws Exception {
        when(identityProvider.getCurrentIdentity()).thenReturn(null);
        MockHttpServletRequest req = mcpRequest();
        req.addHeader("Authorization", "Bearer invalid.token.value");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        boolean pass = interceptor.preHandle(req, resp, new Object());

        assertFalse(pass, "令牌解析失败的 MCP 请求必须被拒绝");
        assertEquals(401, resp.getStatus());
    }

    @Test
    void MCP携带有效JWT放行() throws Exception {
        String token = signToken();
        when(identityProvider.getCurrentIdentity()).thenReturn(null);
        UserInfoResolver.UserInfo info = new UserInfoResolver.UserInfo(1L, "user");
        when(userInfoResolver.resolve(any())).thenReturn(info);
        MockHttpServletRequest req = mcpRequest();
        req.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse resp = new MockHttpServletResponse();

        boolean pass = interceptor.preHandle(req, resp, new Object());

        assertTrue(pass, "携带有效服务令牌的 MCP 请求应放行");
        assertEquals(200, resp.getStatus());
        verify(identityProvider).setCrossSystemIdentity(any(UnifiedIdentity.class));
    }

    @Test
    void MCP有内部登录会话身份放行() throws Exception {
        UnifiedIdentity sessionIdentity = new UnifiedIdentity();
        sessionIdentity.setInternalUserId(7L);
        when(identityProvider.getCurrentIdentity()).thenReturn(sessionIdentity);
        MockHttpServletRequest req = mcpRequest();
        MockHttpServletResponse resp = new MockHttpServletResponse();

        boolean pass = interceptor.preHandle(req, resp, new Object());

        assertTrue(pass, "内部登录会话是 MCP 的合法身份来源");
        assertEquals(200, resp.getStatus());
    }

    @Test
    void MCP强制鉴权关闭时无身份放行() throws Exception {
        properties.setMcpAuthRequired(false);
        when(identityProvider.getCurrentIdentity()).thenReturn(null);
        MockHttpServletRequest req = mcpRequest();
        MockHttpServletResponse resp = new MockHttpServletResponse();

        boolean pass = interceptor.preHandle(req, resp, new Object());

        assertTrue(pass, "灰度回退关闭强制鉴权后，恢复 fail-open 行为");
    }

    @Test
    void P1_绑定key已撤销时有效JWT仍被拒绝() throws Exception {
        // 构造带 keyId=88 的 token
        CrossSystemProperties.SystemConfig sys = new CrossSystemProperties.SystemConfig();
        sys.setSystemId("aiops");
        properties.getSystems().add(sys);
        properties.setJwtSecret("mcp-test-secret");
        String token = com.airag.framework.auth.token.ServiceTokenIssuer.issue(
                "aiops", "zhangsan", 42L, java.util.List.of("kb:1"),
                null, null, null, 88L, 300, "mcp-test-secret");

        // mock ApiKeyRepository：id=88 返回 revoked 记录
        com.airag.infrastructure.repository.ApiKeyRepository repo =
                mock(com.airag.infrastructure.repository.ApiKeyRepository.class);
        com.airag.infrastructure.entity.ApiKeyEntity revoked = new com.airag.infrastructure.entity.ApiKeyEntity();
        revoked.setId(88L);
        revoked.setStatus("revoked");
        when(repo.findById(88L)).thenReturn(revoked);
        ReflectionTestUtils.setField(interceptor, "apiKeyRepository", repo);

        when(identityProvider.getCurrentIdentity()).thenReturn(null);
        when(userInfoResolver.resolve(any())).thenReturn(new UserInfoResolver.UserInfo(1L, "user"));
        MockHttpServletRequest req = mcpRequest();
        req.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse resp = new MockHttpServletResponse();

        boolean pass = interceptor.preHandle(req, resp, new Object());

        assertFalse(pass, "绑定的 API Key 已撤销时，即使 JWT 有效也必须拒绝");
        assertEquals(401, resp.getStatus());
        verify(repo).findById(88L);
    }

    @Test
    void P1_绑定key有效时放行() throws Exception {
        CrossSystemProperties.SystemConfig sys = new CrossSystemProperties.SystemConfig();
        sys.setSystemId("aiops");
        properties.getSystems().add(sys);
        properties.setJwtSecret("mcp-test-secret");
        String token = com.airag.framework.auth.token.ServiceTokenIssuer.issue(
                "aiops", "zhangsan", 42L, java.util.List.of("kb:1"),
                null, null, null, 88L, 300, "mcp-test-secret");

        com.airag.infrastructure.repository.ApiKeyRepository repo =
                mock(com.airag.infrastructure.repository.ApiKeyRepository.class);
        com.airag.infrastructure.entity.ApiKeyEntity active = new com.airag.infrastructure.entity.ApiKeyEntity();
        active.setId(88L);
        active.setStatus("active");
        active.setExpiresAt(java.time.LocalDateTime.now().plusDays(30));
        when(repo.findById(88L)).thenReturn(active);
        ReflectionTestUtils.setField(interceptor, "apiKeyRepository", repo);

        when(identityProvider.getCurrentIdentity()).thenReturn(null);
        when(userInfoResolver.resolve(any())).thenReturn(new UserInfoResolver.UserInfo(1L, "user"));
        MockHttpServletRequest req = mcpRequest();
        req.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse resp = new MockHttpServletResponse();

        boolean pass = interceptor.preHandle(req, resp, new Object());

        assertTrue(pass, "绑定的 API Key 有效时应放行");
        verify(repo).findById(88L);
    }

    @Test
    void 非MCP路径无身份仍放行保持存量行为() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/rag/search");
        req.setServletPath("/rag/search");
        when(identityProvider.getCurrentIdentity()).thenReturn(null);
        MockHttpServletResponse resp = new MockHttpServletResponse();

        boolean pass = interceptor.preHandle(req, resp, new Object());

        assertTrue(pass, "非 MCP 路径保持存量 fail-open，不影响既有调用");
    }

    private String signToken() {
        CrossSystemProperties.SystemConfig sys = new CrossSystemProperties.SystemConfig();
        sys.setSystemId("aiops");
        properties.getSystems().add(sys);
        properties.setJwtSecret("mcp-test-secret");
        return com.airag.framework.auth.token.ServiceTokenIssuer.issue(
                "aiops", "zhangsan", 42L, java.util.List.of("kb:1"), 300, "mcp-test-secret");
    }
}
