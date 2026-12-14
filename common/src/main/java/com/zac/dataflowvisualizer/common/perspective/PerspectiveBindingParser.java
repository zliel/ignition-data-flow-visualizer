package com.zac.dataflowvisualizer.common.perspective;

import com.inductiveautomation.ignition.common.gson.JsonArray;
import com.inductiveautomation.ignition.common.gson.JsonElement;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Extracts property bindings from a Perspective view's JSON, in document order.
 *
 * <p>A view is a component tree: the root object holds {@code meta}, optional
 * {@code propConfig} and an optional {@code children} array; every child is the
 * same shape and may nest to any depth. Only {@code children} arrays contain
 * components — {@code propConfig}, {@code params} and {@code custom} are
 * configuration payloads and are never descended into.</p>
 *
 * <p>Every {@code propConfig} entry keyed by property path whose value carries a
 * {@code binding} object yields one {@link BindingHit}. Missing or mistyped
 * optional fields are tolerated (nulls / empty lists); only unparseable JSON is
 * an error.</p>
 */
public final class PerspectiveBindingParser {

    private static final String PATH_SEPARATOR = " / ";
    private static final String UNKNOWN_VIEW = "<unknown view>";
    private static final String ROOT_FALLBACK_NAME = "root";

    private PerspectiveBindingParser() {
    }

    /**
     * One binding discovered inside a Perspective view.
     *
     * @param componentPath slash-joined component names from the root,
     *                      e.g. {@code root / Nested / Inner}
     * @param propertyPath  the {@code propConfig} key verbatim,
     *                      e.g. {@code props.text} or {@code custom.foo[2].bar}
     * @param bindingType   binding {@code type}, e.g. {@code tag}, {@code property}
     * @param mode          {@code config.mode} when present ({@code direct},
     *                      {@code indirect}, ...), otherwise null
     * @param tagPath       {@code config.tagPath} when present, otherwise null
     * @param references    {@code config.references} values as strings in key order
     * @param bidirectional {@code config.bidirectional}, false when absent
     * @param referencesByIndex {@code config.references} keyed by placeholder index,
     *                      e.g. {@code "1"} to {@code "{view.params.udtPath}"}; empty
     *                      when the binding has no references
     */
    public record BindingHit(String componentPath, String propertyPath, String bindingType,
                             String mode, String tagPath, List<String> references,
                             boolean bidirectional, Map<String, String> referencesByIndex) {

        public BindingHit {
            references = references == null ? List.of() : List.copyOf(references);
            referencesByIndex = referencesByIndex == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(referencesByIndex));
        }

        /** Convenience for callers that do not track reference indices. */
        public BindingHit(String componentPath, String propertyPath, String bindingType,
                          String mode, String tagPath, List<String> references,
                          boolean bidirectional) {
            this(componentPath, propertyPath, bindingType, mode, tagPath, references,
                    bidirectional, Map.of());
        }
    }

    /**
     * One property binding's raw reference data, for chain analysis.
     *
     * @param path            {@code config.path} for property bindings, else null
     * @param expression      {@code config.expression} for expression bindings, else null
     * @param referenceValues {@code config.references} values, in key order
     */
    public record BindingReference(String componentPath, String propertyPath, String bindingType,
                                   String path, String expression, List<String> referenceValues) {
        public BindingReference {
            referenceValues = referenceValues == null ? List.of() : List.copyOf(referenceValues);
        }
    }

    /** Returns every binding found in the view, in document order. */
    public static List<BindingHit> parse(String viewJson, String viewPath) {
        List<BindingHit> hits = new ArrayList<>();
        walk(viewJson, viewPath, hits, null);
        return List.copyOf(hits);
    }

    /** Returns every binding's raw reference data, for custom-property chain analysis. */
    public static List<BindingReference> references(String viewJson, String viewPath) {
        List<BindingReference> references = new ArrayList<>();
        walk(viewJson, viewPath, null, references);
        return List.copyOf(references);
    }

    private static void walk(String viewJson, String viewPath, List<BindingHit> hits,
                             List<BindingReference> references) {
        if (viewJson == null || viewJson.isBlank()) {
            return;
        }

        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(viewJson);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(
                    "Invalid Perspective view JSON for " + displayPath(viewPath)
                            + ": " + messageOf(e), e);
        }

        if (parsed == null || !parsed.isJsonObject()) {
            throw new IllegalArgumentException(
                    "Invalid Perspective view JSON for " + displayPath(viewPath)
                            + ": expected a JSON object at the view root");
        }

        JsonObject view = parsed.getAsJsonObject();
        JsonObject root = objectField(view, "root");
        if (root != null) {
            // View-level props (custom/params) live in the top-level propConfig.
            collectBindings(view, "view", hits, references);
            collectComponent(root, null, ROOT_FALLBACK_NAME, hits, references);
        } else {
            collectComponent(view, null, ROOT_FALLBACK_NAME, hits, references);
        }
    }

    private static void collectComponent(JsonObject component, String parentPath,
                                         String fallbackName, List<BindingHit> hits,
                                         List<BindingReference> references) {
        String componentPath = parentPath == null
                ? componentName(component, fallbackName)
                : parentPath + PATH_SEPARATOR + componentName(component, fallbackName);

        collectBindings(component, componentPath, hits, references);

        JsonArray children = arrayField(component, "children");
        if (children == null) {
            return;
        }
        for (int i = 0; i < children.size(); i++) {
            JsonObject child = asObject(children.get(i));
            if (child == null) {
                // Tolerate malformed entries rather than losing the rest of the tree.
                continue;
            }
            collectComponent(child, componentPath, "child[" + i + "]", hits, references);
        }
    }

    private static void collectBindings(JsonObject component, String componentPath,
                                        List<BindingHit> hits,
                                        List<BindingReference> references) {
        JsonObject propConfig = objectField(component, "propConfig");
        if (propConfig == null) {
            return;
        }

        for (Map.Entry<String, JsonElement> entry : propConfig.entrySet()) {
            String propertyPath = entry.getKey();
            JsonObject propertyConfig = asObject(entry.getValue());
            if (propertyPath == null || propertyConfig == null) {
                continue;
            }

            JsonObject binding = objectField(propertyConfig, "binding");
            if (binding == null) {
                continue;
            }

            JsonObject config = objectField(binding, "config");
            Map<String, String> referencesByIndex = referenceEntries(field(config, "references"));
            String bindingType = asString(field(binding, "type"));
            if (hits != null) {
                hits.add(new BindingHit(
                        componentPath,
                        propertyPath,
                        bindingType,
                        asString(field(config, "mode")),
                        asString(field(config, "tagPath")),
                        List.copyOf(referencesByIndex.values()),
                        asBoolean(field(config, "bidirectional")),
                        referencesByIndex));
            }
            if (references != null) {
                references.add(new BindingReference(
                        componentPath,
                        propertyPath,
                        bindingType,
                        asString(field(config, "path")),
                        asString(field(config, "expression")),
                        List.copyOf(referencesByIndex.values())));
            }
        }
    }

    /** meta.name, else the component type, else the positional fallback. */
    private static String componentName(JsonObject component, String fallbackName) {
        String name = asString(field(objectField(component, "meta"), "name"));
        if (name != null && !name.isBlank()) {
            return name;
        }
        String type = asString(field(component, "type"));
        if (type != null && !type.isBlank()) {
            return type;
        }
        return fallbackName == null || fallbackName.isBlank() ? ROOT_FALLBACK_NAME : fallbackName;
    }

    /**
     * {@code references} maps a placeholder index to its raw expression, normally as
     * an object ({@code {"1": "{view.params.udtPath}"}}); arrays are tolerated and
     * keyed by their position. Entries without a usable value are dropped.
     */
    private static Map<String, String> referenceEntries(JsonElement references) {
        if (references == null) {
            return Map.of();
        }

        Map<String, String> byIndex = new LinkedHashMap<>();
        if (references.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : references.getAsJsonObject().entrySet()) {
                String value = asString(entry.getValue());
                if (entry.getKey() != null && value != null) {
                    byIndex.put(entry.getKey(), value);
                }
            }
        } else if (references.isJsonArray()) {
            JsonArray array = references.getAsJsonArray();
            for (int i = 0; i < array.size(); i++) {
                String value = asString(array.get(i));
                if (value != null) {
                    byIndex.put(String.valueOf(i), value);
                }
            }
        } else {
            String value = asString(references);
            if (value != null) {
                byIndex.put("0", value);
            }
        }
        return byIndex;
    }

    private static JsonElement field(JsonObject object, String name) {
        return object == null ? null : object.get(name);
    }

    private static JsonObject objectField(JsonObject object, String name) {
        return asObject(field(object, name));
    }

    private static JsonArray arrayField(JsonObject object, String name) {
        JsonElement element = field(object, name);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }

    private static JsonObject asObject(JsonElement element) {
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    /** Primitive text value, JSON text for composite values, null otherwise. */
    private static String asString(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (element.isJsonPrimitive()) {
            return element.getAsString();
        }
        return element.toString();
    }

    private static boolean asBoolean(JsonElement element) {
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return false;
        }
        return element.getAsBoolean();
    }

    private static String displayPath(String viewPath) {
        return viewPath == null || viewPath.isBlank() ? UNKNOWN_VIEW : viewPath;
    }

    private static String messageOf(RuntimeException e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
