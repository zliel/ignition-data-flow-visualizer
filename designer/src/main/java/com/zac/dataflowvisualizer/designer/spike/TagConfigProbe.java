package com.zac.dataflowvisualizer.designer.spike;

import com.inductiveautomation.ignition.client.tags.model.ClientTagManager;
import com.inductiveautomation.ignition.common.config.BoundPropertySet;
import com.inductiveautomation.ignition.common.config.PropertyValue;
import com.inductiveautomation.ignition.common.tags.config.TagConfigurationModel;
import com.inductiveautomation.ignition.common.tags.model.TagPath;
import com.inductiveautomation.ignition.common.tags.paths.parser.TagPathParser;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Reads the selected tag's configuration, including its upstream source properties. */
final class TagConfigProbe {

    private static final Set<String> SOURCE_KEYS = Set.of(
            "valuesource", "opcserver", "opcitempath", "sourcetagpath", "expression", "query");

    private TagConfigProbe() {
    }

    static void run(DesignerContext context, String tagPathText, SpikeReport report) {
        report.section("Tag configuration: " + tagPathText);

        TagPath path = TagPathParser.parseSafe(tagPathText);
        if (path == null) {
            report.row("Tag config", SpikeReport.FAIL, "could not parse tag path: " + tagPathText);
            return;
        }

        ClientTagManager tagManager = context.getTagManager();
        if (tagManager == null) {
            report.row("Tag config", SpikeReport.FAIL, "ClientTagManager unavailable");
            return;
        }

        CompletableFuture<List<TagConfigurationModel>> future =
                tagManager.getTagConfigsAsync(List.of(path), false, false);

        List<TagConfigurationModel> models;
        try {
            models = future.get(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            report.row("Tag config", SpikeReport.FAIL,
                    "getTagConfigsAsync failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return;
        }

        if (models == null || models.isEmpty()) {
            report.row("Tag config", SpikeReport.WARN, "no configuration returned for " + path.toStringFull());
            return;
        }

        for (TagConfigurationModel model : models) {
            if (model == null) {
                continue;
            }
            report.row("Tag config", SpikeReport.OK,
                    "path=" + model.getPath().toStringFull()
                            + ", type=" + model.getType()
                            + ", udtMember=" + model.isUdtMember()
                            + ", inherited=" + model.isInherited()
                            + ", editable=" + model.isEditable());

            BoundPropertySet properties = model.getTagProperties();
            if (properties == null) {
                report.row("Tag config", SpikeReport.WARN, "tag properties unavailable");
                continue;
            }

            int printed = 0;
            for (PropertyValue value : properties.getValues()) {
                String name = value.getProperty().getName();
                String text = describe(value.getValue());
                report.line("    " + name + " = " + text);
                if (SOURCE_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
                    report.row("Tag source property", SpikeReport.OK, name + " = " + text);
                }
                if (++printed >= 80) {
                    report.line("    … property listing truncated at 80 entries");
                    break;
                }
            }
        }
    }

    private static String describe(Object value) {
        String text = String.valueOf(value);
        return text.length() > 200 ? text.substring(0, 200) + "…" : text;
    }
}
