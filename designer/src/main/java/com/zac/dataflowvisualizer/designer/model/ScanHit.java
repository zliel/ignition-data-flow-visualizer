package com.zac.dataflowvisualizer.designer.model;

import com.zac.dataflowvisualizer.common.model.UsageRecord;

/**
 * One scan result plus the action that opens its source in the Designer.
 *
 * <p>The locator is optional: search-provider hits carry their
 * {@code SearchObject.locate()} call; structured resource hits are resolved to a
 * project-browser node by the UI at click time.</p>
 */
public record ScanHit(UsageRecord record, Runnable locator) {

    public boolean canLocate() {
        return locator != null;
    }
}
