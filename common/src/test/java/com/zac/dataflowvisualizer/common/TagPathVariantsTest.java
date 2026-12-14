package com.zac.dataflowvisualizer.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class TagPathVariantsTest {

    @Test
    void producesProviderAndPropertyForms() {
        List<String> variants = TagPathVariants.of("[default]Area/MyNewTag");

        assertTrue(variants.contains("[default]Area/MyNewTag"));
        assertTrue(variants.contains("Area/MyNewTag"));
        assertTrue(variants.contains("[default]Area/MyNewTag.value"));
        assertTrue(variants.contains("Area/MyNewTag.value"));
    }

    @Test
    void acceptsOptionalSlashAfterProvider() {
        assertTrue(TagPathVariants.of("[default]/Area/MyNewTag").contains("Area/MyNewTag"));
    }

    @Test
    void propertyFormCollapsesToBasePath() {
        List<String> variants = TagPathVariants.of("[default]Area/MyNewTag.value");

        assertTrue(variants.contains("[default]Area/MyNewTag"));
        assertFalse(variants.contains("[default]Area/MyNewTag.value.value"));
    }

    @Test
    void exactOccurrenceAllowsPropertySuffix() {
        assertTrue(TagPathVariants.isExactOccurrence(
                "config.tagPath = \"[default]Area/MyNewTag.value\"",
                "[default]Area/MyNewTag"));
    }

    @Test
    void rejectsLongerTagNames() {
        assertFalse(TagPathVariants.isExactOccurrence(
                "[default]Area/MyNewTagBackup",
                "[default]Area/MyNewTag"));
    }

    @Test
    void rejectsFolderPrefix() {
        assertFalse(TagPathVariants.isExactOccurrence(
                "[default]Area/MyNewTag/Child",
                "[default]Area/MyNewTag"));
    }

    @Test
    void countsMultipleBoundarySafeHits() {
        String text = "\"[default]Area/MyNewTag\" and [default]Area/MyNewTag.value "
                + "and [default]Area/MyNewTagBackup";

        assertEquals(2, TagPathVariants.countExactOccurrences(text, "[default]Area/MyNewTag"));
    }

    @Test
    void emptyInputIsSafe() {
        assertTrue(TagPathVariants.of(null).isEmpty());
        assertTrue(TagPathVariants.of("  ").isEmpty());
        assertFalse(TagPathVariants.isExactOccurrence(null, "x"));
    }
}
