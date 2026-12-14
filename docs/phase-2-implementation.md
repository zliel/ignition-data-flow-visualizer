# Phase 2 — implementation notes

Version 0.2.0. Phase 1 (0.1.0) is preserved in `backups/`.

## 1. Delivered

### Perspective

- **View-level custom/param properties.** `propConfig` at the top of `view.json`
  (keys `custom.*`, `params.*`) is now parsed with component path `view`, so a
  tag bound to a custom property is reported like any other binding.
- **Indirect resolution.** `{N}` placeholders are substituted from
  `config.references`; `{view.params.NAME}` resolves against the view's top-level
  `params` string defaults. All-or-nothing: an unresolved placeholder yields
  `dynamic-unresolved`, never a partial path.
- **Expression bindings.** A single literal tag-path token inside the expression
  is resolved (`resolved-static`); multiple/embedded tokens stay unresolved.
- **Custom-property chain (second hop).** When `custom.foo` is bound to the tag,
  every component reference to `view.custom.foo` is reported as
  `Custom property reference` with `resolved-static` confidence:
  - property binding `config.path = "view.custom.foo"`
  - expression text containing `{view.custom.foo}`
  - indirect reference value `{view.custom.foo}`

  In the graph this is a real chain: tag → view binding node → consumer node,
  with a `via custom.foo` edge. Grouped mode makes one binding node per
  view-level property and one consumer node per property; split mode connects
  the binding row node to the consumer row node.
- **Parameter pass-through.** Tag-path strings inside embedded-view and
  flex-repeater `params` are reported as `Parameter pass-through`, including the
  target view path. (Resolving the child's consumption of that parameter is the
  remaining gap, §5.)
- **Bidirectional** tag bindings show `bidirectional=true` in the detail column.

### Vision

- **Structured decode without tabs.** `window.bin` / `template.bin` bytes go
  through `DesignerContext.deserialize(byte[], Logger)`, producing
  `FPMIWindow` / `VisionTemplate` with restored property adapters.
- **Binding classification** per component and property:
  - `DirectTagBindingConfig` → direct tag binding, exact-static
  - `IndirectTagBindingConfig` → indirect (exact when the path has no placeholders,
    otherwise dynamic-unresolved)
  - `TagHistoryBindingConfig` → tag history, exact or dynamic
  - `PropertyBindingConfig` → property binding when the path names the tag
  - `ExpressionBindingConfig` → tag expression, dynamic-unresolved
  - SQL / named-query bindings → text-match
- **Window-level properties** are scanned through the `_parent` target.
- **Nested template instances** switch to the template's own interaction
  controller and path root.
- **Fallback:** if every resource fails to decode, the scanner falls back to the
  `VisionSearchProvider` window-level text scan, so Vision evidence is not lost.

## 2. Code added

```
common/perspective/
  PerspectiveIndirectResolver.java      indirect/expression resolution (11 tests)
  PerspectiveParameterPassParser.java   params in embedded views/repeaters (8 tests)
  PerspectiveCustomPropertyChain.java   view.custom -> component consumers (13 tests)
  PerspectiveBindingParser.java         + view-level propConfig, references(), index map
designer/scan/
  VisionBindingScanner.java             decode + adapter classification
designer/spike/
  VisionDecodeProbe.java                live decode/adapter check in Diagnostics
```

`VisionSearchScanner` remains as the fallback and locate path.
`ProjectScanner` runs structured Vision first, text fallback only when decode
fails for all resources.

## 3. Verification

- `./gradlew clean build`: green, 47 unit tests.
- Artifact: `build/DataFlowVisualizer.unsigned.modl` (0.2.0).
- Vision decode and adapter restoration are **compile-verified and researched**
  but not yet run against a live Designer; the Diagnostics tab now reports it:
  root class, controller, property-adapter count, first adapters.

## 4. Live checklist

1. Install 0.2.0, open `samplequickstart`.
2. Diagnostics → Run diagnostics → "Vision decode": expect the window and
   template to report `root=FPMIWindow` / `VisionTemplate`, a non-null
   controller, and a non-zero property-adapter count. If this fails, copy the
   FAIL row verbatim.
3. Trace a tag bound to a view custom property: expect one row at
   `view :: custom.<name>` plus one `Custom property reference` row per consuming
   component.
4. Trace a Perspective indirect binding with a param default: expect
   `resolved-static` and `resolved=` in the detail.
5. Trace a Vision tag: expect component/property rows, not just window-level text.

## 5. Known gaps

- Cross-view parameter consumption: parent passes a tag into `props.params.x`;
   the child's `{view.params.x}` binding is not yet marked as resolved by that
   pass. Next increment: index parent instances by child view and parameter, then
   resolve child bindings with `parameterNames`.
- Vision template-instance pass-through downstream, and Vision template
  parameters, follow the same pattern and are not resolved yet.
- Scripts remain text-match via the Scripting provider; script read/write
  classification is not attempted.
- Vision `PropertyBindingConfig` is only reported when its path names the tag
  directly; tag-backed properties consumed through a property binding are not
  chained.
- Decode cost per resource is not cached; large projects rescan every run.
