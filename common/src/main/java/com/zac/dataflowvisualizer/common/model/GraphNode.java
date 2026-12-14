package com.zac.dataflowvisualizer.common.model;

/**
 * Node in the simple data-flow graph.
 *
 * @param id     stable node id ({@code source}, {@code tag}, {@code res:<resource path>})
 * @param label  primary text
 * @param kind   source, tag, or resource; drives node color
 * @param detail optional caption (kind/usage summary); null falls back to kind
 */
public record GraphNode(String id, String label, String kind, String detail) {

    public GraphNode(String id, String label, String kind) {
        this(id, label, kind, null);
    }
}
