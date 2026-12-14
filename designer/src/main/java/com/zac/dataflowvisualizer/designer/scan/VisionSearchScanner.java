package com.zac.dataflowvisualizer.designer.scan;

import com.inductiveautomation.factorypmi.designer.search.VisionSearchProvider;
import com.inductiveautomation.factorypmi.designer.search.WhichWindows;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Window/template level Vision scan through the Designer search providers.
 *
 * <p>Call contract (8.3.11): categories must come from the provider, the scope
 * list must be {@code WhichWindows.All} to include unopened windows, and the
 * progress listener must not be null. Passing null for the scope silently means
 * "open windows only".</p>
 */
public final class VisionSearchScanner {

    public static final String SCANNER = "vision";

    private static final int MAX_OBJECTS_PER_PROVIDER = 20_000;

    private VisionSearchScanner() {
    }

    public static List<ScanHit> scan(DesignerContext context, List<String> variants,
                                     ScanOptions options, List<String> warnings) {
        Map<String, ResourceKind> providers = new LinkedHashMap<>();
        providers.put(VisionSearchProvider.WINDOW_PROVIDER_ID, ResourceKind.VISION_WINDOW);
        providers.put(VisionSearchProvider.TEMPLATE_PROVIDER_ID, ResourceKind.VISION_TEMPLATE);

        List<ScanHit> hits = new ArrayList<>();
        long deadline = System.nanoTime()
                + Duration.ofSeconds(Math.max(5, options.timeBudgetSeconds())).toNanos();

        for (Map.Entry<String, ResourceKind> entry : providers.entrySet()) {
            SearchProvider provider = context.getSearchProvider(entry.getKey());
            if (provider == null) {
                warnings.add("Vision: provider " + entry.getKey() + " is not registered");
                continue;
            }
            try {
                scanProvider(provider, entry.getValue(), variants, hits, warnings, deadline);
            } catch (RuntimeException e) {
                warnings.add("Vision: " + entry.getKey() + " failed: "
                        + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
        return hits;
    }

    private static void scanProvider(SearchProvider provider, ResourceKind kind,
                                     List<String> variants, List<ScanHit> hits,
                                     List<String> warnings, long deadline) {
        List<Object> categories = provider.getCategories();
        if (categories == null || categories.isEmpty()) {
            warnings.add("Vision: " + provider.getId() + " exposes no categories");
            return;
        }

        Set<String> seen = new HashSet<>();
        Iterator<SearchObject> iterator = provider.retrieveSearchableObjects(
                categories, List.of(WhichWindows.All), TaskProgressListener.NO_OP);
        if (iterator == null) {
            return;
        }

        int scanned = 0;
        int matches = 0;
        while (iterator.hasNext()) {
            if (scanned++ >= MAX_OBJECTS_PER_PROVIDER || System.nanoTime() > deadline) {
                warnings.add("Vision: " + provider.getId() + " stopped after " + scanned
                        + " object(s)");
                break;
            }
            SearchObject object = iterator.next();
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
            String key = object.getOwnerName() + "\u0000" + object.getName();
            if (!seen.add(key)) {
                continue;
            }
            matches++;
            String location = object.getOwnerName() + " / " + object.getName();
            hits.add(new ScanHit(
                    new UsageRecord(location, kind, UsageType.TEXT_MATCH,
                            Confidence.TEXT_MATCH, location, line, SCANNER),
                    object::locate));
        }
        if (scanned == 0) {
            warnings.add("Vision: " + provider.getId() + " returned no searchable objects");
        }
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
                // The raw text may contain the path without line structure.
                line = text.substring(Math.max(0, index - 60),
                        Math.min(text.length(), index + variant.length() + 60)).trim();
            }
            return line.length() > 200 ? line.substring(0, 200) + "…" : line;
        }
        return null;
    }
}
