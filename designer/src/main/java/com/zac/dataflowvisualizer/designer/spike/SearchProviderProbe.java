package com.zac.dataflowvisualizer.designer.spike;

import com.inductiveautomation.factorypmi.designer.search.VisionSearchProvider;
import com.inductiveautomation.factorypmi.designer.search.WhichWindows;
import com.inductiveautomation.ignition.common.gui.progress.TaskProgressListener;
import com.inductiveautomation.ignition.designer.findreplace.SearchObject;
import com.inductiveautomation.ignition.designer.findreplace.SearchProvider;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.zac.dataflowvisualizer.common.TagPathVariants;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Lists the registered Designer search providers and runs the Vision providers
 * over every window/template.
 *
 * <p>Two non-obvious requirements, read from the 8.3.11 provider bytecode:</p>
 * <ul>
 *   <li>{@code searchObjects} is a list of {@link WhichWindows}; null or empty
 *       defaults to {@code Open}. To search the whole project pass
 *       {@code WhichWindows.All}.</li>
 *   <li>{@code categories} must be the provider's own non-empty category list
 *       ({@code provider.getCategories()}); an empty collection short-circuits to
 *       an empty iterator, and {@code progress} must not be null
 *       ({@code TaskProgressListener.NO_OP}).</li>
 * </ul>
 */
final class SearchProviderProbe {

    private static final int MAX_OBJECTS = 20_000;
    private static final long TIME_BUDGET_NANOS = TimeUnit.SECONDS.toNanos(30);

    private SearchProviderProbe() {
    }

    static void run(DesignerContext context, String selectedTag, SpikeReport report) {
        report.section("Designer search providers");

        List<SearchProvider> providers = context.getSearchProviders();
        report.row("Search providers", SpikeReport.OK, providers.size() + " registered");
        for (SearchProvider provider : providers) {
            report.line("    " + provider.getId() + " — " + provider.getName()
                    + " (" + provider.getClass().getSimpleName() + ")");
        }

        List<String> variants = TagPathVariants.of(selectedTag);
        int providerHits = 0;

        for (String id : List.of(VisionSearchProvider.WINDOW_PROVIDER_ID,
                VisionSearchProvider.TEMPLATE_PROVIDER_ID)) {
            SearchProvider provider = context.getSearchProvider(id);
            if (provider == null) {
                report.row("Search provider " + id, SpikeReport.WARN, "not registered in this project");
                continue;
            }
            try {
                List<Object> categories = provider.getCategories();
                if (categories == null || categories.isEmpty()) {
                    report.row("Search provider " + id, SpikeReport.WARN,
                            "provider exposes no categories");
                    continue;
                }
                report.line("    " + id + " categories=" + categories.size()
                        + ", scope=" + WhichWindows.All);

                ProviderScan scan = scan(provider, categories, variants);
                providerHits += scan.matches;
                report.row("Search provider " + id,
                        scan.matches > 0 ? SpikeReport.MATCH : SpikeReport.OK,
                        "objects=" + scan.objects
                                + ", matches=" + scan.matches
                                + ", truncated=" + scan.truncated
                                + ", sample=" + scan.sample);
            } catch (RuntimeException e) {
                report.row("Search provider " + id, SpikeReport.FAIL,
                        e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }

        if (providerHits > 0) {
            report.row("Search fallback", SpikeReport.MATCH,
                    "Vision providers returned " + providerHits + " text-level hit(s) for the selected tag");
        }
    }

    private static ProviderScan scan(SearchProvider provider, List<Object> categories,
                                     List<String> variants) {
        ProviderScan scan = new ProviderScan();
        long deadline = System.nanoTime() + TIME_BUDGET_NANOS;

        Iterator<SearchObject> iterator = provider.retrieveSearchableObjects(
                categories, List.of(WhichWindows.All), TaskProgressListener.NO_OP);
        if (iterator == null) {
            scan.truncated = true;
            return scan;
        }

        while (iterator.hasNext()) {
            if (scan.objects >= MAX_OBJECTS || System.nanoTime() > deadline) {
                scan.truncated = true;
                break;
            }
            SearchObject object = iterator.next();
            scan.objects++;
            if (object == null) {
                continue;
            }
            String text;
            try {
                text = object.getText();
            } catch (RuntimeException e) {
                continue;
            }
            if (text == null) {
                continue;
            }
            for (String variant : variants) {
                if (TagPathVariants.isExactOccurrence(text, variant)) {
                    scan.matches++;
                    if (scan.sample == null) {
                        scan.sample = object.getOwnerName() + " / " + object.getName();
                    }
                    break;
                }
            }
        }
        return scan;
    }

    private static final class ProviderScan {
        int objects;
        int matches;
        boolean truncated;
        String sample;
    }
}
