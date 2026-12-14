package com.zac.dataflowvisualizer.designer.scan;

import com.inductiveautomation.factorypmi.application.FPMIWindow;
import com.inductiveautomation.factorypmi.application.binding.BindingRoot;
import com.inductiveautomation.factorypmi.application.binding.InteractionController;
import com.inductiveautomation.factorypmi.application.binding.PropertyAdapter;
import com.inductiveautomation.factorypmi.application.binding.interchange.BindingConfiguration;
import com.inductiveautomation.factorypmi.application.binding.interchange.DirectTagBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.ExpressionBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.IndirectTagBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.NamedQueryBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.PropertyBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.SQLQueryBindingConfig;
import com.inductiveautomation.factorypmi.application.binding.interchange.SearchablePropertyAdapter;
import com.inductiveautomation.factorypmi.application.binding.interchange.TagHistoryBindingConfig;
import com.inductiveautomation.factorypmi.application.components.template.VisionTemplate;
import com.inductiveautomation.factorypmi.application.model.TemplateInfo;
import com.inductiveautomation.factorypmi.application.model.TemplateManager;
import com.inductiveautomation.factorypmi.application.model.WindowInfo;
import com.inductiveautomation.ignition.common.ImmutableBytes;
import com.inductiveautomation.ignition.common.resourcecollection.Resource;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.project.DesignableProject;
import com.inductiveautomation.vision.api.client.components.model.TopLevelContainer;
import com.inductiveautomation.vision.api.client.components.model.VisionContainer;
import com.zac.dataflowvisualizer.common.TagPathVariants;
import com.zac.dataflowvisualizer.common.model.Confidence;
import com.zac.dataflowvisualizer.common.model.ResourceKind;
import com.zac.dataflowvisualizer.common.model.UsageRecord;
import com.zac.dataflowvisualizer.common.model.UsageType;
import com.zac.dataflowvisualizer.designer.model.ScanHit;
import com.zac.dataflowvisualizer.designer.model.ScanOptions;
import java.awt.Component;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.log4j.Logger;

/**
 * Structured Vision scanner: decodes window/template resources and reads binding
 * configurations from the restored object graph.
 *
 * <p>No editor tab is opened. {@code DesignerContext.deserialize} runs the
 * Vision-aware deserializer, which restores property adapters with their
 * binding data; subscriptions are never started. Resources that fail to decode
 * are counted so the caller can fall back to the text search provider.</p>
 */
public final class VisionBindingScanner {

    public static final String SCANNER = "vision-bindings";

    private static final Logger LOG = Logger.getLogger("com.zac.dataflowvisualizer.vision");
    private static final int MAX_WARNINGS = 10;

    public record VisionScan(List<ScanHit> hits, int decoded, int failed) {
    }

    private VisionBindingScanner() {
    }

    public static VisionScan scan(DesignerContext context, List<String> variants,
                                  ScanOptions options, List<String> warnings) {
        DesignableProject project = context.getProject();
        if (project == null) {
            warnings.add("Vision: no active project");
            return new VisionScan(List.of(), 0, 0);
        }

        List<ScanHit> hits = new ArrayList<>();
        int decoded = 0;
        int failed = 0;
        long deadline = System.nanoTime()
                + Duration.ofSeconds(Math.max(5, options.timeBudgetSeconds())).toNanos();

        List<Resource> windows = project.getResourcesOfType(WindowInfo.RESOURCE_TYPE);
        List<Resource> templates = project.getResourcesOfType(TemplateManager.RESOURCE_TYPE);

        for (Resource resource : windows) {
            if (System.nanoTime() > deadline) {
                warnings.add("Vision: time budget reached after " + decoded
                        + " decoded resource(s)");
                break;
            }
            if (decodeOne(context, resource, ResourceKind.VISION_WINDOW, variants,
                    hits, warnings, failed)) {
                decoded++;
            } else {
                failed++;
            }
        }

        for (Resource resource : templates) {
            if (System.nanoTime() > deadline) {
                warnings.add("Vision: time budget reached before templates");
                break;
            }
            if (decodeOne(context, resource, ResourceKind.VISION_TEMPLATE, variants,
                    hits, warnings, failed)) {
                decoded++;
            } else {
                failed++;
            }
        }

        return new VisionScan(hits, decoded, failed);
    }

    private static boolean decodeOne(DesignerContext context, Resource resource, ResourceKind kind,
                                     List<String> variants, List<ScanHit> hits,
                                     List<String> warnings, int alreadyFailed) {
        Object root;
        try {
            byte[] bytes = bytes(resource).orElse(null);
            if (bytes == null) {
                warn(warnings, alreadyFailed, "Vision: no window/template data in "
                        + resource.getResourcePath());
                return false;
            }
            root = context.deserialize(bytes, LOG);
        } catch (Exception | LinkageError e) {
            warn(warnings, alreadyFailed, "Vision: could not decode " + resource.getResourcePath()
                    + " (" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage()) + ")");
            return false;
        }

        try {
            if (root instanceof FPMIWindow window) {
                scanWindow(window, resource, ResourceKind.VISION_WINDOW, variants, hits);
                return true;
            }
            if (root instanceof VisionTemplate template) {
                scanTemplate(template, resource, variants, hits);
                return true;
            }
            warn(warnings, alreadyFailed, "Vision: unexpected root "
                    + (root == null ? "null" : root.getClass().getName())
                    + " for " + resource.getResourcePath());
            return false;
        } catch (RuntimeException e) {
            warn(warnings, alreadyFailed, "Vision: binding read failed for "
                    + resource.getResourcePath() + " (" + e + ")");
            return false;
        }
    }

    private static void scanWindow(FPMIWindow window, Resource resource, ResourceKind kind,
                                   List<String> variants, List<ScanHit> hits) {
        String resourcePath = resource.getResourcePath().toString();
        InteractionController controller = window.getInteractionController();
        if (controller != null) {
            // Window-level properties show up as a pseudo-component in IA's search.
            scanAdapters(window, controller, "_parent", resourcePath, kind, variants, hits);
        }
        if (controller == null || window.getRootContainer() == null) {
            return;
        }
        walk(window.getRootContainer(), controller, window, "", resourcePath, kind, variants, hits);
    }

    private static void scanTemplate(VisionTemplate template, Resource resource,
                                     List<String> variants, List<ScanHit> hits) {
        String resourcePath = resource.getResourcePath().toString();
        InteractionController controller = template.getInteractionController();
        if (controller == null) {
            return;
        }
        scanAdapters(template, controller, "_parent", resourcePath,
                ResourceKind.VISION_TEMPLATE, variants, hits);
        walk(template, controller, template, "", resourcePath,
                ResourceKind.VISION_TEMPLATE, variants, hits);
    }

    private static void walk(VisionContainer container, InteractionController controller,
                             BindingRoot paths, String prefix, String resourcePath,
                             ResourceKind kind, List<String> variants, List<ScanHit> hits) {
        for (Component component : container.getComponents()) {
            String path;
            try {
                path = paths.getPathForComponent(component);
            } catch (RuntimeException e) {
                path = null;
            }
            if (path == null || path.isBlank()) {
                path = component.getClass().getSimpleName();
            }
            String location = prefix.isEmpty() ? path : prefix + " / " + path;

            scanAdapters(component, controller, location, resourcePath, kind, variants, hits);

            if (component instanceof TopLevelContainer nested
                    && component instanceof VisionContainer nestedContainer) {
                InteractionController nestedController = nested.getInteractionController();
                if (nestedController != null) {
                    // Template instance: its own controller and its own path root.
                    walk(nestedContainer, nestedController, nested, location,
                            resourcePath, kind, variants, hits);
                }
            } else if (component instanceof VisionContainer childContainer) {
                walk(childContainer, controller, paths, prefix, resourcePath, kind, variants, hits);
            }
        }
    }

    private static void scanAdapters(Component target, InteractionController controller,
                                     String componentPath, String resourcePath, ResourceKind kind,
                                     List<String> variants, List<ScanHit> hits) {
        com.inductiveautomation.factorypmi.application.binding.Adapter[] adapters;
        try {
            adapters = controller.getAllAdaptersForTarget(target);
        } catch (RuntimeException e) {
            return;
        }
        if (adapters == null) {
            return;
        }

        for (com.inductiveautomation.factorypmi.application.binding.Adapter adapter : adapters) {
            if (!(adapter instanceof PropertyAdapter propertyAdapter)
                    || !(adapter instanceof SearchablePropertyAdapter searchable)) {
                continue;
            }
            BindingConfiguration config;
            try {
                config = searchable.getBindingConfiguration();
            } catch (RuntimeException e) {
                continue;
            }
            if (config == null) {
                continue;
            }
            String property = String.valueOf(propertyAdapter.getTargetPropertyName());
            classify(config, componentPath + " :: " + property, resourcePath, kind,
                    variants, hits);
        }
    }

    private static void classify(BindingConfiguration config, String location,
                                 String resourcePath, ResourceKind kind,
                                 List<String> variants, List<ScanHit> hits) {
        String type = config.getBindingType();

        if (config instanceof DirectTagBindingConfig direct) {
            if (matches(direct.tagPath, variants)) {
                add(hits, resourcePath, kind, UsageType.DIRECT_TAG_BINDING,
                        Confidence.EXACT_STATIC, location,
                        "tagPath=" + direct.tagPath
                                + (direct.bidirectional ? ", bidirectional=true" : ""), type);
            }
            return;
        }

        if (config instanceof IndirectTagBindingConfig indirect) {
            boolean pathMatch = matches(indirect.path, variants);
            boolean referenceMatch = anyMatch(indirect.references, variants);
            if (!pathMatch && !referenceMatch) {
                return;
            }
            boolean literal = pathMatch && (indirect.path == null || !indirect.path.contains("{"));
            add(hits, resourcePath, kind, UsageType.INDIRECT_TAG_BINDING,
                    literal ? Confidence.EXACT_STATIC : Confidence.DYNAMIC_UNRESOLVED,
                    location, "path=" + indirect.path + ", references=" + indirect.references,
                    type);
            return;
        }

        if (config instanceof TagHistoryBindingConfig history) {
            boolean pathMatch = anyStringMatch(history.tagPaths, variants);
            boolean indirectionMatch = anyMatch(history.indirection, variants);
            if (!pathMatch && !indirectionMatch) {
                return;
            }
            add(hits, resourcePath, kind, UsageType.TAG_HISTORY_BINDING,
                    pathMatch ? Confidence.EXACT_STATIC : Confidence.DYNAMIC_UNRESOLVED,
                    location, "tagPaths=" + history.tagPaths, type);
            return;
        }

        if (config instanceof PropertyBindingConfig property) {
            if (matches(property.propertyPath, variants)) {
                add(hits, resourcePath, kind, UsageType.PROPERTY_BINDING,
                        Confidence.DYNAMIC_UNRESOLVED, location,
                        "propertyPath=" + property.propertyPath, type);
            }
            return;
        }

        if (config instanceof ExpressionBindingConfig expression) {
            if (matches(expression.expression, variants)) {
                add(hits, resourcePath, kind, UsageType.TAG_EXPRESSION_BINDING,
                        Confidence.DYNAMIC_UNRESOLVED, location,
                        "expression=" + shorten(expression.expression), type);
            }
            return;
        }

        if (config instanceof SQLQueryBindingConfig sql) {
            if (matches(sql.query, variants) || matches(sql.updateQuery, variants)) {
                add(hits, resourcePath, kind, UsageType.TEXT_MATCH, Confidence.TEXT_MATCH,
                        location, "SQL binding", type);
            }
            return;
        }

        if (config instanceof NamedQueryBindingConfig named) {
            if (matches(named.path, variants) || anyObjectMatch(named.arguments, variants)) {
                add(hits, resourcePath, kind, UsageType.TEXT_MATCH, Confidence.TEXT_MATCH,
                        location, "named query binding", type);
            }
            return;
        }

        if (matches(String.valueOf(config), variants)) {
            add(hits, resourcePath, kind, UsageType.TEXT_MATCH, Confidence.TEXT_MATCH,
                    location, shorten(String.valueOf(config)), type);
        }
    }

    private static void add(List<ScanHit> hits, String resourcePath, ResourceKind kind,
                            UsageType usage, Confidence confidence, String location,
                            String detail, String bindingType) {
        hits.add(new ScanHit(new UsageRecord(resourcePath, kind, usage, confidence, location,
                "type=" + bindingType + ", " + shorten(detail), SCANNER), null));
    }

    private static boolean anyMatch(Map<Integer, String> values, List<String> variants) {
        if (values == null) {
            return false;
        }
        for (String value : values.values()) {
            if (matches(value, variants)) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyObjectMatch(Map<String, Object> values, List<String> variants) {
        if (values == null) {
            return false;
        }
        for (Object value : values.values()) {
            if (matches(String.valueOf(value), variants)) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyStringMatch(List<String> values, List<String> variants) {
        if (values == null) {
            return false;
        }
        for (String value : values) {
            if (matches(value, variants)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(String text, List<String> variants) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (String variant : variants) {
            if (TagPathVariants.isExactOccurrence(text, variant)) {
                return true;
            }
        }
        return false;
    }

    private static Optional<byte[]> bytes(Resource resource) {
        for (String key : List.of(WindowInfo.WINDOW_BINARY_KEY, WindowInfo.WINDOW_XML_KEY,
                TemplateInfo.TEMPLATE_BINARY_KEY, TemplateInfo.TEMPLATE_XML_KEY)) {
            Optional<ImmutableBytes> data = resource.getData(key);
            if (data.isPresent()) {
                return Optional.of(data.get().getBytes());
            }
        }
        return Optional.empty();
    }

    private static void warn(List<String> warnings, int alreadyFailed, String message) {
        if (alreadyFailed < MAX_WARNINGS) {
            warnings.add(message);
        }
    }

    private static String shorten(String text) {
        String value = String.valueOf(text);
        return value.length() > 160 ? value.substring(0, 160) + "…" : value;
    }
}
