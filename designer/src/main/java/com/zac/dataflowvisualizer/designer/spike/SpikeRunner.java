package com.zac.dataflowvisualizer.designer.spike;

import com.inductiveautomation.ignition.designer.model.DesignerContext;

/** Runs each Phase 0 probe, isolating failures so one broken check does not hide the rest. */
public final class SpikeRunner {

    private final DesignerContext context;
    private final String tagPath;

    public SpikeRunner(DesignerContext context, String tagPath) {
        this.context = context;
        this.tagPath = tagPath;
    }

    public SpikeReport run() {
        SpikeReport report = new SpikeReport();

        probe(report, "Environment", () -> EnvironmentProbe.run(context, report));
        probe(report, "Project resources", () -> ProjectInventoryProbe.run(context, report));
        probe(report, "Tag configuration", () -> TagConfigProbe.run(context, tagPath, report));
        probe(report, "Vision", () -> VisionProbe.run(context, tagPath, report));
        probe(report, "Vision decode", () -> VisionDecodeProbe.run(context, report));
        probe(report, "Search providers", () -> SearchProviderProbe.run(context, tagPath, report));

        return report;
    }

    private void probe(SpikeReport report, String name, Probe probe) {
        // Log-only marker so the run order stays visible in the detailed log.
        report.section("Probe: " + name);
        try {
            probe.run();
        } catch (Throwable t) {
            report.row(name, SpikeReport.FAIL, summarize(t));
            StackTraceElement[] stack = t.getStackTrace();
            for (int i = 0; i < Math.min(stack.length, 8); i++) {
                report.line("    at " + stack[i]);
            }
        }
    }

    private static String summarize(Throwable t) {
        String message = t.getMessage();
        return t.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    @FunctionalInterface
    private interface Probe {
        void run() throws Exception;
    }
}
