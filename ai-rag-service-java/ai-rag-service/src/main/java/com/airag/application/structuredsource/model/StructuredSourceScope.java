package com.airag.application.structuredsource.model;

/** Server-derived source scope shared by body items and the declared manifest. */
public record StructuredSourceScope(
        Long kbId,
        String kbCode,
        String systemId,
        String sourceNamespace,
        String upstreamSourceRef,
        String sourceRef) {

    public String entitySourceRef(String externalId) {
        return sourceRef + ":" + externalId;
    }
}
