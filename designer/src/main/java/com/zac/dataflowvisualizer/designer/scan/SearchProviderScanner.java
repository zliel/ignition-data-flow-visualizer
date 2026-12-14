package com.zac.dataflowvisualizer.designer.scan;

import com.inductiveautomation.factorypmi.designer.search.VisionSearchProvider;
import com.inductiveautomation.ignition.common.gui.progress.TaskProgressListener;
import com.inductiveautomation.ignition.designer.findreplace.SearchObject;
import com.inductiveautomation.ignition.designer.findreplace.SearchProvider;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.zac.dataflowvisualizer.common.TagPathVariants;
import com.zac.dataflowvisualizer.common.model.Confidence;
import com.zac.dataflowvisualizer.common.model.ResourceKind;
import com.zac.dataflowvisualizer.common.model.UsageRecord;
import com.zac.dataflowvisualizer.common.model.UsageType;
import com.zac.dataflowvisualizer.designer.model.ScanHit;
import com.zac.dataflowvisualizer.designer.model.ScanOptions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Cross-provider fallback scan: finds text-level mentions in scripts, named
 * queries, SQL Bridge groups, WebDev resources, and (when the structured
 * Perspective scanner is off) views.
 *
 * <p>Deliberately skips the tag provider (that is the selected tag itself), both
 * Vision providers (handled structurally at window level), and style classes
 * (they cannot reference tags).</p>
 */
public final class SearchProviderScanner {

    public static final String SCANNER = "search";

    private static final int MAX_OBJECTS = 50_000;

    private SearchProviderScanner() {
    }

    public static List<ScanHit> scan(DesignerContext context, List<String> variants,
                                     ScanOptions options, List<String> warnings) {
        List<ScanHit> hits = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        long deadline = System.nanoTime()
                + Duration.ofSeconds(Math.max(5, options.timeBudgetSeconds())).toNanos();
        int total = 0;

        for (SearchProvider provider : context.getSearchProviders()) {
            if (!isCandidate(provider, options)) {
                continue;
            }
            if (System.nanoTime() > deadline) {
                warnings.add("Search: time budget reached before " + provider.getId());
                break;
            }

            List<Object> categories = provider.getCategories();
            Iterator<SearchObject> iterator;
            try {
                iterator = provider.retrieveSearchableObjects(
                        categories, null, TaskProgressListener.NO_OP);
            } catch (RuntimeException e) {
                warnings.add("Search: " + provider.getId() + " failed: "
                        + e.getClass().getSimpleName() + ": " + e.getMessage());
                continue;
            }
            if (iterator == null) {
                continue;
            }

            ResourceKind kind = kindOf(provider);
            int providerMatches = 0;
            while (iterator.hasNext() && total < MAX_OBJECTS) {
                if (System.nanoTime() > deadline) {
                    warnings.add("Search: time budget reached inside " + provider.getId());
                    break;
                }
                SearchObject object = iterator.next();
                total++;
                if (object == null) {
                    continue;
                }
                String text;
                try {
                    text = object.getText();
                } catch (RuntimeException e) {
                    continue;
                }
                String line = matchingLine(text, variants);
                if (line == null) {
                    continue;
                }
                String key = provider.getId() + "\u0000" + object.getOwnerName()
                        + "\u0000" + object.getName();
                if (!seen.add(key)) {
                    continue;
                }
                providerMatches++;
                String location = object.getOwnerName() + " / " + object.getName();
                hits.add(new ScanHit(
                        new UsageRecord(location, kind, UsageType.TEXT_MATCH,
                                Confidence.TEXT_MATCH, location,
                                provider.getName() + ": " + line, SCANNER),
                        object::locate));
            }
            if (providerMatches > 0) {
                // Counts are reported through ScanResult.scannerCounts; warnings
                // stay reserved for actual problems.
            }
        }
        return hits;
    }

    private static boolean isCandidate(SearchProvider provider, ScanOptions options) {
        String id = String.valueOf(provider.getId());
        if ("ignition.tags".equals(id)) {
            return false;
        }
        if (VisionSearchProvider.WINDOW_PROVIDER_ID.equals(id)
                || VisionSearchProvider.TEMPLATE_PROVIDER_ID.equals(id)) {
            return false;
        }
        if ("ViewSearchProvider".equals(provider.getClass().getSimpleName())) {
            // The structured Perspective scanner covers views; only fall back to
            // the text provider when that scanner is disabled. Matching on the
            // class name avoids a compile dependency on perspective-designer.
            return !options.perspective();
        }
        String simpleName = provider.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        return !simpleName.contains("styles");
    }

    private static ResourceKind kindOf(SearchProvider provider) {
        String id = String.valueOf(provider.getId()).toLowerCase(Locale.ROOT);
        String name = provider.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        if ("viewsearchprovider".equals(name)) {
            return ResourceKind.PERSPECTIVE_VIEW;
        }
        if (id.contains("namedquer") || name.contains("namedquery")) {
            return ResourceKind.NAMED_QUERY;
        }
        if (id.contains("script") || name.contains("script")) {
            return ResourceKind.SCRIPT;
        }
        return ResourceKind.OTHER;
    }

    private static String matchingLine(String text, List<String> variants) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        for (String variant : variants) {
            int index = text.indexOf(variant);
            if (index < 0) {
                continue;
            }
            int start = text.lastIndexOf('\n', index);
            int end = text.indexOf('\n', index);
            String line = text.substring(start < 0 ? 0 : start + 1,
                    end < 0 ? text.length() : end).trim();
            if (!TagPathVariants.isExactOccurrence(line, variant)) {
                line = text.substring(Math.max(0, index - 60),
                        Math.min(text.length(), index + variant.length() + 60)).trim();
            }
            return line.length() > 200 ? line.substring(0, 200) + "…" : line;
        }
        return null;
    }
}
