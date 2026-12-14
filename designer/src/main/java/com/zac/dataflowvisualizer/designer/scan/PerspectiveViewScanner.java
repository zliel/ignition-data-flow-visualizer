package com.zac.dataflowvisualizer.designer.scan;

import com.inductiveautomation.ignition.common.resourcecollection.Resource;
import com.inductiveautomation.ignition.common.resourcecollection.ResourceType;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.project.DesignableProject;
import com.inductiveautomation.perspective.common.PerspectiveModule;
import com.zac.dataflowvisualizer.common.TagPathVariants;
import com.zac.dataflowvisualizer.common.model.Confidence;
import com.zac.dataflowvisualizer.common.model.ResourceKind;
import com.zac.dataflowvisualizer.common.model.UsageRecord;
import com.zac.dataflowvisualizer.common.model.UsageType;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveCustomPropertyChain;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveCustomPropertyChain.Chain;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveCustomPropertyChain.Usage;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveCustomPropertyChain.ViewPropertyBinding;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveIndirectResolver;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveIndirectResolver.ResolvedBinding;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveParameterPassParser;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveParameterPassParser.ParameterValue;
import com.zac.dataflowvisualizer.designer.model.ScanHit;
import com.zac.dataflowvisualizer.designer.model.ScanOptions;
import java.io.BufferedReader;
import java.io.Reader;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Static scanner for Perspective views.
 *
 * <p>Phase 1 classifies direct tag bindings as exact evidence and reports
 * indirect/expression bindings whose literal text matches as unresolved evidence.
 * Parameter chains and resolution of indirect references are Phase 2.</p>
 */
public final class PerspectiveViewScanner {

    public static final String SCANNER = "perspective";

    private static final ResourceType VIEWS =
            new ResourceType(PerspectiveModule.MODULE_ID, "views");
    private static final String VIEW_DATA_KEY = "view.json";
    private static final int MAX_WARNINGS = 10;

    private PerspectiveViewScanner() {
    }

    public static List<ScanHit> scan(DesignerContext context, List<String> variants,
                                     ScanOptions options, List<String> warnings) {
        DesignableProject project = context.getProject();
        if (project == null) {
            warnings.add("Perspective: no active project");
            return List.of();
        }

        List<Resource> views = views(project, options.includeInherited());
        List<ScanHit> hits = new ArrayList<>();
        int parseFailures = 0;
        long deadline = System.nanoTime()
                + Duration.ofSeconds(Math.max(5, options.timeBudgetSeconds())).toNanos();

        for (Resource view : views) {
            if (System.nanoTime() > deadline) {
                warnings.add("Perspective: time budget reached after "
                        + views.indexOf(view) + " of " + views.size() + " views");
                break;
            }
            if (!view.getDataKeys().contains(VIEW_DATA_KEY)) {
                continue;
            }
            String resourcePath = view.getResourcePath().toString();
            String json;
            try {
                json = read(view);
            } catch (Exception e) {
                if (parseFailures++ < MAX_WARNINGS) {
                    warnings.add("Perspective: could not read " + resourcePath + " (" + e + ")");
                }
                continue;
            }
            if (json == null) {
                continue;
            }

            List<ResolvedBinding> bindings;
            List<ParameterValue> parameterValues;
            Chain chain;
            try {
                bindings = PerspectiveIndirectResolver.resolve(json, resourcePath);
                parameterValues = PerspectiveParameterPassParser.parse(json, resourcePath);
                chain = PerspectiveCustomPropertyChain.analyze(json, resourcePath);
            } catch (IllegalArgumentException e) {
                if (parseFailures++ < MAX_WARNINGS) {
                    warnings.add("Perspective: " + e.getMessage());
                }
                continue;
            }

            for (ResolvedBinding binding : bindings) {
                ScanHit hit = classify(binding, resourcePath, variants);
                if (hit != null) {
                    hits.add(hit);
                }
            }

            for (ParameterValue parameter : parameterValues) {
                if (!matches(parameter.value(), variants)) {
                    continue;
                }
                String detail = "value=" + parameter.value()
                        + (parameter.targetViewPath() == null
                        ? ""
                        : ", target view=" + parameter.targetViewPath());
                hits.add(new ScanHit(new UsageRecord(resourcePath, ResourceKind.PERSPECTIVE_VIEW,
                        UsageType.PARAMETER_PASS, Confidence.EXACT_STATIC,
                        parameter.componentPath() + " :: " + parameter.propertyPath(),
                        detail, SCANNER), null));
            }

            // Second hop: view-level custom properties bound to the tag, then
            // consumed by component property/expression/indirect bindings.
            for (ViewPropertyBinding property : chain.viewBindings()) {
                String target = property.resolvedTagPath() != null
                        ? property.resolvedTagPath()
                        : property.tagPath();
                if (!matches(property.resolvedTagPath(), variants)
                        && !matches(property.tagPath(), variants)) {
                    continue;
                }
                for (Usage usage : chain.usages()) {
                    if (!property.propertyPath().equals(usage.viewProperty())) {
                        continue;
                    }
                    String detail = "via view." + property.propertyPath() + " -> " + target
                            + " (" + usage.kind() + ": " + usage.evidence() + ")";
                    hits.add(new ScanHit(new UsageRecord(resourcePath,
                            ResourceKind.PERSPECTIVE_VIEW, UsageType.CUSTOM_PROPERTY_REFERENCE,
                            Confidence.RESOLVED_STATIC,
                            usage.componentPath() + " :: " + usage.propertyPath(),
                            detail, SCANNER, property.propertyPath()), null));
                }
            }
        }

        if (parseFailures > MAX_WARNINGS) {
            warnings.add("Perspective: " + (parseFailures - MAX_WARNINGS)
                    + " further view(s) failed to parse");
        }
        return hits;
    }

    private static ScanHit classify(ResolvedBinding binding, String resourcePath,
                                    List<String> variants) {
        String mode = binding.mode() == null ? "" : binding.mode().toLowerCase();
        boolean rawMatches = matches(binding.rawTagPath(), variants);
        boolean resolvedMatches = matches(binding.resolvedTagPath(), variants);

        UsageType usageType;
        Confidence confidence;
        switch (mode) {
            case "", "direct" -> {
                if (!rawMatches && !resolvedMatches) {
                    return null;
                }
                mode = "direct";
                usageType = UsageType.DIRECT_TAG_BINDING;
                confidence = Confidence.EXACT_STATIC;
            }
            case "indirect" -> {
                if (resolvedMatches) {
                    usageType = UsageType.INDIRECT_TAG_BINDING;
                    confidence = Confidence.RESOLVED_STATIC;
                } else if (rawMatches) {
                    usageType = UsageType.INDIRECT_TAG_BINDING;
                    confidence = Confidence.DYNAMIC_UNRESOLVED;
                } else {
                    return null;
                }
            }
            case "expression", "expr" -> {
                if (resolvedMatches) {
                    usageType = UsageType.TAG_EXPRESSION_BINDING;
                    confidence = Confidence.RESOLVED_STATIC;
                } else if (rawMatches) {
                    usageType = UsageType.TAG_EXPRESSION_BINDING;
                    confidence = Confidence.DYNAMIC_UNRESOLVED;
                } else {
                    return null;
                }
            }
            default -> {
                return null;
            }
        }

        String location = binding.componentPath() + " :: " + binding.propertyPath();
        String detail = "mode=" + mode
                + ", tagPath=" + binding.rawTagPath()
                + (binding.resolvedTagPath() != null
                && !binding.resolvedTagPath().equals(binding.rawTagPath())
                ? ", resolved=" + binding.resolvedTagPath()
                : "")
                + (binding.parameterNames().isEmpty()
                ? ""
                : ", params=" + binding.parameterNames())
                + (binding.bidirectional() ? ", bidirectional=true" : "");

        return new ScanHit(new UsageRecord(resourcePath, ResourceKind.PERSPECTIVE_VIEW,
                usageType, confidence, location, detail, SCANNER), null);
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

    private static List<Resource> views(DesignableProject project, boolean inherited) {
        if (!inherited) {
            return project.getResourcesOfType(VIEWS);
        }
        List<Resource> out = new ArrayList<>();
        for (Resource resource : project.getAllResources().values()) {
            if (VIEWS.equals(resource.getResourceType())) {
                out.add(resource);
            }
        }
        return out;
    }

    private static String read(Resource resource) throws Exception {
        Optional<Reader> reader = resource.getDataReader(VIEW_DATA_KEY);
        if (reader.isEmpty()) {
            return null;
        }
        try (BufferedReader buffered = new BufferedReader(reader.get())) {
            StringBuilder text = new StringBuilder();
            char[] buffer = new char[8192];
            int read;
            while ((read = buffered.read(buffer)) >= 0) {
                text.append(buffer, 0, read);
            }
            return text.toString();
        }
    }
}
