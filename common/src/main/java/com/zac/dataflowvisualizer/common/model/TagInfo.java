package com.zac.dataflowvisualizer.common.model;

import java.util.List;

/**
 * Selected tag plus its upstream source. Produced by the Designer tag-config reader.
 *
 * @param path        canonical tag path
 * @param tagType     Ignition tag type (AtomicTag, UDT instance, ...)
 * @param valueSource configured value source (opc, memory, expression, query, reference)
 * @param source      parsed upstream source
 * @param properties  source property key/value pairs, for the details pane
 */
public record TagInfo(
        String path,
        String tagType,
        String valueSource,
        SourceRef source,
        List<String> properties) {
}
