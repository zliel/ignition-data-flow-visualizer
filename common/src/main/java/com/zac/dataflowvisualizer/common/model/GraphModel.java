package com.zac.dataflowvisualizer.common.model;

import java.util.List;

/** Simple flow graph for the Phase 1 view. */
public record GraphModel(List<GraphNode> nodes, List<GraphEdge> edges) {

    public static GraphModel empty() {
        return new GraphModel(List.of(), List.of());
    }
}
