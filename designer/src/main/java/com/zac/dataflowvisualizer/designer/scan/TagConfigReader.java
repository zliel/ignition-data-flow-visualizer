package com.zac.dataflowvisualizer.designer.scan;

import com.inductiveautomation.ignition.client.tags.model.ClientTagManager;
import com.inductiveautomation.ignition.common.config.BoundPropertySet;
import com.inductiveautomation.ignition.common.config.PropertyValue;
import com.inductiveautomation.ignition.common.tags.config.TagConfigurationModel;
import com.inductiveautomation.ignition.common.tags.model.TagPath;
import com.inductiveautomation.ignition.common.tags.paths.parser.TagPathParser;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.zac.dataflowvisualizer.common.model.SourceRef;
import com.zac.dataflowvisualizer.common.model.TagInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Reads the selected tag's configuration and parses its upstream source. */
public final class TagConfigReader {

    private static final int MAX_PROPERTIES = 80;

    private TagConfigReader() {
    }

    public static TagInfo read(DesignerContext context, String tagPathText) throws Exception {
        TagPath path = TagPathParser.parseSafe(tagPathText);
        if (path == null) {
            throw new IllegalArgumentException("Could not parse tag path: " + tagPathText);
        }

        ClientTagManager tagManager = context.getTagManager();
        if (tagManager == null) {
            throw new IllegalStateException("ClientTagManager is not available");
        }

        CompletableFuture<List<TagConfigurationModel>> future =
                tagManager.getTagConfigsAsync(List.of(path), false, false);
        List<TagConfigurationModel> models = future.get(20, TimeUnit.SECONDS);
        if (models == null || models.isEmpty() || models.get(0) == null) {
            throw new IllegalStateException("No configuration returned for " + path.toStringFull());
        }

        TagConfigurationModel model = models.get(0);
        Map<String, Object> props = properties(model.getTagProperties());
        String valueSource = text(props.get("valueSource"));
        String tagType = String.valueOf(model.getType());

        SourceRef source = source(valueSource, props);
        return new TagInfo(path.toStringFull(), tagType, valueSource, source, describe(props));
    }

    private static Map<String, Object> properties(BoundPropertySet set) {
        Map<String, Object> props = new LinkedHashMap<>();
        if (set == null) {
            return props;
        }
        for (PropertyValue value : set.getValues()) {
            props.put(value.getProperty().getName(), value.getValue());
        }
        return props;
    }

    private static SourceRef source(String valueSource, Map<String, Object> props) {
        String kind = valueSource == null ? "" : valueSource.toLowerCase(Locale.ROOT);
        return switch (kind) {
            case SourceRef.OPC -> new SourceRef(SourceRef.OPC,
                    text(props.get("opcServer")), text(props.get("opcItemPath")), null, null, null);
            case "expression" -> new SourceRef(SourceRef.EXPRESSION, null, null, null,
                    text(props.get("expression")), null);
            case "query" -> new SourceRef(SourceRef.QUERY, null, null, null, null,
                    text(props.get("query")));
            case "reference", "derived" -> new SourceRef(SourceRef.REFERENCE, null, null,
                    text(props.get("sourceTagPath")), null, null);
            default -> fallbackSource(props);
        };
    }

    private static SourceRef fallbackSource(Map<String, Object> props) {
        if (props.get("opcServer") != null || props.get("opcItemPath") != null) {
            return new SourceRef(SourceRef.OPC, text(props.get("opcServer")),
                    text(props.get("opcItemPath")), null, null, null);
        }
        if (props.get("sourceTagPath") != null) {
            return new SourceRef(SourceRef.REFERENCE, null, null,
                    text(props.get("sourceTagPath")), null, null);
        }
        if (props.get("expression") != null) {
            return new SourceRef(SourceRef.EXPRESSION, null, null, null,
                    text(props.get("expression")), null);
        }
        if (props.get("query") != null) {
            return new SourceRef(SourceRef.QUERY, null, null, null, null,
                    text(props.get("query")));
        }
        return SourceRef.none();
    }

    private static List<String> describe(Map<String, Object> props) {
        List<String> out = new ArrayList<>();
        int count = 0;
        for (Map.Entry<String, Object> entry : props.entrySet()) {
            if (entry.getValue() == null) {
                continue;
            }
            String text = String.valueOf(entry.getValue());
            if (text.length() > 160) {
                text = text.substring(0, 160) + "…";
            }
            out.add(entry.getKey() + " = " + text);
            if (++count >= MAX_PROPERTIES) {
                out.add("… " + (props.size() - count) + " more properties");
                break;
            }
        }
        return out;
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
