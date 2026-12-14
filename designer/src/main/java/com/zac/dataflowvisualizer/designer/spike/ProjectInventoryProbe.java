package com.zac.dataflowvisualizer.designer.spike;

import com.inductiveautomation.factorypmi.application.model.WindowInfo;
import com.inductiveautomation.ignition.common.resourcecollection.Resource;
import com.inductiveautomation.ignition.common.resourcecollection.ResourceType;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.project.DesignableProject;
import com.inductiveautomation.perspective.common.PerspectiveModule;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Enumerates every resource type in the active project, its data keys, and its
 * resource versions. This is the empirical answer to "what are the resource type
 * IDs and data keys for Perspective views and Vision windows/templates".
 */
final class ProjectInventoryProbe {

    private ProjectInventoryProbe() {
    }

    static void run(DesignerContext context, SpikeReport report) {
        report.section("Project resource inventory");
        DesignableProject project = context.getProject();
        if (project == null) {
            report.row("Resource types", SpikeReport.FAIL, "no active project");
            return;
        }

        List<Resource> effective = project.getResources();
        Map<String, TypeStats> byType = new TreeMap<>();
        for (Resource resource : effective) {
            ResourceType type = resource.getResourceType();
            String key = type.moduleId() + " / " + (type.typeId() == null ? "<unary>" : type.typeId());
            byType.computeIfAbsent(key, k -> new TypeStats()).add(resource);
        }

        if (byType.isEmpty()) {
            report.row("Resource types", SpikeReport.WARN, "project has no resources");
            return;
        }

        for (Map.Entry<String, TypeStats> entry : byType.entrySet()) {
            TypeStats stats = entry.getValue();
            report.row("Resource type", SpikeReport.NOTE,
                    entry.getKey()
                            + " — count=" + stats.count
                            + ", dataKeys=" + stats.dataKeys
                            + ", versions=" + stats.versions
                            + ", e.g. " + stats.samples);
        }

        reportNamedType(project, WindowInfo.RESOURCE_TYPE, "Vision windows", "window.bin / window.xml / thumbnail.png", report);
        reportPerspectiveViews(project, report);
        report.row("Inheritance", SpikeReport.NOTE,
                "effective=" + effective.size()
                        + ", allResources=" + project.getAllResources().size()
                        + " (difference = inherited or overridden entries)");
    }

    private static void reportNamedType(DesignableProject project, ResourceType type,
                                        String label, String expectedKeys, SpikeReport report) {
        List<Resource> resources = project.getResourcesOfType(type);
        Set<String> keys = new LinkedHashSet<>();
        for (Resource resource : resources) {
            keys.addAll(resource.getDataKeys());
        }
        report.row(label, resources.isEmpty() ? SpikeReport.WARN : SpikeReport.OK,
                "type=" + type.moduleId() + " / " + type.typeId()
                        + ", count=" + resources.size()
                        + ", keys=" + keys
                        + ", expected=" + expectedKeys);
    }

    private static void reportPerspectiveViews(DesignableProject project, SpikeReport report) {
        int views = 0;
        Set<String> keys = new LinkedHashSet<>();
        for (Resource resource : project.getResources()) {
            if (PerspectiveModule.MODULE_ID.equals(resource.getResourceType().moduleId())) {
                if (resource.getResourceType().typeId() != null
                        && resource.getResourceType().typeId().contains("view")) {
                    views++;
                    keys.addAll(resource.getDataKeys());
                }
            }
        }
        report.row("Perspective views",
                views == 0 ? SpikeReport.WARN : SpikeReport.OK,
                "module=" + PerspectiveModule.MODULE_ID
                        + ", view-like resources=" + views
                        + ", keys=" + keys);
    }

    private static final class TypeStats {
        int count;
        final Set<String> dataKeys = new LinkedHashSet<>();
        final Set<Integer> versions = new LinkedHashSet<>();
        final Set<String> samples = new LinkedHashSet<>();

        void add(Resource resource) {
            count++;
            dataKeys.addAll(resource.getDataKeys());
            versions.add(resource.getVersion());
            if (samples.size() < 3) {
                samples.add(resource.getResourcePath().toString());
            }
        }
    }
}
