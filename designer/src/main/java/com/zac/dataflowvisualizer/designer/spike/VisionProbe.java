package com.zac.dataflowvisualizer.designer.spike;

import com.inductiveautomation.factorypmi.application.FPMIWindow;
import com.inductiveautomation.factorypmi.application.binding.Adapter;
import com.inductiveautomation.factorypmi.application.binding.InteractionController;
import com.inductiveautomation.factorypmi.application.binding.PropertyAdapter;
import com.inductiveautomation.factorypmi.application.binding.interchange.BindingConfiguration;
import com.inductiveautomation.factorypmi.application.binding.interchange.DirectTagBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.IndirectTagBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.PropertyBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.SearchablePropertyAdapter;
import com.inductiveautomation.factorypmi.application.binding.interchange.TagHistoryBindingConfig;
import com.inductiveautomation.factorypmi.application.components.BasicContainer;
import com.inductiveautomation.factorypmi.application.components.util.ComponentVisitor;
import com.inductiveautomation.factorypmi.application.model.WindowInfo;
import com.inductiveautomation.factorypmi.designer.model.navtree.AbstractTopLevelContainerNode;
import com.inductiveautomation.factorypmi.designer.model.navtree.TemplateNode;
import com.inductiveautomation.factorypmi.designer.model.navtree.WindowNode;
import com.inductiveautomation.ignition.common.resourcecollection.Resource;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.navtree.model.AbstractNavTreeNode;
import com.zac.dataflowvisualizer.common.TagPathVariants;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;

/**
 * Phase 0 Vision probe.
 *
 * <p>Answers two questions: can we reach a loaded window through the project
 * browser ({@code WindowNode.getWindow()}), and can we read component binding
 * configuration through the public adapter API
 * ({@code InteractionController.getAllAdaptersForTarget} +
 * {@code SearchablePropertyAdapter.getBindingConfiguration}).</p>
 *
 * <p>Window loading is Swing work, so it is marshalled to the EDT with a hard
 * timeout. This is acceptable for a bounded spike (max {@value #MAX_WINDOWS}
 * windows); Phase 1 must move window loading and walking onto a background
 * loader instead.</p>
 */
final class VisionProbe {

    private static final int MAX_WINDOWS = 5;
    private static final int MAX_NODES = 5000;
    private static final long EDT_TIMEOUT_MS = 15_000L;
    private static final int MAX_LINES_PER_WINDOW = 40;

    private VisionProbe() {
    }

    static void run(DesignerContext context, String selectedTag, SpikeReport report) throws Exception {
        report.section("Vision");

        List<AbstractTopLevelContainerNode> nodes = collectContainerNodes(context);
        int windowNodes = 0;
        int templateNodes = 0;
        for (AbstractTopLevelContainerNode node : nodes) {
            if (node instanceof WindowNode) {
                windowNodes++;
            } else if (node instanceof TemplateNode) {
                templateNodes++;
            }
        }

        List<Resource> windowResources = context.getProject().getResourcesOfType(WindowInfo.RESOURCE_TYPE);
        report.row("Vision windows", SpikeReport.OK,
                "resources=" + windowResources.size()
                        + ", project-browser WindowNodes=" + windowNodes
                        + ", TemplateNodes=" + templateNodes);

        List<String> variants = TagPathVariants.of(selectedTag);
        int inspected = 0;
        int totalComponents = 0;
        int totalAdapters = 0;
        int totalBindingConfigs = 0;
        int totalHits = 0;

        for (AbstractTopLevelContainerNode node : nodes) {
            if (!(node instanceof WindowNode windowNode) || inspected >= MAX_WINDOWS) {
                continue;
            }
            inspected++;
            WindowScan scan;
            try {
                scan = scanWindow(windowNode, variants);
            } catch (TimeoutException e) {
                report.row("Vision window", SpikeReport.WARN,
                        node.getName() + " — EDT load timed out after " + EDT_TIMEOUT_MS + "ms");
                continue;
            } catch (Exception e) {
                report.row("Vision window", SpikeReport.FAIL,
                        node.getName() + " — " + e.getClass().getSimpleName() + ": " + e.getMessage());
                continue;
            }

            totalComponents += scan.components;
            totalAdapters += scan.adapters;
            totalBindingConfigs += scan.bindingConfigs;
            totalHits += scan.matches;

            report.row("Vision window", scan.loaded ? SpikeReport.OK : SpikeReport.WARN,
                    node.getName()
                            + " — loaded=" + scan.loaded
                            + ", components=" + scan.components
                            + ", adapters=" + scan.adapters
                            + ", bindingConfigs=" + scan.bindingConfigs
                            + ", tagMatches=" + scan.matches);
            for (String line : scan.lines) {
                report.line(line);
            }
        }

        if (inspected == 0) {
            report.row("Vision bindings", SpikeReport.WARN,
                    "no WindowNode was reachable from the project browser");
        } else {
            report.row("Vision bindings",
                    totalBindingConfigs > 0 ? SpikeReport.OK : SpikeReport.WARN,
                    "inspectedWindows=" + inspected
                            + ", components=" + totalComponents
                            + ", adapters=" + totalAdapters
                            + ", bindingConfigs=" + totalBindingConfigs
                            + ", tagMatches=" + totalHits
                            + (totalBindingConfigs == 0
                            ? " — WindowNode.getWindow() returns null until a window is open; see the search-provider probe for window-level hits"
                            : ""));
        }

        // Templates are reported at resource level only in Phase 0: they have no
        // FPMIWindow interaction controller, so binding enumeration needs its own
        // accessor (see the Phase 0 report).
        int templateLoadable = 0;
        for (AbstractTopLevelContainerNode node : nodes) {
            if (node instanceof TemplateNode templateNode) {
                try {
                    Object template = onEdt(templateNode::getTemplate, EDT_TIMEOUT_MS);
                    if (template != null) {
                        templateLoadable++;
                    }
                } catch (Exception e) {
                    report.line("  template load failed: " + templateNode.getName() + " — " + e);
                }
            }
        }
        report.row("Vision templates", templateNodes == 0 ? SpikeReport.WARN : SpikeReport.OK,
                "nodes=" + templateNodes + ", loadable=" + templateLoadable
                        + " (binding walk not attempted in Phase 0)");
    }

    private static List<AbstractTopLevelContainerNode> collectContainerNodes(DesignerContext context) throws Exception {
        return onEdt(() -> {
            List<AbstractTopLevelContainerNode> found = new ArrayList<>();
            Deque<AbstractNavTreeNode> queue = new ArrayDeque<>();
            Set<AbstractNavTreeNode> seen = Collections.newSetFromMap(new IdentityHashMap<>());

            AbstractNavTreeNode root = context.getProjectBrowserRoot();
            if (root == null) {
                return found;
            }
            queue.add(root);
            seen.add(root);

            int visited = 0;
            while (!queue.isEmpty() && visited < MAX_NODES) {
                AbstractNavTreeNode node = queue.removeFirst();
                visited++;
                if (node instanceof AbstractTopLevelContainerNode container && !(node == root)) {
                    found.add(container);
                }
                int children = node.getChildCount();
                for (int i = 0; i < children; i++) {
                    AbstractNavTreeNode child = node.getChildAt(i);
                    if (child != null && seen.add(child)) {
                        queue.addLast(child);
                    }
                }
            }
            return found;
        }, EDT_TIMEOUT_MS);
    }

    private static WindowScan scanWindow(WindowNode node, List<String> variants) throws Exception {
        return onEdt(() -> {
            WindowScan scan = new WindowScan();
            FPMIWindow window = node.getWindow();
            if (window == null) {
                return scan;
            }
            scan.loaded = true;

            BasicContainer root = window.getRootContainer();
            InteractionController controller = window.getInteractionController();
            if (root == null) {
                scan.lines.add("  " + node.getName() + ": root container is null");
                return scan;
            }
            if (controller == null) {
                scan.lines.add("  " + node.getName() + ": interaction controller is null");
                return scan;
            }

            AtomicInteger components = new AtomicInteger();
            AtomicInteger adapters = new AtomicInteger();
            AtomicInteger configs = new AtomicInteger();
            AtomicInteger matches = new AtomicInteger();

            ComponentVisitor visitor = new ComponentVisitor() {
                @Override
                public boolean visit(JComponent component) {
                    components.incrementAndGet();
                    String componentPath;
                    try {
                        componentPath = String.valueOf(window.getPathForComponent(component));
                    } catch (RuntimeException e) {
                        componentPath = component.getClass().getSimpleName();
                    }

                    Adapter[] found;
                    try {
                        found = controller.getAllAdaptersForTarget(component);
                    } catch (RuntimeException e) {
                        scan.lines.add("  adapter lookup failed at " + componentPath + ": " + e);
                        return true;
                    }
                    if (found == null) {
                        return true;
                    }
                    for (Adapter adapter : found) {
                        if (adapter == null) {
                            continue;
                        }
                        adapters.incrementAndGet();
                        String property = adapter instanceof PropertyAdapter pa
                                ? String.valueOf(pa.getTargetPropertyName())
                                : "(general)";
                        BindingConfiguration config = adapter instanceof SearchablePropertyAdapter spa
                                ? spa.getBindingConfiguration()
                                : null;

                        String line;
                        if (config == null) {
                            line = "  " + componentPath + " :: " + property
                                    + " -> " + adapter.getClass().getSimpleName();
                        } else {
                            configs.incrementAndGet();
                            String detail = config.getBindingType() + " " + describe(config);
                            boolean hit = matchesAny(detail, variants);
                            if (hit) {
                                matches.incrementAndGet();
                            }
                            line = (hit ? "  ** " : "  -- ") + componentPath + " :: " + property
                                    + " -> " + detail;
                        }
                        if (scan.lines.size() < MAX_LINES_PER_WINDOW) {
                            scan.lines.add(line);
                        }
                    }
                    return true;
                }
            };

            try {
                ComponentVisitor.walk(root, visitor);
            } catch (RuntimeException e) {
                scan.lines.add("  component walk failed: " + e);
            }

            scan.components = components.get();
            scan.adapters = adapters.get();
            scan.bindingConfigs = configs.get();
            scan.matches = matches.get();
            return scan;
        }, EDT_TIMEOUT_MS);
    }

    private static String describe(BindingConfiguration config) {
        if (config instanceof DirectTagBindingConfig direct) {
            return "tagPath=" + direct.tagPath + (direct.bidirectional ? " (bidirectional)" : "");
        }
        if (config instanceof IndirectTagBindingConfig indirect) {
            return "path=" + indirect.path + ", references=" + indirect.references;
        }
        if (config instanceof TagHistoryBindingConfig history) {
            return "tagPaths=" + history.tagPaths;
        }
        if (config instanceof PropertyBindingConfig property) {
            return "propertyPath=" + property.propertyPath
                    + (property.isBidirectional() ? " (bidirectional)" : "");
        }
        return config.toString();
    }

    private static boolean matchesAny(String text, List<String> variants) {
        for (String variant : variants) {
            if (TagPathVariants.isExactOccurrence(text, variant)) {
                return true;
            }
        }
        return false;
    }

    private static <T> T onEdt(Callable<T> callable, long timeoutMs) throws Exception {
        Object[] result = new Object[1];
        Throwable[] error = new Throwable[1];
        CountDownLatch latch = new CountDownLatch(1);

        SwingUtilities.invokeLater(() -> {
            try {
                result[0] = callable.call();
            } catch (Throwable t) {
                error[0] = t;
            } finally {
                latch.countDown();
            }
        });

        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            throw new TimeoutException("EDT task exceeded " + timeoutMs + "ms");
        }
        if (error[0] != null) {
            if (error[0] instanceof Exception e) {
                throw e;
            }
            throw new RuntimeException(error[0]);
        }
        @SuppressWarnings("unchecked")
        T value = (T) result[0];
        return value;
    }

    private static final class WindowScan {
        boolean loaded;
        int components;
        int adapters;
        int bindingConfigs;
        int matches;
        final List<String> lines = new ArrayList<>();
    }
}
