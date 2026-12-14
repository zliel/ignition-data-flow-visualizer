package com.zac.dataflowvisualizer.designer.model;

import com.zac.dataflowvisualizer.common.model.TagInfo;
import java.util.List;
import java.util.Map;

/** Everything one scan produced. */
public record ScanResult(
        TagInfo tag,
        List<ScanHit> hits,
        List<String> warnings,
        Map<String, Integer> scannerCounts,
        long durationMs) {

    public boolean hasTag() {
        return tag != null;
    }
}
