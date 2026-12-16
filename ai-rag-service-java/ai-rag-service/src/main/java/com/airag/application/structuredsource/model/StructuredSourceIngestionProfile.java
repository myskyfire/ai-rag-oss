package com.airag.application.structuredsource.model;

import java.util.List;
import java.util.Map;

/** Template-controlled, bounded ingestion options for its projected body items. */
public record StructuredSourceIngestionProfile(
        String presetTemplate,
        List<String> semanticTags,
        Map<String, Object> itemMetadata) {
}
