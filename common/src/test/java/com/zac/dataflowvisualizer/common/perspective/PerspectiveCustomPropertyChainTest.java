package com.zac.dataflowvisualizer.common.perspective;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zac.dataflowvisualizer.common.perspective.PerspectiveCustomPropertyChain.Chain;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveCustomPropertyChain.Usage;
import com.zac.dataflowvisualizer.common.perspective.PerspectiveCustomPropertyChain.ViewPropertyBinding;
import java.util.List;
import org.junit.jupiter.api.Test;

class PerspectiveCustomPropertyChainTest {

    private static final String VIEW_PATH = "com.inductiveautomation.perspective/views/Main";

    private static final String VIEW = """
            {
              "custom": {"tagPath": ""},
              "params": {},
              "propConfig": {
                "custom.tagPath": {
                  "binding": {"type": "tag",
                    "config": {"mode": "direct", "tagPath": "[default]Area/MyTag"}},
                  "persistent": true
                }
              },
              "root": {
                "type": "ia.container.flex",
                "meta": {"name": "root"},
                "children": [
                  {
                    "type": "ia.display.label",
                    "meta": {"name": "Label"},
                    "propConfig": {
                      "props.text": {
                        "binding": {"type": "expr",
                          "config": {"expression": "'Path: ' + {view.custom.tagPath}"}}
                      },
                      "props.tooltip": {
                        "binding": {"type": "property",
                          "config": {"path": "view.custom.tagPath"}}
                      }
                    }
                  },
                  {
                    "type": "ia.display.view",
                    "meta": {"name": "Child"},
                    "propConfig": {
                      "props.params.target": {
                        "binding": {"type": "tag",
                          "config": {"mode": "indirect", "tagPath": "{1}/Value",
                            "references": {"1": "{view.custom.tagPath}"}}}
                      }
                    }
                  }
                ]
              }
            }
            """;

    @Test
    void findsViewPropertyBinding() {
        Chain chain = PerspectiveCustomPropertyChain.analyze(VIEW, VIEW_PATH);

        assertEquals(1, chain.viewBindings().size());
        ViewPropertyBinding binding = chain.viewBindings().get(0);
        assertEquals("custom.tagPath", binding.propertyPath());
        assertEquals("[default]Area/MyTag", binding.tagPath());
        assertEquals("[default]Area/MyTag", binding.resolvedTagPath());
    }

    @Test
    void findsExpressionPropertyAndIndirectConsumers() {
        Chain chain = PerspectiveCustomPropertyChain.analyze(VIEW, VIEW_PATH);

        List<String> kinds = chain.usages().stream().map(Usage::kind).toList();
        assertEquals(3, chain.usages().size());
        assertTrue(kinds.contains("expression"));
        assertTrue(kinds.contains("property"));
        assertTrue(kinds.contains("indirect"));

        Usage expression = chain.usages().stream()
                .filter(u -> u.kind().equals("expression")).findFirst().orElseThrow();
        assertEquals("root / Label", expression.componentPath());
        assertEquals("props.text", expression.propertyPath());
        assertEquals("custom.tagPath", expression.viewProperty());
    }

    @Test
    void ignoresCustomPropertiesWithoutTagBinding() {
        String json = """
                {
                  "custom": {"other": ""},
                  "propConfig": {
                    "custom.other": {"binding": {"type": "property", "config": {"path": "props.x"}}}
                  },
                  "root": {"meta": {"name": "root"}, "propConfig": {
                    "props.text": {"binding": {"type": "expr",
                      "config": {"expression": "{view.custom.other}"}}}
                  }}
                }
                """;

        Chain chain = PerspectiveCustomPropertyChain.analyze(json, VIEW_PATH);

        assertTrue(chain.viewBindings().isEmpty());
        assertTrue(chain.usages().isEmpty());
    }

    @Test
    void doesNotCountTheBindingThatDefinesTheProperty() {
        Chain chain = PerspectiveCustomPropertyChain.analyze(VIEW, VIEW_PATH);

        assertTrue(chain.usages().stream().noneMatch(u ->
                "view".equals(u.componentPath()) && "custom.tagPath".equals(u.propertyPath())));
    }

    @Test
    void blankInputIsEmpty() {
        Chain chain = PerspectiveCustomPropertyChain.analyze("  ", VIEW_PATH);
        assertTrue(chain.viewBindings().isEmpty());
        assertTrue(chain.usages().isEmpty());
    }

    @Test
    void malformedJsonThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> PerspectiveCustomPropertyChain.analyze("{oops", VIEW_PATH));
    }
}
