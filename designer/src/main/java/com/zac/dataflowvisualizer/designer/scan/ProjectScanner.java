package com.zac.dataflowvisualizer.designer.scan;

import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.zac.dataflowvisualizer.common.TagPathVariants;
import com.zac.dataflowvisualizer.common.model.TagInfo;
import com.zac.dataflowvisualizer.common.model.UsageRecord;
import com.zac.dataflowvisualizer.designer.model.ScanHit;
import com.zac.dataflowvisualizer.designer.model.ScanOptions;
import com.zac.dataflowvisualizer.designer.model.ScanResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Runs the enabled scanners and assembles one result. */
public final class ProjectScanner {

    private ProjectScanner() {
    }

    public static ScanResult scan(DesignerContext context, String tagPathText, ScanOptions options) {
        long start = System.currentTimeMillis();
        List<String> warnings = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();

        TagInfo tag = null;
        try {
            tag = TagConfigReader.read(context, tagPathText);
        } catch (Exception e) {
            warnings.add("Tag config: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        String canonical = tag == null ? tagPathText : tag.path();
        List<String> variants = TagPathVariants.of(canonical);

        List<ScanHit> hits = new ArrayList<>();

        if (options.perspective()) {
            try {
                List<ScanHit> found = PerspectiveViewScanner.scan(context, variants, options, warnings);
                hits.addAll(found);
                counts.put(PerspectiveViewScanner.SCANNER, found.size());
            } catch (RuntimeException | LinkageError e) {
                warnings.add("Perspective scanner failed: " + e.getClass().getSimpleName()
                        + ": " + e.getMessage());
            }
        }

        if (options.vision()) {
            try {
                VisionBindingScanner.VisionScan visionScan =
                        VisionBindingScanner.scan(context, variants, options, warnings);
                hits.addAll(visionScan.hits());
                counts.put(VisionBindingScanner.SCANNER, visionScan.hits().size());

                if (visionScan.decoded() == 0 && visionScan.failed() > 0) {
                    // Structured decode unavailable on this project: keep the
                    // window-level text fallback rather than losing Vision entirely.
                    List<ScanHit> fallback =
                            VisionSearchScanner.scan(context, variants, options, warnings);
                    hits.addAll(fallback);
                    counts.put(VisionSearchScanner.SCANNER, fallback.size());
                    warnings.add("Vision: structured decode failed for every resource; "
                            + "used text-search fallback");
                } else if (visionScan.failed() > 0) {
                    warnings.add("Vision: " + visionScan.failed()
                            + " resource(s) could not be decoded");
                }
            } catch (RuntimeException | LinkageError e) {
                warnings.add("Vision scanner failed: " + e.getClass().getSimpleName()
                        + ": " + e.getMessage());
            }
        }

        if (options.searchProviders()) {
            try {
                List<ScanHit> found = SearchProviderScanner.scan(context, variants, options, warnings);
                hits.addAll(found);
                counts.put(SearchProviderScanner.SCANNER, found.size());
            } catch (RuntimeException | LinkageError e) {
                warnings.add("Search scanner failed: " + e.getClass().getSimpleName()
                        + ": " + e.getMessage());
            }
        }

        List<ScanHit> unique = dedupe(hits);
        unique.sort(Comparator
                .comparing((ScanHit hit) -> hit.record().resourceKind().ordinal())
                .thenComparing(hit -> hit.record().resourcePath())
                .thenComparing(hit -> hit.record().usageType().ordinal())
                .thenComparing(hit -> String.valueOf(hit.record().location())));

        long elapsed = System.currentTimeMillis() - start;
        return new ScanResult(tag, unique, warnings, counts, elapsed);
    }

    private static List<ScanHit> dedupe(List<ScanHit> hits) {
        Set<String> seen = new LinkedHashSet<>();
        List<ScanHit> out = new ArrayList<>();
        for (ScanHit hit : hits) {
            UsageRecord record = hit.record();
            String key = record.resourcePath() + "\u0000" + record.resourceKind()
                    + "\u0000" + record.usageType() + "\u0000" + record.location();
            if (seen.add(key)) {
                out.add(hit);
            }
        }
        return out;
    }
}
