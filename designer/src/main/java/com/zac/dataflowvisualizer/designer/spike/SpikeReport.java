package com.zac.dataflowvisualizer.designer.spike;

import java.util.ArrayList;
import java.util.List;

/** Accumulates spike findings: a table row per check plus a detailed log. */
public final class SpikeReport {

    public static final String OK = "OK";
    public static final String NOTE = "NOTE";
    public static final String WARN = "WARN";
    public static final String FAIL = "FAIL";
    public static final String MATCH = "MATCH";

    public record Row(String probe, String status, String detail) {
    }

    private final List<Row> rows = new ArrayList<>();
    private final StringBuilder log = new StringBuilder();

    public void row(String probe, String status, String detail) {
        rows.add(new Row(probe, status, detail));
        line("[" + status + "] " + probe + ": " + detail);
    }

    public void line(String text) {
        log.append(text).append('\n');
    }

    public void section(String title) {
        log.append('\n').append("=== ").append(title).append(" ===\n");
    }

    public List<Row> rows() {
        return List.copyOf(rows);
    }

    public String logText() {
        return log.toString();
    }
}
