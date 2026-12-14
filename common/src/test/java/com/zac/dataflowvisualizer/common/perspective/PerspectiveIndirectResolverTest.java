package com.zac.dataflowvisualizer.common.perspective;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zac.dataflowvisualizer.common.perspective.PerspectiveIndirectResolver.ResolvedBinding;
import java.util.List;
import org.junit.jupiter.api.Test;

class PerspectiveIndirectResolverTest {

    private static final String VIEW_PATH = "com.inductiveautomation.perspective/views/Main";

    private static final String DIRECT_BINDING = """
            {
              "type": "tag",
              "config": {"mode": "direct", "tagPath": "[default]Area/MyTag", "bidirectional": true}
            }
            """;

    private static final String INDIRECT_LITERAL_REFERENCE_BINDING = """
            {
              "type": "tag",
              "config": {
                "mode": "indirect",
                "tagPath": "{1}/Tag",
                "references": {"1": "[default]Area/MyUDT"}
              }
            }
            """;

    private static final String INDIRECT_PARAM_BINDING = """
            {
              "type": "tag",
              "config": {
                "mode": "indirect",
                "tagPath": "{1}/Tag",
                "references": {"1": "{view.params.udtPath}"}
              }
            }
            """;

    private static final String INDIRECT_UNRESOLVED_BINDING = """
            {
              "type": "tag",
              "config": {
                "mode": "indirect",
                "tagPath": "{1}/Tag",
                "references": {"1": "{view.params.missing}"}
              }
            }
            """;

    private static final String INDIRECT_MIXED_BINDING = """
            {
              "type": "tag",
              "config": {
                "mode": "indirect",
                "tagPath": "{1}/Sub/{2}",
                "references": {
                  "1": "{view.params.udtPath}",
                  "2": "{view.params.missing}"
                }
              }
            }
            """;

    private static final String EXPRESSION_SINGLE_TOKEN_BINDING = """
            {
              "type": "tag",
              "config": {
                "mode": "expression",
                "tagPath": "\\"[default]Area/Only\\" != \\"\\""
              }
            }
            """;

    private static final String EXPRESSION_TWO_TOKENS_BINDING = """
            {
              "type": "tag",
              "config": {
                "mode": "expression",
                "tagPath": "\\"[default]Area/A\\" + \\"[default]Area/B\\""
              }
            }
            """;

    @Test
    void resolvesDirectBindingAsWritten() {
        List<ResolvedBinding> resolved = resolve(VIEW_PATH, DIRECT_BINDING);

        assertEquals(1, resolved.size());
        ResolvedBinding binding = resolved.get(0);
        assertEquals(VIEW_PATH, binding.viewPath());
        assertEquals("root / Label", binding.componentPath());
        assertEquals("props.text", binding.propertyPath());
        assertEquals("direct", binding.mode());
        assertEquals("[default]Area/MyTag", binding.rawTagPath());
        assertEquals("[default]Area/MyTag", binding.resolvedTagPath());
        assertEquals(List.of(), binding.parameterNames());
        assertTrue(binding.bidirectional());
    }

    @Test
    void substitutesLiteralReferenceIntoTemplate() {
        ResolvedBinding binding = single(resolve(VIEW_PATH, INDIRECT_LITERAL_REFERENCE_BINDING));

        assertEquals("indirect", binding.mode());
        assertEquals("{1}/Tag", binding.rawTagPath());
        assertEquals("[default]Area/MyUDT/Tag", binding.resolvedTagPath());
        assertEquals(List.of(), binding.parameterNames());
        assertFalse(binding.bidirectional());
    }

    @Test
    void substitutesViewParameterDefaultAndRecordsParameterName() {
        ResolvedBinding binding = single(resolve(VIEW_PATH, INDIRECT_PARAM_BINDING));

        assertEquals("[default]Area/MyUDT/Tag", binding.resolvedTagPath());
        assertEquals(List.of("udtPath"), binding.parameterNames());
    }

    @Test
    void leavesPathNullForUnresolvedParameterButKeepsName() {
        ResolvedBinding binding = single(resolve(VIEW_PATH, INDIRECT_UNRESOLVED_BINDING));

        assertNull(binding.resolvedTagPath());
        assertEquals(List.of("missing"), binding.parameterNames());
    }

    @Test
    void dropsWholePathWhenOneOfSeveralReferencesIsUnresolved() {
        ResolvedBinding binding = single(resolve(VIEW_PATH, INDIRECT_MIXED_BINDING));

        assertNull(binding.resolvedTagPath(), "a partial path must never be emitted");
        assertEquals(List.of("udtPath", "missing"), binding.parameterNames());
    }

    @Test
    void extractsSingleLiteralTagPathFromExpression() {
        ResolvedBinding binding = single(resolve(VIEW_PATH, EXPRESSION_SINGLE_TOKEN_BINDING));

        assertEquals("expression", binding.mode());
        assertEquals("[default]Area/Only", binding.resolvedTagPath());
        assertEquals(List.of(), binding.parameterNames());
    }

    @Test
    void returnsNullForExpressionWithTwoDistinctTagPaths() {
        ResolvedBinding binding = single(resolve(VIEW_PATH, EXPRESSION_TWO_TOKENS_BINDING));

        assertNull(binding.resolvedTagPath());
        assertEquals(List.of(), binding.parameterNames());
    }

    @Test
    void ignoresNonTagBindings() {
        String view = """
                {
                  "root": {
                    "type": "ia.container.flex",
                    "meta": {"name": "root"},
                    "children": [
                      {
                        "type": "ia.display.label",
                        "meta": {"name": "Label"},
                        "propConfig": {
                          "props.data": {
                            "binding": {"type": "property", "config": {"path": "view.custom.rows"}}
                          },
                          "props.enabled": {
                            "binding": {
                              "type": "expr",
                              "config": {"expression": "{view.params.udtPath} != ''"}
                            }
                          },
                          "props.text": {
                            "binding": {
                              "type": "tag",
                              "config": {"mode": "direct", "tagPath": "[default]Area/Only"}
                            }
                          }
                        }
                      }
                    ]
                  }
                }
                """;

        List<ResolvedBinding> resolved = PerspectiveIndirectResolver.resolve(view, VIEW_PATH);

        assertEquals(1, resolved.size());
        assertEquals("props.text", resolved.get(0).propertyPath());
        assertEquals("[default]Area/Only", resolved.get(0).resolvedTagPath());
    }

    @Test
    void leavesPathNullWhenParameterDefaultIsBlank() {
        String binding = """
                {
                  "type": "tag",
                  "config": {
                    "mode": "indirect",
                    "tagPath": "{1}/Tag",
                    "references": {"1": "{view.params.blank}"}
                  }
                }
                """;

        ResolvedBinding resolved = single(resolve(VIEW_PATH, binding));

        assertNull(resolved.resolvedTagPath());
        assertEquals(List.of("blank"), resolved.parameterNames());
    }

    @Test
    void stripsSurroundingQuotesAndBracesFromLiteralReferences() {
        String binding = """
                {
                  "type": "tag",
                  "config": {
                    "mode": "indirect",
                    "tagPath": "{1}/Tag",
                    "references": {"1": "'{[default]Area/Quoted}'"}
                  }
                }
                """;

        ResolvedBinding resolved = single(resolve(VIEW_PATH, binding));

        assertEquals("[default]Area/Quoted/Tag", resolved.resolvedTagPath());
        assertEquals(List.of(), resolved.parameterNames());
    }

    @Test
    void returnsEmptyListForBlankOrNullView() {
        assertTrue(PerspectiveIndirectResolver.resolve(null, VIEW_PATH).isEmpty());
        assertTrue(PerspectiveIndirectResolver.resolve("", VIEW_PATH).isEmpty());
        assertTrue(PerspectiveIndirectResolver.resolve("   ", VIEW_PATH).isEmpty());
    }

    @Test
    void propagatesInvalidJsonAsIllegalArgumentException() {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> PerspectiveIndirectResolver.resolve("{\"root\": {\"children\": [ }", VIEW_PATH));
        assertTrue(error.getMessage().contains(VIEW_PATH), error.getMessage());
    }

    /** Wraps one binding under {@code root / Label :: props.text} with view params. */
    private static List<ResolvedBinding> resolve(String viewPath, String bindingJson) {
        return PerspectiveIndirectResolver.resolve(viewWithBinding(bindingJson), viewPath);
    }

    private static ResolvedBinding single(List<ResolvedBinding> resolved) {
        assertEquals(1, resolved.size());
        return resolved.get(0);
    }

    private static String viewWithBinding(String bindingJson) {
        return """
                {
                  "params": {
                    "udtPath": "[default]Area/MyUDT",
                    "device": "Ignition",
                    "blank": "   "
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
                            "binding": %s
                          }
                        }
                      }
                    ]
                  }
                }
                """.formatted(bindingJson);
    }
}
