package com.airag.domain.search.service;

import com.airag.domain.search.port.LexicalStore;
import com.airag.domain.search.port.VectorStore;
import com.airag.infrastructure.gateway.OpenSearchGateway;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A1 词法检索端口抽象的架构契约测试。
 *
 * <p>锁定两条不变量，防止后续改动把领域层重新耦合回具体网关：</p>
 * <ol>
 *   <li>{@code OpenSearchGateway} 必须是 {@link LexicalStore} 的实现；</li>
 *   <li>{@code SearchDomainService} 的词法/向量检索依赖字段类型必须是端口接口
 *       （{@link LexicalStore} / {@link VectorStore}），而非具体网关类。</li>
 * </ol>
 *
 * <p>本测试纯反射、无 Spring 上下文、无网络，稳定且快速。</p>
 */
class LexicalStorePortContractTest {

    @Test
    void openSearchGatewayShouldImplementLexicalStorePort() {
        assertTrue(LexicalStore.class.isAssignableFrom(OpenSearchGateway.class),
                "OpenSearchGateway 必须实现 LexicalStore 端口，词法检索才能被统一替换");
    }

    @Test
    void searchDomainServiceShouldDependOnPortsNotConcreteGateways() throws Exception {
        Field lexical = findField("lexicalStore");
        Field vector = findField("vectorStore");

        assertEquals(LexicalStore.class, lexical.getType(),
                "词法检索字段必须声明为 LexicalStore 端口，禁止回退到具体网关类");
        assertEquals(VectorStore.class, vector.getType(),
                "向量检索字段必须声明为 VectorStore 端口");
    }

    @Test
    void autowiredConstructorShouldAcceptPortTypes() {
        boolean hasPortConstructor = Arrays.stream(SearchDomainService.class.getConstructors())
                .anyMatch(this::takesLexicalStoreAsFirstArg);
        assertTrue(hasPortConstructor,
                "必须存在以 LexicalStore 为首个参数的构造入口，供 Spring 按端口注入实现");
    }

    private Field findField(String name) throws NoSuchFieldException {
        return SearchDomainService.class.getDeclaredField(name);
    }

    private boolean takesLexicalStoreAsFirstArg(Constructor<?> ctor) {
        Class<?>[] params = ctor.getParameterTypes();
        return params.length > 0 && params[0] == LexicalStore.class;
    }
}
