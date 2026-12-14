# Phase 1 — Designer static MVP

Status: implemented, builds, unit-tested. Live validation on `samplequickstart`
is the remaining step (see §6).

Target: Ignition 8.3.11, Designer scope, Java 17.

## 1. What Phase 1 delivers

- Tools → Data Flow Visualizer opens the tool window (Phase 0 wiring, unchanged).
- Tag selection through IA's own tag tree (`TagSelectionTreePanel`).
- Upstream tag configuration: OPC server/item path, reference source, expression,
  or query, read through `ClientTagManager.getTagConfigsAsync`.
- Static Perspective scan: every `com.inductiveautomation.perspective / views`
  resource, parsed from `view.json`, with direct tag bindings classified as
  `exact-static` and indirect/expression bindings whose literal text matches
  classified as `dynamic-unresolved`.
- Vision window/template scan through `VisionSearchProvider` with
  `WhichWindows.All`; results are window/template-level text evidence.
- Cross-provider fallback scan (named queries, scripts, SQL Bridge, WebDev;
  styles and the tag provider are excluded).
- Evidence table: resource, kind, usage, confidence, location (component /
  property), detail, double-click to locate.
- Simple layered graph: upstream source → tag → resource nodes, edges labeled
  with usage summaries. Node color is module-specific: Perspective blue, Vision
  window lavender, Vision template pink, named query amber, script teal, tag
  green, upstream source blue-gray. Resource nodes caption their kind plus usage
  summary (e.g. "Perspective view · 2 usages"), and single-hit nodes append the
  component/property location. The tag node captions its tag type and value
  source. Clicking a resource node selects its evidence rows; clicking the tag
  node selects everything; clicking empty space clears.
- "Group by resource" toggle: off renders one node per evidence row instead of
  per resource, with two-line captions (usage + component/property), so each
  binding is visible and clicking a node selects exactly that row. With
  Perspective off, view hits come from the ViewSearchProvider text fallback and
  already arrive per object.
- Diagnostics tab retaining the Phase 0 probes (environment, inventory, tag
  config, Vision access, search providers) for live verification.

## 2. Code layout

```
common/
  model/            UsageType, Confidence, ResourceKind, UsageRecord, SourceRef,
                    TagInfo, GraphNode, GraphEdge, GraphModel
  perspective/      PerspectiveBindingParser (+ 9 tests)
  TagPathVariants   path variants and boundary-safe matching (+ 8 tests)
designer/
  DataFlowDesignerHook       menu + dialog lifecycle
  DataFlowDialog             Phase 1 window (tree, graph, table, diagnostics)
  model/                     ScanOptions, ScanHit, ScanResult
  scan/
    TagConfigReader          tag config -> TagInfo + SourceRef
    PerspectiveViewScanner   resource walk, parser, classification
    VisionSearchScanner      Vision providers, window-level hits + locate
    SearchProviderScanner    generic text fallback + locate
    ProjectScanner           orchestration, dedupe, sorting, warnings
    GraphBuilder             ScanResult -> GraphModel
  ui/
    FlowGraphPanel           layered painted graph
    LocateService            SearchObject.locate / project-browser node open
  spike/                     Phase 0 probes (Diagnostics tab)
```

## 3. Classification rules

Perspective `view.json` binding under `propConfig`:

| Binding | Phase 1 result |
|---|---|
| `type=tag`, `mode=direct`, tagPath matches | Direct tag binding, `exact-static` |
| `type=tag`, `mode=indirect`, tagPath or references contain the path | Indirect tag binding, `dynamic-unresolved` |
| `type=tag`, `mode=expression`, tagPath contains the path | Tag expression binding, `dynamic-unresolved` |
| `type=property` | not reported in Phase 1 |
| anything else | not reported |

Matching uses `TagPathVariants`: `[provider]Path/Tag`, `Path/Tag`, `.value`
variants, and boundary checks so `MyNewTag` does not match `MyNewTagBackup` or
`MyNewTag/Child`.

Vision and search-provider hits are `text-match` with their own locate action.
They intentionally do not claim binding semantics.

## 4. Locate behavior

- Search-provider hits: `SearchObject.locate()` (same mechanism as Find/Replace),
  including Vision windows/templates.
- Structured resource hits: walk `ProjectBrowserRoot` to the
  `AbstractResourceNavTreeNode` with the matching `ResourcePath`, call
  `onSelected()` then `onDoubleClick()`.
- Runs on the EDT; failures are reported in the status bar, not thrown.

## 5. Threading and limits

- Scans run in a `SwingWorker`; no resource reads on the EDT.
- Per-scan time budget: 30 s (constant in `DataFlowDialog`).
- Per-provider object caps: 20k (Vision), 50k (generic).
- Graph caps at 60 resource nodes and shows a "+N more" node.
- Warnings button collects scanner errors (missing providers, parse failures,
  time-budget stops) without aborting the scan.

## 6. Live verification checklist

1. Install `build/DataFlowVisualizer.unsigned.modl` (rename to `.modl`; unsigned
   gateways need `-Dignition.allowunsignedmodules=true`).
2. Open `samplequickstart`, Tools → Data Flow Visualizer.
3. Select `[Sample_Tags]Random/RandomInteger1`, run with Perspective on:
   expect `views=200` scanned and a scan time well under 30 s. If the tag is not
   used in any view, the table is legitimately empty; pick a tag referenced by
   an `Ignition 101` view to see hits.
4. Search providers: expect non-zero Vision objects now that the call uses
   `getCategories()` + `WhichWindows.All` + `TaskProgressListener.NO_OP`.
5. Double-click a Perspective row: the view should open.
6. Diagnostics tab → Run diagnostics: confirm the corrected search-provider
   object counts.

## 7. Known limitations (deferred)

- Indirect/expression bindings are detected but not resolved to a concrete tag
  path; parameter chains and view/template pass-through are Phase 2.
- Vision binding-level classification needs an open window (Phase 2).
- Template component bindings need an accessor beyond `TemplateNode.getTemplate()`.
- Perspective property bindings are parsed but not reported.
- Script read/write distinction is not attempted; script mentions are
  `text-match` via the Scripting provider.
- No export (Phase 3), no caching/incremental scan (Phase 3).
- If Perspective is not installed, its scanner is skipped with a warning; the
  module still loads (only Vision is a declared module dependency).
