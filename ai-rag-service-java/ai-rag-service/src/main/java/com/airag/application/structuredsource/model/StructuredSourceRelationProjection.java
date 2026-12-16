package com.airag.application.structuredsource.model;

/** A relation between two external entity identities in one template projection. */
public record StructuredSourceRelationProjection(
        String fromExternalId,
        String toExternalId,
        String relation,
        String evidenceRef,
        String impactDirection) {
}
