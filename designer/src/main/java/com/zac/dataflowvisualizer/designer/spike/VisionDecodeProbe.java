package com.zac.dataflowvisualizer.designer.spike;

import com.inductiveautomation.factorypmi.application.FPMIWindow;
import com.inductiveautomation.factorypmi.application.binding.Adapter;
import com.inductiveautomation.factorypmi.application.binding.DefaultInteractionController;
import com.inductiveautomation.factorypmi.application.binding.InteractionController;
import com.inductiveautomation.factorypmi.application.binding.PropertyAdapter;
import com.inductiveautomation.factorypmi.application.binding.interchange.BindingConfiguration;
import com.inductiveautomation.factorypmi.application.binding.interchange.DirectTagBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.IndirectTagBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.SearchablePropertyAdapter;
import com.inductiveautomation.factorypmi.application.components.template.VisionTemplate;
import com.inductiveautomation.factorypmi.application.model.TemplateInfo;
import com.inductiveautomation.factorypmi.application.model.TemplateManager;
import com.inductiveautomation.factorypmi.application.model.WindowInfo;
import com.inductiveautomation.ignition.common.ImmutableBytes;
import com.inductiveautomation.ignition.common.resourcecollection.Resource;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import java.util.List;
import java.util.Optional;
import org.apache.log4j.Logger;

/**
 * Phase 2 live check: decode one closed window and one template through the
 * Designer deserializer and report whether binding adapters survive.
 */
final class VisionDecodeProbe {

    private static final Logger LOG = Logger.getLogger("com.zac.dataflowvisualizer.spike");
    private static final int MAX_ADAPTERS = 12;

    private VisionDecodeProbe() {
    }

    static void run(DesignerContext context, SpikeReport report) {
        report.section("Vision decode (closed resources)");

        List<Resource> windows = context.getProject().getResourcesOfType(WindowInfo.RESOURCE_TYPE);
        List<Resource> templates =
                context.getProject().getResourcesOfType(TemplateManager.RESOURCE_TYPE);

        if (windows.isEmpty() && templates.isEmpty()) {
            report.row("Vision decode", SpikeReport.WARN, "no Vision resources in this project");
            return;
        }

        if (!windows.isEmpty()) {
            decode(context, windows.get(0), true, report);
        }
        if (!templates.isEmpty()) {
            decode(context, templates.get(0), false, report);
        }
    }

    private static void decode(DesignerContext context, Resource resource, boolean window,
                               SpikeReport report) {
        String path = resource.getResourcePath().toString();
        long start = System.nanoTime();
        Object root;
        try {
            byte[] bytes = bytes(resource, window).orElse(null);
            if (bytes == null) {
                report.row("Vision decode", SpikeReport.WARN, path + " has no window/template data");
                return;
            }
            root = context.deserialize(bytes, LOG);
        } catch (Exception | LinkageError e) {
            report.row("Vision decode", SpikeReport.FAIL,
                    path + " — " + e.getClass().getSimpleName()
                            + (e.getMessage() == null ? "" : ": " + e.getMessage()));
            return;
        }
        long millis = (System.nanoTime() - start) / 1_000_000;

        InteractionController controller = null;
        if (root instanceof FPMIWindow fw) {
            controller = fw.getInteractionController();
        } else if (root instanceof VisionTemplate vt) {
            controller = vt.getInteractionController();
        }

        int adapterCount = 0;
        if (controller instanceof DefaultInteractionController dic) {
            adapterCount = dic.getPropertyAdapters() == null
                    ? 0
                    : dic.getPropertyAdapters().size();
        }

        report.row("Vision decode", controller == null ? SpikeReport.WARN : SpikeReport.OK,
                path + " — root=" + (root == null ? "null" : root.getClass().getSimpleName())
                        + ", controller=" + (controller == null
                        ? "null"
                        : controller.getClass().getSimpleName())
                        + ", propertyAdapters=" + adapterCount
                        + ", " + millis + " ms");

        if (adapterCount > 0) {
            int printed = 0;
            for (Adapter adapter : ((DefaultInteractionController) controller)
                    .getPropertyAdapters().values()) {
                if (printed++ >= MAX_ADAPTERS) {
                    break;
                }
                report.line("    " + describe(adapter));
            }
        }
    }

    private static String describe(Adapter adapter) {
        if (!(adapter instanceof PropertyAdapter property)) {
            return adapter.getClass().getSimpleName();
        }
        String text = adapter.getClass().getSimpleName()
                + " :: " + property.getTargetPropertyName();
        if (adapter instanceof SearchablePropertyAdapter searchable) {
            BindingConfiguration config = searchable.getBindingConfiguration();
            if (config instanceof DirectTagBindingConfig direct) {
                text += " -> direct tagPath=" + direct.tagPath;
            } else if (config instanceof IndirectTagBindingConfig indirect) {
                text += " -> indirect path=" + indirect.path
                        + " refs=" + indirect.references;
            } else if (config != null) {
                text += " -> " + config.getBindingType();
            }
        }
        return text;
    }

    private static Optional<byte[]> bytes(Resource resource, boolean window) {
        List<String> keys = window
                ? List.of(WindowInfo.WINDOW_BINARY_KEY, WindowInfo.WINDOW_XML_KEY)
                : List.of(TemplateInfo.TEMPLATE_BINARY_KEY, TemplateInfo.TEMPLATE_XML_KEY);
        for (String key : keys) {
            Optional<ImmutableBytes> data = resource.getData(key);
            if (data.isPresent()) {
                return Optional.of(data.get().getBytes());
            }
        }
        return Optional.empty();
    }
}
