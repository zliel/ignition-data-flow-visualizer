package com.zac.dataflowvisualizer.common.perspective;

import com.inductiveautomation.ignition.common.gson.JsonElement;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Statically resolves Perspective tag bindings read by
 * {@link PerspectiveBindingParser} where the tag path is not written out in full.
 *
 * <p>Indirect bindings are templates such as {@code "{1}/Tag"}; each numeric
 * placeholder is filled from the binding's reference map, which either names a
 * literal tag path or points at a view parameter ({@code {view.params.NAME}})
 * whose default value is substituted. Expression bindings carry no tag path of
 * their own, so they are scanned for literal tag path tokens.</p>
 *
 * <p>Resolution is deliberately conservative: when any placeholder cannot be
 * resolved the resulting tag path is {@code null} rather than a partial path,
 * because a partial path would produce false matches in tag usage scans.</p>
 */
public final class PerspectiveIndirectResolver {

    private static final String TAG_BINDING_TYPE = "tag";
    private static final String INDIRECT_MODE = "indirect";
    private static final String EXPRESSION_MODE = "expression";

    /** Numeric placeholder inside an indirect tag path template, e.g. {@code {1}}. */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d+)}");

    /** A reference that points at a view parameter, optionally with a suffix. */
    private static final Pattern PARAM_EXPRESSION =
            Pattern.compile("^\\{view\\.params\\.([^.{}\\s]+)(?:\\.[^{}\\s]*)?}$");

    /** Literal tag path inside an expression, e.g. {@code [default]Area/Path}. */
    private static final Pattern EXPRESSION_TAG_TOKEN = Pattern.compile("\\[[^\\]]+][^\\s\"',(){}]*");

    private PerspectiveIndirectResolver() {
    }

    /**
     * One tag binding with its statically known tag path, in view document order.
     *
     * @param viewPath        the view path handed to
     *                        {@link PerspectiveBindingParser#parse(String, String)}
     * @param componentPath   component path from the parser, e.g. {@code root / Label}
     * @param propertyPath    bound property path, e.g. {@code props.text}
     * @param mode            binding mode as written in the view (may be null)
     * @param rawTagPath      tag path or template verbatim from the binding
     * @param resolvedTagPath fully resolved tag path, or null when it cannot be
     *                        determined statically
     * @param parameterNames  view parameters the binding depends on, in first-use order
     * @param bidirectional   whether the binding is bidirectional
     */
    public record ResolvedBinding(String viewPath, String componentPath, String propertyPath,
                                  String mode, String rawTagPath, String resolvedTagPath,
                                  java.util.List<String> parameterNames, boolean bidirectional) {
    }

    /**
     * Resolves every tag binding in the view. Non-tag bindings are omitted; a
     * blank or null view yields an empty list. Invalid JSON is reported by the
     * parser as {@link IllegalArgumentException}.
     */
    public static java.util.List<ResolvedBinding> resolve(String viewJson, String viewPath) {
        List<PerspectiveBindingParser.BindingHit> hits =
                PerspectiveBindingParser.parse(viewJson, viewPath);
        if (hits.isEmpty()) {
            return List.of();
        }

        Map<String, String> params = viewParameters(viewJson);
        List<ResolvedBinding> resolved = new ArrayList<>(hits.size());
        for (PerspectiveBindingParser.BindingHit hit : hits) {
            if (!isTagBinding(hit)) {
                continue;
            }

            String mode = hit.mode() == null ? "" : hit.mode().trim();
            String rawTagPath = hit.tagPath();
            String resolvedTagPath;
            List<String> parameterNames;
            if (isExpressionMode(mode)) {
                resolvedTagPath = expressionTagPath(rawTagPath);
                parameterNames = List.of();
            } else if (INDIRECT_MODE.equalsIgnoreCase(mode)) {
                IndirectResult indirect = resolveIndirect(
                        rawTagPath, hit.referencesByIndex(), params);
                resolvedTagPath = indirect.tagPath();
                parameterNames = indirect.parameterNames();
            } else {
                // Direct bindings (and tag bindings without a mode) already carry
                // their full path.
                resolvedTagPath = blankToNull(rawTagPath);
                parameterNames = List.of();
            }

            resolved.add(new ResolvedBinding(viewPath, hit.componentPath(), hit.propertyPath(),
                    hit.mode(), rawTagPath, resolvedTagPath, parameterNames,
                    hit.bidirectional()));
        }
        return List.copyOf(resolved);
    }

    private static boolean isTagBinding(PerspectiveBindingParser.BindingHit hit) {
        String type = hit.bindingType();
        return type != null && TAG_BINDING_TYPE.equalsIgnoreCase(type.trim());
    }

    private static boolean isExpressionMode(String mode) {
        return EXPRESSION_MODE.equalsIgnoreCase(mode) || "expr".equalsIgnoreCase(mode);
    }

    /** Outcome of expanding one indirect template. */
    private record IndirectResult(String tagPath, List<String> parameterNames) {
    }

    /**
     * Expands every {@code {N}} placeholder. A null result means at least one
     * placeholder had no usable replacement; no partial path is emitted.
     */
    private static IndirectResult resolveIndirect(String template,
                                                  Map<String, String> referencesByIndex,
                                                  Map<String, String> params) {
        if (template == null || template.isBlank()) {
            return new IndirectResult(null, List.of());
        }

        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder expanded = new StringBuilder(template.length());
        Set<String> parameterNames = new LinkedHashSet<>();
        boolean complete = true;
        int last = 0;
        while (matcher.find()) {
            expanded.append(template, last, matcher.start());
            last = matcher.end();

            String replacement = replacementFor(
                    referencesByIndex.get(matcher.group(1)), params, parameterNames);
            if (replacement == null) {
                complete = false;
            } else {
                expanded.append(replacement);
            }
        }
        expanded.append(template, last, template.length());

        return new IndirectResult(
                complete ? blankToNull(expanded.toString()) : null,
                List.copyOf(parameterNames));
    }

    /**
     * The text substituted for one placeholder, or null when the reference is
     * missing, does not name a literal path, or names a parameter without a
     * non-blank string default. Parameter names are recorded even when the
     * placeholder stays unresolved.
     */
    private static String replacementFor(String reference, Map<String, String> params,
                                         Set<String> parameterNames) {
        if (reference == null || reference.isBlank()) {
            return null;
        }

        String trimmed = reference.trim();
        if (isLiteralTagPath(trimmed)) {
            return blankToNull(stripWrapping(trimmed));
        }

        Matcher param = PARAM_EXPRESSION.matcher(trimmed);
        if (param.matches()) {
            String name = param.group(1);
            parameterNames.add(name);
            return blankToNull(params.get(name));
        }

        return null;
    }

    private static boolean isLiteralTagPath(String reference) {
        return reference.startsWith("[") || reference.contains("/");
    }

    /** Removes surrounding quotes and/or braces, e.g. {@code "{[default]A/B}"}. */
    private static String stripWrapping(String value) {
        String result = value.trim();
        boolean stripped = true;
        while (stripped && result.length() >= 2) {
            stripped = false;
            char first = result.charAt(0);
            char lastChar = result.charAt(result.length() - 1);
            if ((first == '"' && lastChar == '"')
                    || (first == '\'' && lastChar == '\'')
                    || (first == '{' && lastChar == '}')) {
                result = result.substring(1, result.length() - 1).trim();
                stripped = true;
            }
        }
        return result;
    }

    /**
     * The single distinct literal tag path in an expression, or null when the
     * expression contains none or more than one.
     */
    private static String expressionTagPath(String expression) {
        if (expression == null || expression.isBlank()) {
            return null;
        }

        Matcher matcher = EXPRESSION_TAG_TOKEN.matcher(expression);
        Set<String> tokens = new LinkedHashSet<>();
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        return tokens.size() == 1 ? tokens.iterator().next() : null;
    }

    /** Top-level {@code params} defaults that are non-blank strings, in document order. */
    private static Map<String, String> viewParameters(String viewJson) {
        JsonObject view = parseObject(viewJson);
        if (view == null) {
            return Map.of();
        }

        JsonElement params = view.get("params");
        if (params == null || !params.isJsonObject()) {
            return Map.of();
        }

        Map<String, String> defaults = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : params.getAsJsonObject().entrySet()) {
            JsonElement value = entry.getValue();
            if (entry.getKey() == null || value == null || !value.isJsonPrimitive()
                    || !value.getAsJsonPrimitive().isString()) {
                continue;
            }
            String text = value.getAsString();
            if (text != null && !text.isBlank()) {
                defaults.put(entry.getKey(), text);
            }
        }
        return Collections.unmodifiableMap(defaults);
    }

    /** The parser has already validated the document, so this never throws. */
    private static JsonObject parseObject(String viewJson) {
        try {
            JsonElement parsed = JsonParser.parseString(viewJson);
            return parsed != null && parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
