package com.airag.application.structuredsource.model;

import java.util.Map;

/** A template-owned entity body before the core derives its source reference. */
public record StructuredSourceEntityProjection(
        String externalId,
        String externalType,
        String name,
        String markdown,
        String contentHash,
        Map<String, Object> metadata) {
}
