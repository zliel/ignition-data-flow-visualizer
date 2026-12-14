package com.zac.dataflowvisualizer.common.model;

/** Edge in the simple data-flow graph. */
public record GraphEdge(String from, String to, String label) {
}
