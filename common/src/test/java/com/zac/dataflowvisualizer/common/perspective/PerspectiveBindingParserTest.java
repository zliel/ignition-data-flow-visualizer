package com.zac.dataflowvisualizer.common.perspective;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zac.dataflowvisualizer.common.perspective.PerspectiveBindingParser.BindingHit;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PerspectiveBindingParserTest {

    private static final String VIEW_PATH = "com.inductiveautomation.perspective/views/Main";

    private static final String DIRECT_BINDING_VIEW = """
            {
              "root": {
                "type": "ia.container.flex",
                "meta": {"name": "root"},
                "children": [
                  {
                    "type": "ia.display.label",
                    "meta": {"name": "Label"},
                    "propConfig": {
                      "props.text": {
                        "binding": {
                          "type": "tag",
                          "config": {
                            "mode": "direct",
                            "tagPath": "[default]Area/MyTag",
                            "fallbackDelay": 2.5,
                            "bidirectional": false
                          }
                        }
                      }
                    }
                  }
                ]
              }
            }
            """;

    private static final String INDIRECT_BINDING_VIEW = """
            {
              "root": {
                "type": "ia.container.flex",
                "meta": {"name": "root"},
                "children": [
                  {
                    "meta": {"name": "Nested"},
                    "children": [
                      {
                        "type": "ia.display.label",
                        "meta": {"name": "Inner"},
                        "propConfig": {
                          "props.value": {
                            "binding": {
                              "type": "tag",
                              "config": {
                                "mode": "indirect",
                                "tagPath": "{1}/TagName",
                                "references": {
                                  "1": "{view.params.udtPath}",
                                  "2": "{view.params.device}"
                                }
                              }
                            }
                          }
                        }
                      }
                    ]
                  }
                ]
              }
            }
            """;

    private static final String PROPERTY_BINDING_VIEW = """
            {
              "root": {
                "type": "ia.container.flex",
                "meta": {"name": "root"},
                "propConfig": {
                  "props.data": {
                    "binding": {
                      "type": "property",
                      "config": {"path": "view.custom.rows"}
                    }
                  }
                }
              }
            }
            """;

    private static final String MULTI_BINDING_VIEW = """
            {
              "root": {
                "type": "ia.container.flex",
                "meta": {"name": "root"},
                "children": [
                  {
                    "type": "ia.display.table",
                    "meta": {"name": "Table"},
                    "propConfig": {
                      "props.data": {
                        "binding": {
                          "type": "property",
                          "config": {"path": "view.custom.rows"}
                        }
                      },
                      "custom.foo[2].bar": {
                        "binding": {
                          "type": "tag",
                          "config": {"mode": "direct", "tagPath": "[default]Area/TableThing"}
                        }
                      },
                      "props.enabled": {
                        "binding": {
                          "type": "expr",
                          "config": {"expression": "{view.params.udtPath} != ''"}
                        }
                      },
                      "props.style": {
                        "baseStyle": {"backgroundColor": "#FFFFFF"}
                      }
                    }
                  }
                ]
              }
            }
            """;

    @Test
    void parsesDirectTagBinding() {
        List<BindingHit> hits = PerspectiveBindingParser.parse(DIRECT_BINDING_VIEW, VIEW_PATH);

        assertEquals(1, hits.size());
        BindingHit hit = hits.get(0);
        assertEquals("root / Label", hit.componentPath());
        assertEquals("props.text", hit.propertyPath());
        assertEquals("tag", hit.bindingType());
        assertEquals("direct", hit.mode());
        assertEquals("[default]Area/MyTag", hit.tagPath());
        assertEquals(List.of(), hit.references());
        assertFalse(hit.bidirectional());
    }

    @Test
    void parsesIndirectBindingWithReferencesInKeyOrder() {
        List<BindingHit> hits = PerspectiveBindingParser.parse(INDIRECT_BINDING_VIEW, VIEW_PATH);

        assertEquals(1, hits.size());
        BindingHit hit = hits.get(0);
        assertEquals("root / Nested / Inner", hit.componentPath());
        assertEquals("props.value", hit.propertyPath());
        assertEquals("tag", hit.bindingType());
        assertEquals("indirect", hit.mode());
        assertEquals("{1}/TagName", hit.tagPath());
        assertEquals(List.of("{view.params.udtPath}", "{view.params.device}"), hit.references());
        assertFalse(hit.bidirectional());
    }

    @Test
    void exposesReferencesByIndexAndKeepsTheReferenceListUnchanged() {
        BindingHit hit = PerspectiveBindingParser.parse(INDIRECT_BINDING_VIEW, VIEW_PATH).get(0);

        assertEquals(List.of("{view.params.udtPath}", "{view.params.device}"), hit.references());
        assertEquals(
                Map.of("1", "{view.params.udtPath}", "2", "{view.params.device}"),
                hit.referencesByIndex());

        BindingHit direct = PerspectiveBindingParser.parse(DIRECT_BINDING_VIEW, VIEW_PATH).get(0);
        assertEquals(Map.of(), direct.referencesByIndex());

        BindingHit legacy = new BindingHit(
                "root / Label", "props.text", "tag", "direct", "[default]Area/MyTag", null, false);
        assertEquals(List.of(), legacy.references());
        assertEquals(Map.of(), legacy.referencesByIndex());
    }

    @Test
    void mapsArrayReferencesToTheirPositions() {
        String view = """
                {
                  "root": {
                    "type": "ia.container.flex",
                    "meta": {"name": "root"},
                    "propConfig": {
                      "props.value": {
                        "binding": {
                          "type": "tag",
                          "config": {
                            "mode": "indirect",
                            "tagPath": "{0}/{1}",
                            "references": ["{view.params.device}", "[default]Area/Literal"]
                          }
                        }
                      }
                    }
                  }
                }
                """;

        BindingHit hit = PerspectiveBindingParser.parse(view, VIEW_PATH).get(0);

        assertEquals(List.of("{view.params.device}", "[default]Area/Literal"), hit.references());
        assertEquals(
                Map.of("0", "{view.params.device}", "1", "[default]Area/Literal"),
                hit.referencesByIndex());
    }

    @Test
    void parsesPropertyBindingWithoutModeOrTagPath() {
        List<BindingHit> hits = PerspectiveBindingParser.parse(PROPERTY_BINDING_VIEW, VIEW_PATH);

        assertEquals(1, hits.size());
        BindingHit hit = hits.get(0);
        assertEquals("root", hit.componentPath());
        assertEquals("props.data", hit.propertyPath());
        assertEquals("property", hit.bindingType());
        assertNull(hit.mode());
        assertNull(hit.tagPath());
        assertEquals(List.of(), hit.references());
        assertFalse(hit.bidirectional());
    }

    @Test
    void buildsFullComponentPathsAcrossNestedContainers() {
        List<BindingHit> hits = PerspectiveBindingParser.parse(INDIRECT_BINDING_VIEW, VIEW_PATH);

        assertEquals(List.of("root / Nested / Inner"),
                hits.stream().map(BindingHit::componentPath).toList());

        String deepView = """
                {
                  "root": {
                    "type": "ia.container.flex",
                    "meta": {"name": "root"},
                    "children": [
                      {
                        "type": "ia.container.flex",
                        "meta": {"name": "Level1"},
                        "children": [
                          {
                            "type": "ia.container.flex",
                            "meta": {"name": "Level2"},
                            "children": [
                              {
                                "type": "ia.display.label",
                                "meta": {"name": "Leaf"},
                                "propConfig": {
                                  "props.text": {
                                    "binding": {
                                      "type": "tag",
                                      "config": {"mode": "direct", "tagPath": "[default]Area/Deep"}
                                    }
                                  }
                                }
                              }
                            ]
                          }
                        ]
                      }
                    ]
                  }
                }
                """;

        List<BindingHit> deepHits = PerspectiveBindingParser.parse(deepView, VIEW_PATH);
        assertEquals(1, deepHits.size());
        assertEquals("root / Level1 / Level2 / Leaf", deepHits.get(0).componentPath());
        assertEquals("[default]Area/Deep", deepHits.get(0).tagPath());
    }

    @Test
    void parsesMultipleBindingsOnOneComponentAndPreservesBracketedPropertyPath() {
        List<BindingHit> hits = PerspectiveBindingParser.parse(MULTI_BINDING_VIEW, VIEW_PATH);

        assertEquals(3, hits.size());
        assertEquals(
                List.of("props.data", "custom.foo[2].bar", "props.enabled"),
                hits.stream().map(BindingHit::propertyPath).toList());
        assertEquals(
                List.of("root / Table", "root / Table", "root / Table"),
                hits.stream().map(BindingHit::componentPath).toList());

        BindingHit bracketed = hits.get(1);
        assertEquals("custom.foo[2].bar", bracketed.propertyPath());
        assertEquals("tag", bracketed.bindingType());
        assertEquals("[default]Area/TableThing", bracketed.tagPath());

        BindingHit expression = hits.get(2);
        assertEquals("expr", expression.bindingType());
        assertNull(expression.mode());
        assertNull(expression.tagPath());
    }

    @Test
    void toleratesMissingMetaAndTypeByFallingBackToChildIndex() {
        String view = """
                {
                  "root": {
                    "type": "ia.container.flex",
                    "meta": {"name": "root"},
                    "children": [
                      {
                        "propConfig": {
                          "props.value": {
                            "binding": {
                              "type": "tag",
                              "config": {"mode": "direct", "tagPath": "[default]Area/Anon"}
                            }
                          }
                        }
                      },
                      {
                        "type": "ia.display.label",
                        "propConfig": {
                          "props.text": {
                            "binding": {
                              "type": "tag",
                              "config": {"mode": "direct", "tagPath": "[default]Area/Typed"}
                            }
                          }
                        }
                      }
                    ]
                  }
                }
                """;

        List<BindingHit> hits = PerspectiveBindingParser.parse(view, VIEW_PATH);

        assertEquals(2, hits.size());
        assertEquals("root / child[0]", hits.get(0).componentPath());
        assertEquals("root / ia.display.label", hits.get(1).componentPath());
    }

    @Test
    void ignoresPropConfigEntriesWithoutBindingAndViewsWithoutComponents() {
        String view = """
                {
                  "root": {
                    "type": "ia.container.flex",
                    "meta": {"name": "root"},
                    "propConfig": {
                      "props.style": {"baseStyle": {"backgroundColor": "#FFFFFF"}}
                    }
                  }
                }
                """;

        assertTrue(PerspectiveBindingParser.parse(view, VIEW_PATH).isEmpty());
        assertTrue(PerspectiveBindingParser.parse("", VIEW_PATH).isEmpty());
        assertTrue(PerspectiveBindingParser.parse(null, VIEW_PATH).isEmpty());
    }

    @Test
    void rejectsMalformedJsonWithViewPathInMessage() {
        String brokenPath = "com.inductiveautomation.perspective/views/Broken";

        IllegalArgumentException fromSyntax = assertThrows(
                IllegalArgumentException.class,
                () -> PerspectiveBindingParser.parse("{\"root\": {\"children\": [ }", brokenPath));
        assertTrue(fromSyntax.getMessage().contains(brokenPath), fromSyntax.getMessage());

        IllegalArgumentException fromShape = assertThrows(
                IllegalArgumentException.class,
                () -> PerspectiveBindingParser.parse("[1, 2, 3]", brokenPath));
        assertTrue(fromShape.getMessage().contains(brokenPath), fromShape.getMessage());
    }

    @Test
    void parsesSampleViewFixture() throws IOException {
        List<BindingHit> hits = PerspectiveBindingParser.parse(
                readSampleView(), "com.inductiveautomation.perspective/views/SampleView");

        assertEquals(7, hits.size());
        assertEquals(
                List.of(
                        "root / Label",
                        "root / Gauge",
                        "root / Nested / Inner",
                        "root / Nested / Inner / Deep",
                        "root / Table",
                        "root / Table",
                        "root / Table"),
                hits.stream().map(BindingHit::componentPath).toList());
        assertEquals(
                List.of(
                        "props.text",
                        "props.value",
                        "props.value",
                        "props.text",
                        "props.data",
                        "custom.foo[2].bar",
                        "props.enabled"),
                hits.stream().map(BindingHit::propertyPath).toList());

        BindingHit indirect = hits.get(2);
        assertEquals("indirect", indirect.mode());
        assertEquals("{1}/TagName", indirect.tagPath());
        assertEquals(List.of("{view.params.udtPath}"), indirect.references());

        assertTrue(hits.get(1).bidirectional());
        assertFalse(hits.get(0).bidirectional());
        assertEquals("custom.foo[2].bar", hits.get(5).propertyPath());
        assertEquals("[default]Area/TableThing", hits.get(5).tagPath());
    }

    @Test
    void includesViewLevelPropConfigAsView() {
        String json = """
                {
                  "custom": {"tagPath": ""},
                  "propConfig": {
                    "custom.tagPath": {"binding": {"type": "tag",
                      "config": {"mode": "direct", "tagPath": "[default]A/T"}}}
                  },
                  "root": {"type": "ia.container.flex", "meta": {"name": "root"}}
                }
                """;

        List<BindingHit> hits = PerspectiveBindingParser.parse(json, "v");

        assertEquals(1, hits.size(), "view-level propConfig should yield one hit");
        assertEquals("view", hits.get(0).componentPath());
        assertEquals("custom.tagPath", hits.get(0).propertyPath());
        assertEquals("[default]A/T", hits.get(0).tagPath());
    }

    @Test
    void bareComponentDocumentIsNotTreatedAsViewPropConfig() {
        String json = """
                {
                  "meta": {"name": "root"},
                  "propConfig": {
                    "custom.foo": {"binding": {"type": "tag",
                      "config": {"mode": "direct", "tagPath": "[default]A/T"}}}
                  }
                }
                """;

        List<BindingHit> hits = PerspectiveBindingParser.parse(json, "v");

        assertEquals(1, hits.size());
        assertEquals("root", hits.get(0).componentPath());
    }

    /**
     * The fixture lives under {@code src/test/java} beside this test (it is not a
     * Gradle test resource), so it is resolved from the classpath if a build ever
     * copies it there, otherwise from the module source tree.
     */
    private static String readSampleView() throws IOException {
        String resource = "/com/zac/dataflowvisualizer/common/perspective/fixtures/sample-view.json";
        URL classpathUrl = PerspectiveBindingParserTest.class.getResource(resource);
        if (classpathUrl != null) {
            try (InputStream in = classpathUrl.openStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }

        List<Path> candidates = List.of(
                Path.of("src/test/java/com/zac/dataflowvisualizer/common/perspective/fixtures/sample-view.json"),
                Path.of("common/src/test/java/com/zac/dataflowvisualizer/common/perspective/fixtures/sample-view.json"));
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate, StandardCharsets.UTF_8);
            }
        }

        throw new IllegalStateException(
                "sample-view.json fixture not found on the classpath or under " + candidates);
    }
}
