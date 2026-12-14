package com.zac.dataflowvisualizer.common.model;

/** How sure the scanner is that a usage is real. */
public enum Confidence {
    EXACT_STATIC("exact-static"),
    RESOLVED_STATIC("resolved-static"),
    TEXT_MATCH("text-match"),
    DYNAMIC_UNRESOLVED("dynamic-unresolved");

    private final String label;

    Confidence(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
