package com.airag.application.structuredsource.model;

import java.util.List;

/** Template output expressed only with generic body entities and relations. */
public record StructuredSourceProjection(
        List<StructuredSourceEntityProjection> entities,
        List<StructuredSourceRelationProjection> relations,
        StructuredSourceIngestionProfile ingestionProfile) {
}
