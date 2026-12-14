package com.zac.dataflowvisualizer.designer.scan;

import com.zac.dataflowvisualizer.common.model.GraphEdge;
import com.zac.dataflowvisualizer.common.model.GraphModel;
import com.zac.dataflowvisualizer.common.model.GraphNode;
import com.zac.dataflowvisualizer.common.model.ResourceKind;
import com.zac.dataflowvisualizer.common.model.SourceRef;
import com.zac.dataflowvisualizer.common.model.TagInfo;
import com.zac.dataflowvisualizer.common.model.UsageRecord;
import com.zac.dataflowvisualizer.common.model.UsageType;
import com.zac.dataflowvisualizer.designer.model.ScanHit;
import com.zac.dataflowvisualizer.designer.model.ScanResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Converts a scan result into the simple layered graph (source -> tag -> resources). */
public final class GraphBuilder {

    private static final int MAX_RESOURCE_NODES = 60;
    private static final int MAX_LABEL = 80;

    public static final String SOURCE_ID = "source";
    public static final String TAG_ID = "tag";
    public static final String RESOURCE_PREFIX = "res:";
    public static final String ROW_PREFIX = "row:";

    private GraphBuilder() {
    }

    public static GraphModel build(ScanResult result) {
        return build(result, true);
    }

    public static GraphModel build(ScanResult result, boolean groupByResource) {
        TagInfo tag = result.tag();
        if (tag == null) {
            return GraphModel.empty();
        }

        List<GraphNode> nodes = new ArrayList<>();
        List<GraphEdge> edges = new ArrayList<>();

        if (tag.source() != null && tag.source().isPresent()) {
            nodes.add(new GraphNode(SOURCE_ID,
                    truncate(sourceLabel(tag.source())), "source"));
            edges.add(new GraphEdge(SOURCE_ID, TAG_ID, tag.source().kind()));
        }

        nodes.add(new GraphNode(TAG_ID, truncate(tag.path()), "tag", tagDetail(tag)));

        if (groupByResource) {
            appendResourceNodes(result, nodes, edges);
        } else {
            appendHitNodes(result, nodes, edges);
        }

        return new GraphModel(nodes, edges);
    }

    private static void appendResourceNodes(ScanResult result, List<GraphNode> nodes,
                                           List<GraphEdge> edges) {
        Map<String, List<ScanHit>> byResource = new LinkedHashMap<>();
        for (ScanHit hit : result.hits()) {
            byResource.computeIfAbsent(hit.record().resourcePath(), k -> new ArrayList<>()).add(hit);
        }

        int count = 0;
        for (Map.Entry<String, List<ScanHit>> entry : byResource.entrySet()) {
            if (count++ >= MAX_RESOURCE_NODES) {
                nodes.add(new GraphNode("more", "+" + (byResource.size() - MAX_RESOURCE_NODES)
                        + " more resources", "resource"));
                break;
            }
            String path = entry.getKey();
            List<ScanHit> hits = entry.getValue();

            Map<String, List<ScanHit>> bindingsByProperty = new LinkedHashMap<>();
            Map<String, List<ScanHit>> consumersByProperty = new LinkedHashMap<>();
            List<ScanHit> other = new ArrayList<>();
            for (ScanHit hit : hits) {
                UsageRecord record = hit.record();
                if (isViewPropertyBinding(record)) {
                    bindingsByProperty
                            .computeIfAbsent(viewBindingProperty(record), k -> new ArrayList<>())
                            .add(hit);
                } else if (record.usageType() == UsageType.CUSTOM_PROPERTY_REFERENCE
                        && record.via() != null) {
                    consumersByProperty
                            .computeIfAbsent(record.via(), k -> new ArrayList<>())
                            .add(hit);
                } else {
                    other.add(hit);
                }
            }

            Map<String, String> bindingNodeIds = new LinkedHashMap<>();
            for (Map.Entry<String, List<ScanHit>> binding : bindingsByProperty.entrySet()) {
                String id = RESOURCE_PREFIX + path + "#bind:" + binding.getKey();
                bindingNodeIds.put(binding.getKey(), id);
                nodes.add(new GraphNode(id, truncate(displayName(path)),
                        nodeKind(binding.getValue().get(0).record().resourceKind()),
                        resourceDetail(path, binding.getValue())));
                edges.add(new GraphEdge(TAG_ID, id, summarize(binding.getValue())));
            }

            for (Map.Entry<String, List<ScanHit>> consumer : consumersByProperty.entrySet()) {
                String property = consumer.getKey();
                String id = RESOURCE_PREFIX + path + "#via:" + property;
                UsageRecord first = consumer.getValue().get(0).record();
                String detail = "via " + property
                        + (consumer.getValue().size() > 1
                        ? " · " + consumer.getValue().size() + " refs"
                        : "")
                        + (first.location() == null || first.location().isBlank()
                        ? ""
                        : " · " + first.location());
                nodes.add(new GraphNode(id, truncate(displayName(path)),
                        nodeKind(first.resourceKind()), truncate(detail, 84)));
                String from = bindingNodeIds.getOrDefault(property, TAG_ID);
                edges.add(new GraphEdge(from, id, "via " + property));
            }

            if (!other.isEmpty()) {
                String id = RESOURCE_PREFIX + path;
                nodes.add(new GraphNode(id, truncate(displayName(path)),
                        nodeKind(other.get(0).record().resourceKind()),
                        resourceDetail(path, other)));
                edges.add(new GraphEdge(TAG_ID, id, summarize(other)));
            }
        }
    }

    /** One node per evidence row; chain rows still connect through their binding. */
    private static void appendHitNodes(ScanResult result, List<GraphNode> nodes,
                                       List<GraphEdge> edges) {
        List<ScanHit> hits = result.hits();
        int limit = Math.min(hits.size(), MAX_RESOURCE_NODES);

        Map<String, String> bindingRowByKey = new LinkedHashMap<>();
        for (int i = 0; i < limit; i++) {
            UsageRecord record = hits.get(i).record();
            if (isViewPropertyBinding(record)) {
                bindingRowByKey.put(record.resourcePath() + "|" + viewBindingProperty(record),
                        ROW_PREFIX + i);
            }
        }

        for (int i = 0; i < limit; i++) {
            UsageRecord record = hits.get(i).record();
            String id = ROW_PREFIX + i;
            nodes.add(new GraphNode(id, truncate(displayName(record.resourcePath())),
                    nodeKind(record.resourceKind()), hitDetail(record)));
            if (record.usageType() == UsageType.CUSTOM_PROPERTY_REFERENCE
                    && record.via() != null) {
                String from = bindingRowByKey.get(record.resourcePath() + "|" + record.via());
                edges.add(new GraphEdge(from == null ? TAG_ID : from, id,
                        "via " + record.via()));
            } else {
                edges.add(new GraphEdge(TAG_ID, id, record.usageType().label()));
            }
        }
        if (hits.size() > limit) {
            nodes.add(new GraphNode("more", "+" + (hits.size() - limit) + " more usages",
                    "resource", "raise the resource cap to see them"));
        }
    }

    private static boolean isViewPropertyBinding(UsageRecord record) {
        if (record.resourceKind() != ResourceKind.PERSPECTIVE_VIEW) {
            return false;
        }
        UsageType type = record.usageType();
        if (type != UsageType.DIRECT_TAG_BINDING
                && type != UsageType.INDIRECT_TAG_BINDING
                && type != UsageType.TAG_EXPRESSION_BINDING) {
            return false;
        }
        return record.location() != null && record.location().startsWith("view :: ");
    }

    private static String viewBindingProperty(UsageRecord record) {
        return record.location().substring("view :: ".length());
    }

    private static String nodeKind(ResourceKind kind) {
        return switch (kind) {
            case PERSPECTIVE_VIEW -> "perspective";
            case VISION_WINDOW -> "vision-window";
            case VISION_TEMPLATE -> "vision-template";
            case NAMED_QUERY -> "named-query";
            case SCRIPT -> "script";
            case OTHER -> "resource";
        };
    }

    private static String hitDetail(UsageRecord record) {
        StringBuilder text = new StringBuilder(record.resourceKind().label());
        text.append(" · ").append(record.usageType().label());
        String location = record.location();
        if (location != null && !location.isBlank() && !location.equals(record.resourcePath())) {
            text.append(" · ").append(location);
        }
        return truncate(text.toString(), 84);
    }

    private static String summarize(List<ScanHit> hits) {
        Map<UsageType, Integer> counts = new LinkedHashMap<>();
        for (ScanHit hit : hits) {
            counts.merge(hit.record().usageType(), 1, Integer::sum);
        }
        if (counts.size() == 1) {
            Map.Entry<UsageType, Integer> only = counts.entrySet().iterator().next();
            return only.getValue() + " × " + only.getKey().label();
        }
        return hits.size() + " usages";
    }

    private static String resourceDetail(String resourcePath, List<ScanHit> hits) {
        if (hits.isEmpty()) {
            return "resource";
        }
        UsageRecord first = hits.get(0).record();
        StringBuilder text = new StringBuilder(first.resourceKind().label());
        text.append(" · ").append(summarize(hits));
        String location = first.location();
        if (hits.size() == 1 && location != null && !location.isBlank()
                && !location.equals(resourcePath)) {
            text.append(" · ").append(location);
        }
        return truncate(text.toString(), 84);
    }

    private static String tagDetail(TagInfo tag) {
        String type = tag.tagType() == null || tag.tagType().isBlank() ? "tag" : tag.tagType();
        String source = tag.valueSource() == null || tag.valueSource().isBlank()
                ? ""
                : " · " + tag.valueSource();
        return type + source;
    }

    private static String displayName(String resourcePath) {
        int typeSeparator = resourcePath.indexOf('/');
        if (typeSeparator > 0
                && resourcePath.substring(0, typeSeparator).indexOf('.') >= 0) {
            // Real resource path: moduleId/type/path -> path relative to the type.
            String rest = resourcePath.substring(typeSeparator + 1);
            int secondSlash = rest.indexOf('/');
            return secondSlash >= 0 && secondSlash + 1 < rest.length()
                    ? rest.substring(secondSlash + 1)
                    : rest;
        }
        // Search-provider paths use "owner / name" and carry no module prefix.
        return resourcePath;
    }

    private static String sourceLabel(SourceRef source) {
        String kind = source.kind() == null ? "" : source.kind().toUpperCase();
        if (SourceRef.OPC.equals(source.kind()) && source.server() != null) {
            return kind + ": " + source.server();
        }
        return kind + ": " + truncate(source.display());
    }

    private static String truncate(String text) {
        return truncate(text, MAX_LABEL);
    }

    private static String truncate(String text, int max) {
        String value = String.valueOf(text);
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }
}
