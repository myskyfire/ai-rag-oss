package com.airag.application.structuredsource.model;

/** Minimal immutable context passed from the generic publisher into a template. */
public record StructuredSourcePublishContext(
        Long kbId,
        String kbCode,
        String systemId,
        String sourceType,
        String upstreamSourceRef,
        StructuredSourceScope scope) {
}
