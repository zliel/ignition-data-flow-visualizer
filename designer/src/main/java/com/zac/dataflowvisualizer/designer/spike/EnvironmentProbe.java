package com.zac.dataflowvisualizer.designer.spike;

import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.model.DesignerModuleHook;
import com.inductiveautomation.ignition.designer.project.DesignableProject;
import java.util.logging.Logger;

/** Records the runtime facts the spike needs before trying any deeper probe. */
final class EnvironmentProbe {

    private static final Logger LOG = Logger.getLogger(EnvironmentProbe.class.getName());

    private EnvironmentProbe() {
    }

    static void run(DesignerContext context, SpikeReport report) {
        report.section("Environment");
        report.row("Environment", SpikeReport.OK,
                "Java " + System.getProperty("java.version")
                        + " (" + System.getProperty("java.vendor") + ")");

        DesignableProject project = context.getProject();
        if (project == null) {
            report.row("Project", SpikeReport.FAIL, "DesignerContext.getProject() returned null");
            return;
        }

        report.row("Project", SpikeReport.OK,
                project.getName() + " — " + project.getTitle());
        report.row("Project", SpikeReport.OK,
                "effective resources=" + project.getResources().size()
                        + ", all (incl. inherited)=" + project.getAllResources().size());

        reportModule(context, "com.inductiveautomation.vision", "Vision", report);
        reportModule(context, "com.inductiveautomation.perspective", "Perspective", report);
    }

    private static void reportModule(DesignerContext context, String id, String label, SpikeReport report) {
        try {
            DesignerModuleHook hook = context.getModule(id);
            if (hook == null) {
                report.row("Module: " + label, SpikeReport.WARN, id + " not loaded in this Designer session");
            } else {
                report.row("Module: " + label, SpikeReport.OK,
                        id + " -> " + hook.getClass().getName());
            }
        } catch (RuntimeException e) {
            LOG.fine(() -> "module lookup failed for " + id + ": " + e);
            report.row("Module: " + label, SpikeReport.WARN, "lookup failed: " + e);
        }
    }
}
