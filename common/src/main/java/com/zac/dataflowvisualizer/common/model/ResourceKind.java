package com.zac.dataflowvisualizer.common.model;

/** Coarse classification of the resource that holds a usage. */
public enum ResourceKind {
    PERSPECTIVE_VIEW("Perspective view"),
    VISION_WINDOW("Vision window"),
    VISION_TEMPLATE("Vision template"),
    SCRIPT("Script"),
    NAMED_QUERY("Named query"),
    OTHER("Resource");

    private final String label;

    ResourceKind(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
