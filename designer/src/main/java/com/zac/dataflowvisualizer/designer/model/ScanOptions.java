package com.zac.dataflowvisualizer.designer.model;

/** Which scanners run, how results are grouped, and how much time they may spend. */
public record ScanOptions(
        boolean perspective,
        boolean vision,
        boolean searchProviders,
        boolean includeInherited,
        boolean groupByResource,
        int timeBudgetSeconds) {

    public static ScanOptions defaults() {
        return new ScanOptions(true, true, true, false, true, 30);
    }
}
