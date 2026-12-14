package com.zac.dataflowvisualizer.common.perspective;

import com.inductiveautomation.ignition.common.gson.JsonArray;
import com.inductiveautomation.ignition.common.gson.JsonElement;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import com.inductiveautomation.ignition.common.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Finds tag-path-like strings stored in Perspective parameters.
 *
 * <p>Two shapes matter for pass-through analysis:</p>
 * <ul>
 *   <li>an embedded view component: {@code props.viewPath} plus
 *       {@code props.params.*}</li>
 *   <li>a flex repeater: {@code props.instances[*].viewPath} plus each
 *       instance's {@code params.*}</li>
 * </ul>
 *
 * <p>Only string leaves are returned; the caller decides whether a value is the
 * selected tag. Values are not evaluated — a parameter holding an expression or
 * a binding is not a literal pass-through.</p>
 */
public final class PerspectiveParameterPassParser {

    private static final String PATH_SEPARATOR = " / ";
    private static final String ROOT_FALLBACK_NAME = "root";

    private PerspectiveParameterPassParser() {
    }

    /**
     * @param componentPath   component name chain, same convention as the binding parser
     * @param propertyPath    e.g. {@code props.params.tagPath} or
     *                        {@code props.instances[0].params.tagPath}
     * @param value           the raw string value
     * @param targetViewPath  embedded/repeater view path when this is a view instance, else null
     */
    public record ParameterValue(String componentPath, String propertyPath, String value,
                                 String targetViewPath) {
    }

    public static List<ParameterValue> parse(String viewJson, String viewPath) {
        if (viewJson == null || viewJson.isBlank()) {
            return List.of();
        }

        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(viewJson);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(
                    "Invalid Perspective view JSON for " + viewPath + ": " + e.getMessage(), e);
        }
        if (parsed == null || !parsed.isJsonObject()) {
            throw new IllegalArgumentException(
                    "Invalid Perspective view JSON for " + viewPath
                            + ": expected a JSON object at the view root");
        }

        JsonObject view = parsed.getAsJsonObject();
        JsonObject root = view.get("root") instanceof JsonObject r ? r : view;
        List<ParameterValue> out = new ArrayList<>();
        collectComponent(root, null, ROOT_FALLBACK_NAME, out);
        return List.copyOf(out);
    }

    private static void collectComponent(JsonObject component, String parentPath,
                                         String fallbackName, List<ParameterValue> out) {
        String componentPath = parentPath == null
                ? componentName(component, fallbackName)
                : parentPath + PATH_SEPARATOR + componentName(component, fallbackName);

        JsonObject props = asObject(component.get("props"));
        if (props != null) {
            collectProps(componentPath, props, out);
        }

        JsonArray children = component.get("children") instanceof JsonArray array ? array : null;
        if (children == null) {
            return;
        }
        for (int i = 0; i < children.size(); i++) {
            JsonObject child = asObject(children.get(i));
            if (child != null) {
                collectComponent(child, componentPath, "child[" + i + "]", out);
            }
        }
    }

    private static void collectProps(String componentPath, JsonObject props,
                                     List<ParameterValue> out) {
        String targetView = asString(props.get("viewPath"));
        JsonObject params = asObject(props.get("params"));
        if (params != null) {
            collectStrings(componentPath, "props.params", params, targetView, out);
        }

        JsonArray instances = props.get("instances") instanceof JsonArray array ? array : null;
        if (instances == null) {
            return;
        }
        for (int i = 0; i < instances.size(); i++) {
            JsonObject instance = asObject(instances.get(i));
            if (instance == null) {
                continue;
            }
            String instanceView = asString(instance.get("viewPath"));
            JsonObject instanceParams = asObject(instance.get("params"));
            if (instanceParams != null) {
                collectStrings(componentPath, "props.instances[" + i + "].params",
                        instanceParams, instanceView != null ? instanceView : targetView, out);
            }
        }
    }

    private static void collectStrings(String componentPath, String prefix, JsonObject object,
                                       String targetView, List<ParameterValue> out) {
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            String path = prefix + "." + entry.getKey();
            JsonElement value = entry.getValue();
            if (value != null && value.isJsonObject()) {
                collectStrings(componentPath, path, value.getAsJsonObject(), targetView, out);
            } else {
                String text = asString(value);
                if (text != null && !text.isBlank()) {
                    out.add(new ParameterValue(componentPath, path, text, targetView));
                }
            }
        }
    }

    private static String componentName(JsonObject component, String fallbackName) {
        String name = asString(asObject(component.get("meta")) != null
                ? asObject(component.get("meta")).get("name")
                : null);
        if (name != null && !name.isBlank()) {
            return name;
        }
        String type = asString(component.get("type"));
        if (type != null && !type.isBlank()) {
            return type;
        }
        return fallbackName == null || fallbackName.isBlank() ? ROOT_FALLBACK_NAME : fallbackName;
    }

    private static JsonObject asObject(JsonElement element) {
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String asString(JsonElement element) {
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        return primitive.isString() ? primitive.getAsString() : null;
    }
}
