package com.airag.application.structuredsource.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.airag.application.structuredsource.model.StructuredSourceTemplateKey;
import com.airag.application.structuredsource.spi.StructuredSourceTemplate;
import java.util.List;
import org.junit.jupiter.api.Test;

class StructuredSourceTemplateRegistryTest {

    @Test
    void shouldResolveExactTemplateKey() {
        StructuredSourceTemplate template = new TestTemplate("architecture", "1", "application/json");
        StructuredSourceTemplateRegistry registry = new StructuredSourceTemplateRegistry(List.of(template));

        assertEquals(template, registry.resolve(new StructuredSourceTemplateKey("architecture", "1", "application/json")));
    }

    @Test
    void shouldRejectDuplicateTemplateKey() {
        assertThrows(IllegalStateException.class, () -> new StructuredSourceTemplateRegistry(List.of(
                new TestTemplate("architecture", "1", "application/json"),
                new TestTemplate("architecture", "1", "application/json"))));
    }

    private record TestTemplate(String id, String version, String format) implements StructuredSourceTemplate {
        @Override
        public StructuredSourceTemplateKey key() { return new StructuredSourceTemplateKey(id, version, format); }
        @Override
        public String sourceNamespace() { return "architecture"; }
        @Override
        public com.airag.application.structuredsource.model.StructuredSourceProjection project(
                com.airag.application.structuredsource.model.StructuredSourcePublishContext context,
                java.util.Map<String, Object> content) {
            return null;
        }
    }
}
