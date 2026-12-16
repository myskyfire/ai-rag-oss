package com.airag.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.airag.extension.fixture.GreeterExtension;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 通用扩展注册表单测：覆盖 Spring Bean、SPI 外部实现、冲突保护、大小写不敏感。 */
class ExtensionRegistryTest {

    static class SpringGreeter implements GreeterExtension {
        @Override
        public String type() {
            return "spring-greeter";
        }

        @Override
        public String greet() {
            return "hello from spring";
        }
    }

    static class DuplicateSpringGreeter implements GreeterExtension {
        @Override
        public String type() {
            return "SPRING-GREETER";
        }

        @Override
        public String greet() {
            return "duplicate";
        }
    }

    @Test
    void discoversBothSpringBeansAndSpiImplementations() {
        ExtensionRegistry<GreeterExtension> registry = new ExtensionRegistry<>(GreeterExtension.class,
                List.of(new SpringGreeter()));

        assertEquals(2, registry.size(), "Spring Bean + SPI 实现都应被发现");
        assertNotNull(registry.get("spring-greeter"));
        assertNotNull(registry.get("spi-greeter"));
        assertEquals("spring", registry.sourceOf("spring-greeter"));
        assertEquals("spi", registry.sourceOf("spi-greeter"));
    }

    @Test
    void lookupIsCaseInsensitive() {
        ExtensionRegistry<GreeterExtension> registry = new ExtensionRegistry<>(GreeterExtension.class,
                List.of(new SpringGreeter()));

        assertEquals(registry.get("spring-greeter"), registry.get("SPRING-GREETER"));
        assertTrue(registry.contains("Spring-Greeter"));
        assertFalse(registry.contains("not-exist"));
        assertNull(registry.get(null));
    }

    @Test
    void firstRegistrationWinsWhenTypeConflicts() {
        // 构造器内两个同名 Bean（模拟内置与 SPI type 冲突），验证 first-wins 保护
        ExtensionRegistry<GreeterExtension> registry = new ExtensionRegistry<>(GreeterExtension.class,
                List.of(new SpringGreeter(), new DuplicateSpringGreeter()));

        GreeterExtension resolved = registry.get("spring-greeter");
        assertNotNull(resolved);
        assertEquals("hello from spring", resolved.greet(), "同名 type 应保持首次注册的实现");
        assertEquals(2, registry.size(), "两个同名 Bean 合并为 1 个 type，加 SPI 的 1 个共 2 个");
    }

    @Test
    void runtimeRegistrationOverridesExistingType() {
        ExtensionRegistry<GreeterExtension> registry = new ExtensionRegistry<>(GreeterExtension.class,
                List.of(new SpringGreeter()));
        GreeterExtension override = new GreeterExtension() {
            @Override
            public String type() {
                return "spring-greeter";
            }

            @Override
            public String greet() {
                return "overridden";
            }
        };
        registry.register(override);

        assertEquals("overridden", registry.get("spring-greeter").greet());
        assertEquals("runtime", registry.sourceOf("spring-greeter"));
    }

    @Test
    void describeExposesImplementationClassAndSource() {
        ExtensionRegistry<GreeterExtension> registry = new ExtensionRegistry<>(GreeterExtension.class,
                List.of(new SpringGreeter()));

        String desc = registry.describe().get("spi-greeter");
        assertNotNull(desc);
        assertTrue(desc.contains("SpiGreeter"));
        assertTrue(desc.contains("spi"));
    }
}
