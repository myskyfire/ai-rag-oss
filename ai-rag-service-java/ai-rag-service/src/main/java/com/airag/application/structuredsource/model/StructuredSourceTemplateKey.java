package com.airag.application.structuredsource.model;

/** Stable key used to resolve a built-in structured-source template. */
public record StructuredSourceTemplateKey(
        String templateId,
        String templateVersion,
        String inputFormat) {
}
