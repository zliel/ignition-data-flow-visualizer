package com.zac.dataflowvisualizer.common.model;

/**
 * One piece of evidence that a resource uses a tag.
 *
 * @param resourcePath project resource path, e.g. {@code com.inductiveautomation.perspective/views/Main}
 * @param resourceKind coarse resource classification
 * @param usageType    how the tag is used
 * @param confidence   evidence strength
 * @param location     component/property path inside the resource, or empty
 * @param detail       human-readable snippet or binding details
 * @param scanner      scanner id that produced the record
 */
public record UsageRecord(
        String resourcePath,
        ResourceKind resourceKind,
        UsageType usageType,
        Confidence confidence,
        String location,
        String detail,
        String scanner,
        String via) {

    /** Convenience for records that are not part of a property chain. */
    public UsageRecord(String resourcePath, ResourceKind resourceKind, UsageType usageType,
                       Confidence confidence, String location, String detail, String scanner) {
        this(resourcePath, resourceKind, usageType, confidence, location, detail, scanner, null);
    }
}
