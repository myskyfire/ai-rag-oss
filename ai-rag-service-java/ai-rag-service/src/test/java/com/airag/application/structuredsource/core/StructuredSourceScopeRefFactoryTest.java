package com.airag.application.structuredsource.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class StructuredSourceScopeRefFactoryTest {

    private final StructuredSourceScopeRefFactory factory = new StructuredSourceScopeRefFactory();

    @Test
    void shouldUseOneStableSourceIdentityForBodyAndManifest() {
        var scope = factory.create(101L, "architecture-kb", "upstream-a", "architecture", "snapshot-1");

        assertEquals("upstream-a:kb-architecture-kb:architecture:snapshot-1", scope.sourceRef());
        assertEquals("upstream-a:kb-architecture-kb:architecture:snapshot-1:service-a", scope.entitySourceRef("service-a"));
    }
}
