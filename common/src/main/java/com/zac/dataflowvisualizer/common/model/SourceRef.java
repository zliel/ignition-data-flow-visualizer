package com.zac.dataflowvisualizer.common.model;

/**
 * Upstream source of a tag: where the value comes from before the tag.
 *
 * @param kind           opc, reference, expression, query, or none
 * @param server         OPC server name
 * @param itemPath       OPC item path
 * @param sourceTagPath  upstream tag for reference/derived tags
 * @param expression     expression text for expression tags
 * @param query          query text for query tags
 */
public record SourceRef(
        String kind,
        String server,
        String itemPath,
        String sourceTagPath,
        String expression,
        String query) {

    public static final String OPC = "opc";
    public static final String REFERENCE = "reference";
    public static final String EXPRESSION = "expression";
    public static final String QUERY = "query";
    public static final String NONE = "none";

    public static SourceRef none() {
        return new SourceRef(NONE, null, null, null, null, null);
    }

    public boolean isPresent() {
        return !NONE.equals(kind);
    }

    public String display() {
        return switch (kind == null ? NONE : kind) {
            case OPC -> server + " / " + itemPath;
            case REFERENCE -> sourceTagPath;
            case EXPRESSION -> expression;
            case QUERY -> query;
            default -> "no upstream source";
        };
    }
}
