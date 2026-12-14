package com.zac.dataflowvisualizer.designer.ui;

import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.navtree.model.AbstractNavTreeNode;
import com.inductiveautomation.ignition.designer.navtree.model.AbstractResourceNavTreeNode;
import com.zac.dataflowvisualizer.designer.model.ScanHit;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Set;

/** Opens a scan hit in the Designer: search hits via their own locate, resources via the project browser. */
public final class LocateService {

    private static final int MAX_NODES = 5000;

    private final DesignerContext context;

    public LocateService(DesignerContext context) {
        this.context = context;
    }

    /** Must be called on the EDT. Returns false when no locate path exists. */
    public boolean locate(ScanHit hit) {
        if (hit == null) {
            return false;
        }
        if (hit.locator() != null) {
            try {
                hit.locator().run();
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        }
        return selectResource(hit.record().resourcePath());
    }

    private boolean selectResource(String resourcePath) {
        String target = String.valueOf(resourcePath);
        AbstractNavTreeNode root;
        try {
            root = context.getProjectBrowserRoot();
        } catch (RuntimeException e) {
            return false;
        }
        AbstractResourceNavTreeNode node = find(root, target);
        if (node == null) {
            return false;
        }
        node.onSelected();
        node.onDoubleClick();
        return true;
    }

    private AbstractResourceNavTreeNode find(AbstractNavTreeNode root, String target) {
        if (root == null) {
            return null;
        }
        Set<AbstractNavTreeNode> seen =
                Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<AbstractNavTreeNode> queue = new ArrayDeque<>();
        queue.add(root);
        seen.add(root);

        int visited = 0;
        while (!queue.isEmpty() && visited++ < MAX_NODES) {
            AbstractNavTreeNode node = queue.removeFirst();
            if (node instanceof AbstractResourceNavTreeNode resourceNode) {
                try {
                    if (target.equals(String.valueOf(resourceNode.getResourcePath()))) {
                        return resourceNode;
                    }
                } catch (RuntimeException ignored) {
                    // Restricted resources can throw while resolving an id.
                }
            }
            int children = node.getChildCount();
            for (int i = 0; i < children; i++) {
                AbstractNavTreeNode child = node.getChildAt(i);
                if (child != null && seen.add(child)) {
                    queue.addLast(child);
                }
            }
        }
        return null;
    }
}
