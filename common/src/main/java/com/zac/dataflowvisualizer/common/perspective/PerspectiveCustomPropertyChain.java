package com.zac.dataflowvisualizer.common.perspective;

import com.zac.dataflowvisualizer.common.perspective.PerspectiveBindingParser.BindingReference;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveIndirectResolver.ResolvedBinding;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Follows a tag binding on a view-level custom/param property to the components
 * that consume that property.
 *
 * <p>Example: {@code propConfig["custom.tagPath"]} binds to a tag, and a label's
 * expression reads {@code {view.custom.tagPath}}. The binding is the first hop;
 * every component reference to {@code view.custom.tagPath} is a second-hop usage.
 * Only static references are followed (property binding {@code config.path},
 * expression text, indirect references); scripts remain text-level evidence.</p>
 */
public final class PerspectiveCustomPropertyChain {

    /** A tag binding on a view-level property (custom.* or params.*). */
    public record ViewPropertyBinding(String propertyPath, String bindingType, String mode,
                                      String tagPath, String resolvedTagPath,
                                      List<String> parameterNames, boolean bidirectional) {
        public ViewPropertyBinding {
            parameterNames = parameterNames == null ? List.of() : List.copyOf(parameterNames);
        }
    }

    /**
     * A component reference to a view-level property.
     *
     * @param viewProperty property path on the view, e.g. {@code custom.tagPath}
     * @param kind         property, expression, or indirect
     * @param evidence     the path/expression/reference text that matched
     */
    public record Usage(String viewProperty, String componentPath, String propertyPath,
                        String kind, String evidence) {
    }

    public record Chain(List<ViewPropertyBinding> viewBindings, List<Usage> usages) {
        public Chain {
            viewBindings = viewBindings == null ? List.of() : List.copyOf(viewBindings);
            usages = usages == null ? List.of() : List.copyOf(usages);
        }
    }

    private PerspectiveCustomPropertyChain() {
    }

    public static Chain analyze(String viewJson, String viewPath) {
        List<ResolvedBinding> bindings = PerspectiveIndirectResolver.resolve(viewJson, viewPath);
        List<BindingReference> references = PerspectiveBindingParser.references(viewJson, viewPath);

        Map<String, ViewPropertyBinding> viewBindings = new LinkedHashMap<>();
        for (ResolvedBinding binding : bindings) {
            if (!"view".equals(binding.componentPath())
                    || !isViewScoped(binding.propertyPath())) {
                continue;
            }
            viewBindings.put(binding.propertyPath(), new ViewPropertyBinding(
                    binding.propertyPath(), "tag", binding.mode(), binding.rawTagPath(),
                    binding.resolvedTagPath(), binding.parameterNames(), binding.bidirectional()));
        }

        if (viewBindings.isEmpty()) {
            return new Chain(List.of(), List.of());
        }

        List<Usage> usages = new ArrayList<>();
        for (BindingReference reference : references) {
            for (ViewPropertyBinding property : viewBindings.values()) {
                String token = "view." + property.propertyPath();
                String kind = kindOf(reference, token);
                if (kind == null) {
                    continue;
                }
                if ("view".equals(reference.componentPath())
                        && property.propertyPath().equals(reference.propertyPath())) {
                    continue; // the binding that defines the property itself
                }
                usages.add(new Usage(property.propertyPath(), reference.componentPath(),
                        reference.propertyPath(), kind, evidence(reference, token)));
            }
        }

        return new Chain(new ArrayList<>(viewBindings.values()), usages);
    }

    private static boolean isViewScoped(String propertyPath) {
        return propertyPath != null
                && (propertyPath.startsWith("custom.") || propertyPath.startsWith("params."));
    }

    private static String kindOf(BindingReference reference, String token) {
        if (reference.path() != null && reference.path().contains(token)) {
            return "property";
        }
        if (reference.expression() != null && reference.expression().contains(token)) {
            return "expression";
        }
        for (String value : reference.referenceValues()) {
            if (value != null && value.contains(token)) {
                return "indirect";
            }
        }
        return null;
    }

    private static String evidence(BindingReference reference, String token) {
        if (reference.path() != null && reference.path().contains(token)) {
            return reference.path();
        }
        if (reference.expression() != null && reference.expression().contains(token)) {
            return reference.expression();
        }
        for (String value : reference.referenceValues()) {
            if (value != null && value.contains(token)) {
                return value;
            }
        }
        return token;
    }
}
