package com.zac.dataflowvisualizer.common;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Textual forms a tag path can take inside project resources, plus boundary-safe
 * occurrence matching.
 *
 * <p>Phase 0 only uses this to keep the spike honest: a substring hit is not a
 * usage. {@code [default]Area/MyNewTag} must not match
 * {@code [default]Area/MyNewTagBackup}.</p>
 */
public final class TagPathVariants {

    private TagPathVariants() {
    }

    /** Returns the search variants for a canonical tag path, in preference order. */
    public static List<String> of(String canonical) {
        String base = canonical == null ? "" : canonical.trim();
        if (base.isEmpty()) {
            return List.of();
        }

        LinkedHashSet<String> variants = new LinkedHashSet<>();
        variants.add(base);

        String providerStripped = stripProvider(base);
        if (providerStripped != null) {
            variants.add(providerStripped);
        }

        // Property variants: "[default]A/T" and "[default]A/T.value" are both
        // references to the same tag.
        for (String form : new ArrayList<>(variants)) {
            String withoutProperty = stripValueProperty(form);
            if (withoutProperty != null) {
                variants.add(withoutProperty);
            } else {
                variants.add(form + ".value");
            }
        }

        return List.copyOf(variants);
    }

    /** True when {@code needle} occurs in {@code haystack} as a whole path token. */
    public static boolean isExactOccurrence(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isEmpty()) {
            return false;
        }
        int from = 0;
        while (true) {
            int idx = haystack.indexOf(needle, from);
            if (idx < 0) {
                return false;
            }
            int end = idx + needle.length();
            boolean leftOk = idx == 0 || !isNameChar(haystack.charAt(idx - 1));
            boolean rightOk = end == haystack.length() || !isNameContinuation(haystack.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            from = idx + 1;
        }
    }

    /** Number of boundary-safe occurrences, used for evidence counts. */
    public static int countExactOccurrences(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isEmpty()) {
            return 0;
        }
        int count = 0;
        int from = 0;
        while (true) {
            int idx = haystack.indexOf(needle, from);
            if (idx < 0) {
                return count;
            }
            int end = idx + needle.length();
            boolean leftOk = idx == 0 || !isNameChar(haystack.charAt(idx - 1));
            boolean rightOk = end == haystack.length() || !isNameContinuation(haystack.charAt(end));
            if (leftOk && rightOk) {
                count++;
            }
            from = idx + 1;
        }
    }

    private static String stripProvider(String path) {
        if (!path.startsWith("[")) {
            return null;
        }
        int close = path.indexOf(']');
        if (close <= 0) {
            return null;
        }
        // Ignition's canonical form is "[default]Area/Tag" — no separator after
        // the provider bracket. Accept an optional slash for hand-written paths.
        String rest = path.substring(close + 1);
        if (rest.startsWith("/")) {
            rest = rest.substring(1);
        }
        return rest.isEmpty() ? null : rest;
    }

    private static String stripValueProperty(String path) {
        if (path.toLowerCase(Locale.ROOT).endsWith(".value")) {
            return path.substring(0, path.length() - ".value".length());
        }
        return null;
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static boolean isNameContinuation(char c) {
        // A following '/' means the match is a folder prefix, not this tag.
        return isNameChar(c) || c == '/';
    }
}
