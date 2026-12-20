package com.airag.application.search;

import com.airag.domain.search.vo.SearchHitVO;
import com.airag.infrastructure.entity.ExternalIdentityMapEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.repository.ExternalIdentityMapRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * P3 强制安全测试：源端文档级 ACL + 个人级身份映射 + fail-closed。
 */
@ExtendWith(MockitoExtension.class)
@Tag("security-regression")
@DisplayName("源端文档 ACL 过滤安全测试")
class SourceAclFilterTest {

    @Mock
    private KnowledgeItemRepository itemRepository;
    @Mock
    private ExternalIdentityMapRepository identityMapRepository;

    private TestableFilter filter;

    static class TestableFilter extends SourceAclFilter {
        private CurrentIdentity identity;
        TestableFilter(KnowledgeItemRepository a, ExternalIdentityMapRepository b) { super(a, b); }
        void setIdentity(CurrentIdentity i) { this.identity = i; }
        @Override protected CurrentIdentity currentIdentity() {
            return identity == null ? new CurrentIdentity(false, 10L, 100L) : identity;
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        filter = new TestableFilter(itemRepository, identityMapRepository);
        Field enabled = SourceAclFilter.class.getDeclaredField("enabled");
        enabled.setAccessible(true);
        enabled.setBoolean(filter, true);
    }

    private SearchHitVO hit(String itemId) {
        SearchHitVO h = new SearchHitVO();
        h.setItemId(itemId);
        return h;
    }

    private KnowledgeItemEntity item(long id, String sourceType, String aclJson) {
        KnowledgeItemEntity e = new KnowledgeItemEntity();
        e.setId(id);
        e.setSourceType(com.airag.domain.enums.SourceType.fromCode(sourceType));
        e.setAclJson(aclJson);
        return e;
    }

    private ExternalIdentityMapEntity mapping(String sourceType, String type, String extId, Long platformId) {
        ExternalIdentityMapEntity e = new ExternalIdentityMapEntity();
        e.setSourceType(sourceType);
        e.setIdentityType(type);
        e.setExternalId(extId);
        e.setPlatformId(platformId);
        return e;
    }

    private void stubItem(KnowledgeItemEntity e) {
        when(itemRepository.findByIds(any())).thenAnswer(inv -> {
            Collection<Long> ids = inv.getArgument(0);
            List<KnowledgeItemEntity> out = new ArrayList<>();
            if (ids.contains(e.getId())) out.add(e);
            return out;
        });
    }

    private void stubMappings(ExternalIdentityMapEntity... maps) {
        when(identityMapRepository.findByExternalIds(any(), any(), any()))
            .thenAnswer(inv -> {
                String type = inv.getArgument(1);
                Collection<String> extIds = inv.getArgument(2);
                List<ExternalIdentityMapEntity> out = new ArrayList<>();
                for (ExternalIdentityMapEntity m : maps) {
                    if (type.equals(m.getIdentityType()) && extIds.contains(m.getExternalId())) out.add(m);
                }
                return out;
            });
    }

    @Test
    @DisplayName("inherit 与 public 文档保留")
    void inheritAndPublicKeep() {
        KnowledgeItemEntity e = item(1L, "feishu", "{\"mode\":\"inherit\"}");
        stubItem(e);
        List<SearchHitVO> result = filter.filter(List.of(hit("1")));
        assertEquals(1, result.size());
    }

    @Test
    @DisplayName("restricted + 个人级 allow 命中放行")
    void restrictedUserAllowPass() {
        stubItem(item(1L, "feishu",
            "{\"mode\":\"restricted\",\"allowUsers\":[\"ext_u1\"],\"denyUsers\":[]}"));
        stubMappings(mapping("feishu", "user", "ext_u1", 10L));
        assertEquals(1, filter.filter(List.of(hit("1"))).size());
    }

    @Test
    @DisplayName("deny 优先于 allow，个人 deny 命中即剔除")
    void denyWinsOverAllow() {
        stubItem(item(1L, "feishu",
            "{\"mode\":\"restricted\",\"allowUsers\":[\"ext_u1\"],\"denyUsers\":[\"ext_u1\"]}"));
        stubMappings(
            mapping("feishu", "user", "ext_u1", 10L),
            mapping("feishu", "user", "ext_u1", 10L));
        assertEquals(0, filter.filter(List.of(hit("1"))).size());
    }

    @Test
    @DisplayName("组级 allow 命中放行")
    void groupAllowPass() {
        stubItem(item(1L, "feishu",
            "{\"mode\":\"restricted\",\"allowGroups\":[\"ext_g1\"]}"));
        stubMappings(mapping("feishu", "group", "ext_g1", 100L));
        assertEquals(1, filter.filter(List.of(hit("1"))).size());
    }

    @Test
    @DisplayName("外部身份未映射时 fail-closed 拒绝")
    void unmappedFailsClosed() {
        stubItem(item(1L, "feishu",
            "{\"mode\":\"restricted\",\"allowUsers\":[\"ext_unknown\"]}"));
        stubMappings(); // 无映射
        assertEquals(0, filter.filter(List.of(hit("1"))).size());
    }

    @Test
    @DisplayName("restricted 无 allow 名单时拒绝所有")
    void restrictedNoAllowDenies() {
        stubItem(item(1L, "feishu", "{\"mode\":\"restricted\"}"));
        assertEquals(0, filter.filter(List.of(hit("1"))).size());
    }

    @Test
    @DisplayName("acl_json 解析失败时 fail-closed")
    void malformedAclFailsClosed() {
        stubItem(item(1L, "feishu", "not-json{{{"));
        assertEquals(0, filter.filter(List.of(hit("1"))).size());
    }

    @Test
    @DisplayName("管理员放行所有")
    void adminBypasses() {
        filter.setIdentity(new SourceAclFilter.CurrentIdentity(true, 10L, 100L));
        assertEquals(1, filter.filter(List.of(hit("1"))).size());
    }

    @Test
    @DisplayName("混合命中：只剔除无权限文档")
    void mixedHits() {
        KnowledgeItemEntity open = item(1L, "feishu", "{\"mode\":\"inherit\"}");
        KnowledgeItemEntity closed = item(2L, "feishu", "{\"mode\":\"restricted\"}");
        when(itemRepository.findByIds(any())).thenReturn(List.of(open, closed));
        List<SearchHitVO> result = filter.filter(List.of(hit("1"), hit("2")));
        assertEquals(1, result.size());
        assertEquals("1", result.get(0).getItemId());
    }
}
