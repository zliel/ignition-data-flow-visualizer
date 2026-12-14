package com.zac.dataflowvisualizer.common.model;

/** How a resource uses the selected tag. */
public enum UsageType {
    DIRECT_TAG_BINDING("Direct tag binding"),
    INDIRECT_TAG_BINDING("Indirect tag binding"),
    TAG_EXPRESSION_BINDING("Tag expression binding"),
    TAG_HISTORY_BINDING("Tag history binding"),
    PROPERTY_BINDING("Property binding"),
    SCRIPT_READ("Script read"),
    SCRIPT_WRITE("Script write"),
    PARAMETER_PASS("Parameter pass-through"),
    CUSTOM_PROPERTY_REFERENCE("Custom property reference"),
    TEXT_MATCH("Text match");

    private final String label;

    UsageType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
