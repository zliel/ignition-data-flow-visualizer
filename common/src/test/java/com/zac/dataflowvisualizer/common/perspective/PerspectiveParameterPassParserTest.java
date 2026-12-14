package com.zac.dataflowvisualizer.common.perspective;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zac.dataflowvisualizer.common.perspective.PerspectiveParameterPassParser.ParameterValue;
import java.util.List;
import org.junit.jupiter.api.Test;

class PerspectiveParameterPassParserTest {

    private static final String VIEW_PATH = "com.inductiveautomation.perspective/views/Main";

    @Test
    void collectsEmbeddedViewParams() {
        String json = """
                {
                  "root": {
                    "type": "ia.container.flex",
                    "meta": {"name": "root"},
                    "children": [
                      {
                        "type": "ia.display.view",
                        "meta": {"name": "Detail"},
                        "props": {
                          "viewPath": "Detail",
                          "params": {"tagPath": "[default]Area/MyTag", "label": "Detail"}
                        }
                      }
                    ]
                  }
                }
                """;

        List<ParameterValue> values = PerspectiveParameterPassParser.parse(json, VIEW_PATH);

        assertEquals(2, values.size());
        assertEquals("root / Detail", values.get(0).componentPath());
        assertEquals("props.params.tagPath", values.get(0).propertyPath());
        assertEquals("[default]Area/MyTag", values.get(0).value());
        assertEquals("Detail", values.get(0).targetViewPath());
        assertEquals("props.params.label", values.get(1).propertyPath());
    }

    @Test
    void collectsFlexRepeaterInstances() {
        String json = """
                {
                  "root": {
                    "meta": {"name": "root"},
                    "children": [
                      {
                        "type": "ia.display.flex-repeater",
                        "meta": {"name": "Repeater"},
                        "props": {
                          "instances": [
                            {"viewPath": "Row", "params": {"tagPath": "[default]Row/One"}},
                            {"viewPath": "Row", "params": {"tagPath": "[default]Row/Two"}}
                          ]
                        }
                      }
                    ]
                  }
                }
                """;

        List<ParameterValue> values = PerspectiveParameterPassParser.parse(json, VIEW_PATH);

        assertEquals(2, values.size());
        assertEquals("props.instances[0].params.tagPath", values.get(0).propertyPath());
        assertEquals("[default]Row/One", values.get(0).value());
        assertEquals("Row", values.get(0).targetViewPath());
        assertEquals("props.instances[1].params.tagPath", values.get(1).propertyPath());
    }

    @Test
    void flattensNestedParamObjects() {
        String json = """
                {
                  "root": {
                    "meta": {"name": "root"},
                    "props": {
                      "viewPath": "Child",
                      "params": {"udt": {"path": "[default]Area/MyTag", "deep": {"leaf": "x"}}}
                    }
                  }
                }
                """;

        List<ParameterValue> values = PerspectiveParameterPassParser.parse(json, VIEW_PATH);

        assertEquals(2, values.size());
        assertEquals("props.params.udt.path", values.get(0).propertyPath());
        assertEquals("[default]Area/MyTag", values.get(0).value());
        assertEquals("props.params.udt.deep.leaf", values.get(1).propertyPath());
    }

    @Test
    void ignoresPropsOutsideParams() {
        String json = """
                {
                  "root": {
                    "meta": {"name": "root"},
                    "props": {"text": "[default]Area/MyTag", "viewPath": "Child"}
                  }
                }
                """;

        assertTrue(PerspectiveParameterPassParser.parse(json, VIEW_PATH).isEmpty());
    }

    @Test
    void ignoresNonStringParams() {
        String json = """
                {
                  "root": {
                    "meta": {"name": "root"},
                    "props": {"viewPath": "Child", "params": {"count": 3, "flag": true}}
                  }
                }
                """;

        assertTrue(PerspectiveParameterPassParser.parse(json, VIEW_PATH).isEmpty());
    }

    @Test
    void embeddedViewWithoutTargetHasNullViewPath() {
        String json = """
                {
                  "root": {
                    "meta": {"name": "root"},
                    "props": {"params": {"tagPath": "[default]Area/MyTag"}}
                  }
                }
                """;

        List<ParameterValue> values = PerspectiveParameterPassParser.parse(json, VIEW_PATH);

        assertEquals(1, values.size());
        assertNull(values.get(0).targetViewPath());
    }

    @Test
    void malformedJsonMentionsViewPath() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> PerspectiveParameterPassParser.parse("{not json", VIEW_PATH));

        assertTrue(error.getMessage().contains(VIEW_PATH));
    }

    @Test
    void blankInputIsEmpty() {
        assertTrue(PerspectiveParameterPassParser.parse(null, VIEW_PATH).isEmpty());
        assertTrue(PerspectiveParameterPassParser.parse("  ", VIEW_PATH).isEmpty());
    }
}
