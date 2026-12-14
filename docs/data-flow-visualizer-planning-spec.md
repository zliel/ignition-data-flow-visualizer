# Data Flow Visualizer Designer Module — planning/spec v0

Status: planning only. No implementation has been started.

Locked scope decisions:

- Target Ignition 8.3.11.
- Vision ships in v1. Window/template-level results plus best-effort binding classification are enough.
- Vision binding types classified in v1: direct tag, indirect tag, tag history, and property bindings.
- Designer-scope static analysis only. No runtime Tag Reference Tracker.
- Direction is tag → usages. Reverse lookup is out of scope for now.

Reference API surface: the Ignition 8.3.11 Javadoc snapshot (`sdk.inductiveautomation.com/javadoc/ignition83/8.3.11`), which matches the target Gateway version.

## 1. Goal

Build an Ignition 8.3 Designer-scoped tool window for tracing data flow from a selected tag to the project resources that use it. A user should be able to pick a tag from a tag-browser-like control, then see a map and detailed list of usages such as direct tag bindings, indirect/tag-expression bindings, tag reads/writes, Vision/Perspective component usage, and places where a tag path is passed through a parameter.

The desired Designer integration is a global Designer tool launched from Tools, with behavior closer to the Script Console or Database Query Browser than a resource editor. The SDK supports global Designer menu additions through `DesignerModuleHook.getModuleMenu()`.[3] The Designer menu merge system inserts menu items into known menu locations such as the Tools menu.[5][7]

## 2. Core SDK facts that shape the design

### 2.1 Module shape and scopes

Ignition module development is Java-based, targets Java 17 in 8.3, and uses hosted SDK artifacts resolved through the Inductive Automation Maven repository.[1] Ignition modules are divided into Gateway, Designer, and Vision Client scopes; each scope has a hook that is the module entry point, and each hook receives a scope-specific context for platform services.[2]

Candidate module layout:

- `common`: DTOs, scan result model, graph model.
- `designer`: Designer hook, Swing UI, tag selector, project scanners, graph/list rendering, locate/open actions.
- `gateway`: not required for v1. Keep the build multi-scope only if a future Gateway service is added.

For 8.3, IA recommends subclassing `AbstractDesignerModuleHook` rather than implementing `DesignerModuleHook` directly.[3]

### 2.2 Designer hook lifecycle

`DesignerModuleHook.startup(DesignerContext, LicenseState)` is the Designer-scope entry point and is called once for a given project; if the user opens another project in the same Designer session, `shutdown()` is called and new hooks are instantiated.[3] The hook should keep the `DesignerContext` only for the active project and clean up listeners, cached scan state, and open windows in `shutdown()`.

Ignition 8.3 changed project save behavior: the resource commit process is asynchronous, and `notifyProjectSaveStart` / `notifyProjectSaveDone` are guaranteed to be called off the EDT.[25] If this module eventually listens to save events to invalidate caches, any UI updates from those callbacks must be marshalled back to Swing’s EDT. IA lists `EDTUtil` and `Later` as Designer utilities for EDT work.[26]

### 2.3 Designer services available from `DesignerContext`

The Designer context gives us the services needed for this module:

- `getFrame()` for dialog ownership.
- `getDockingManager()` for JIDE dockable windows.
- `getProject()` for the active `DesignableProject`.
- `getProjectBrowserRoot()` for walking project browser nodes such as Vision `WindowNode`.[32]
- `getTagBrowser()` and `getTagEditor()` for existing tag UI access.
- `getQueryBrowserPanel()` for the built-in query browser panel pattern.
- inherited `getTagManager()` from `ClientContext` for tag browse/read/config operations.
- `getSearchProviders()` / `getSearchProvider(id)` for existing Designer search providers.[4]

### 2.4 Menu and window integration

The clean entry point is `DesignerModuleHook.getModuleMenu()`, returning a `MenuBarMerge` from the Designer hook.[3] The menu model can add a `JMenuMerge` into `WellKnownMenuConstants.TOOLS_MENU_LOCATION` / `TOOLS_MENU_NAME`.[6][7]

Candidate Tools action:

- Tools → Data Flow Visualizer.
- Action toggles or opens the module window.
- If we build a dockable tool, return a `DockableFrame` from `getFrames()` and use `DesignerContext.getDockingManager()` to show it.[3][4]
- If we build a pop-up tool first, use a modeless `JDialog` parented to `DesignerContext.getFrame()`; this is likely faster for MVP, but less native than a DockableFrame.[4]

A third-party module should not depend on modifying built-in project resource context menus. IA forum guidance says third-party modules can add their own project browser nodes and can add to common menu bars, but cannot decorate existing platform context menus such as built-in resource node right-click menus.[23]

## 3. User-facing behavior

### 3.1 Primary workflow

1. User opens Tools → Data Flow Visualizer.
2. Left pane shows a tag browser-like tree.
3. User selects `[provider]Path/To/Tag`.
4. Tool normalizes the selection into a canonical tag path and optional tag property.
5. Tool runs scans:
   - tag configuration/upstream data source lookup,
   - Perspective view static scan,
   - Vision window and template scan,
   - Designer search provider fallback.
6. Center pane renders a graph.
7. Right/bottom pane renders a table of evidence with location, resource type, usage type, confidence, and locate/open action.

### 3.2 Initial UI layout

- Top toolbar:
  - selected tag path field,
  - Browse button,
  - Refresh button,
  - toggles: Perspective, Vision, Search providers, Include inherited resources, Include scripts.
- Left:
  - tag selection tree.
- Center:
  - graph view: `OPC/PLC source → Ignition tag → usage resources → downstream parameters/views`.
- Bottom/right:
  - result table with columns:
    - Resource
    - Kind: Perspective View, Vision Window/Template, Script, Tag Definition, Named Query, unknown resource
    - Usage: direct binding, indirect binding, tag expression binding, tag history binding, property binding, script read, script write, parameter pass-through
    - Property/path within resource
    - Confidence: exact-static, resolved-static, text-match, dynamic-unresolved
    - Locate action

### 3.3 Example trace

Using the requested example, the tool should be able to produce a view like this:

```
OPC server: Rockwell-1
  └─ OPC item path ──► [default]MyNewTag
                          │
                          ├─► Perspective "MainView" / root container / props.text
                          │     usage: direct tag binding
                          │
                          ├─► Perspective "Overview" / embedded view "Detail"
                          │     usage: parameter pass-through, param "tagPath" = "[default]MyNewTag"
                          │        └─► "Detail" / label.props.text
                          │              usage: indirect tag binding via {view.params.tagPath}
                          │
                          ├─► Vision "Area Overview" window
                          │     usage: direct tag binding, component/property path when resolved
                          │
                          └─► Project script "util.tags"
                                usage: script read, system.tag.readBlocking
```

The graph should keep the difference between “this resource holds the tag path” and “this resource actually reads the tag” visible, which is what the parameter pass-through edges are for.

### 3.4 Tag selector options

Best candidate options, in order:

1. Reuse IA’s tag selection UI if stable enough. `DesignerContext.getTagBrowser()` returns the built-in tag browser frame, and an IA forum answer points to `TagBrowserTree#getBuilder`, `TagSelectionTreePanel`, `TagReferenceAction`, and `InsertTagAction` as ways to build tag selection UI from SDK-accessible Designer tag classes.[4][20]
2. If those classes are too internal or brittle, build a simple Swing `JTree` backed by `context.getTagManager().browseAsync(...)`. The `TagManager` API exposes asynchronous browse/read operations, and `ClientTagManager` adds Designer/client-specific tag configuration methods.[8][9]

The tag selector should support selecting normal tags, UDT instance members, and runtime properties such as `.Value` / `.Quality` / `.Timestamp` where possible. Tag properties are valid binding/read targets in Ignition, and the Tag Properties docs list both configured and runtime tag properties.[11]

## 4. Data sources and scan strategy

The tool is Designer-scope and static. It explains how a tag is wired into the project, so the primary evidence is tag configuration plus the saved project resources themselves. Designer search providers provide a fallback for resource types that do not have a structured scanner yet.

Runtime-only behavior is out of scope. The Tag Reference Tracker can show what a running system actually subscribed to, but the plan here is to answer the design-time question: where does this tag path appear, and how is it used.

### 4.1 Upstream tag configuration scan

For the selected tag, retrieve tag configuration through `ClientTagManager.getTagConfigsAsync(...)` where possible.[9]

Classify upstream source edges from tag properties:

- OPC tag: `valueSource = "opc"`, with `opcServer` and `opcItemPath`; this is how a tag such as `MyNewTag` can be linked back to an OPC server/device like `Rockwell-1`.[11]
- Reference/derived tag: `sourceTagPath` creates an upstream edge to another tag.[11]
- Expression tag: parse `expression` for referenced tags.
- Query tag: parse `query` and datasource metadata; tag dependencies may be dynamic and lower confidence.

For the user’s example, the graph should show:

`OPC Server Rockwell-1 / OPC Item Path … → [default]MyNewTag → Perspective/Vision usage nodes`

Assumption to verify: whether `opcServer` reliably names the PLC/device in the way the user expects. In Ignition, it is the configured OPC server name; the actual PLC/device may be encoded in the OPC item path or the OPC UA address space rather than the `opcServer` field alone.[11]

### 4.2 Project resource static scan

`DesignerContext.getProject()` returns a `DesignableProject`, which extends `ResourceCollection`.[4][14]

`ResourceCollection` can return effective resources, all resources including inheritance, and resources of a specific `ResourceType`.[15]

Individual `Resource` objects expose data keys and readers/streams for the files in the resource, which is the right API to inspect JSON/XML-like resource content without going directly to the filesystem.[16]

Static scanner responsibilities:

- Iterate active project resources through `getResources()` for effective resources.
- Optionally use `getAllResources()` or inheritance metadata when the UI toggle asks for inherited definitions.[15]
- Read textual data files via `Resource.getDataReader(key)` or `getDataStream(key)`.[16]
- Parse JSON/XML/text where known; fall back to exact text search.
- Store the `ResourcePath` and file key for every hit. `ResourceType` is a module/type pair and `ResourcePath` identifies module/type/path, which gives us stable resource identities for graph nodes.[17]

Perspective target:

- Perspective views are the highest-value first scanner because Perspective uses Views and Containers as the primary design units, and bindings are the standard mechanism for connecting component properties to tags or other values.[13]
- Perspective tag bindings can be direct, indirect, or tag-expression bindings. A direct tag binding binds a component property directly to a tag path and sets up a subscription; indirect bindings build a tag path dynamically using parameter references; tag-expression bindings compute the tag path from an expression.[12]
- Candidate parsing: recursively inspect Perspective view JSON for `propConfig` binding blocks and event/config parameter blocks. Treat exact direct tag bindings as high confidence; indirect and expression bindings as medium/high only when the selected path can be statically proven.

Vision target:

Vision windows and templates are first-class project resources. `WindowInfo.RESOURCE_TYPE` is public, and `WindowInfo` documents that the serialized bytes inside a window resource are a serialized `WindowInfo`, not a direct `FPMIWindow`.[27] Window and template data can be stored as binary or XML depending on the Vision Resource Encoding project property, so the scanner must not assume readable text.[31]

Two complementary routes:

1. Discovery and locate through `VisionSearchProvider`. It implements `SearchProvider` and exposes `WINDOW_PROVIDER_ID` and `TEMPLATE_PROVIDER_ID`, so it already knows how to enumerate windows and templates and produce searchable objects that can locate the result in the Designer.[29]
2. Structured analysis through Vision’s own model. `WindowInfo` gives window parameters, permissions, resource path, and serialized code plus encoding; the loaded `FPMIWindow` gives the root container and component tree. `VisionDesignerInterface` exposes the workspace and Designer context, and it is the sanctioned entry point for Vision-specific Designer integration.[27][28]

The loading path can come from the project browser: `DesignerContext.getProjectBrowserRoot()` returns the tree root, Vision's `WindowNode` wraps a window resource, and `WindowNode.getWindow()` returns the `FPMIWindow`.[4][32] That avoids writing a custom deserializer for the resource bytes.

For classification, Vision binding configuration classes are public and typed: `DirectTagBindingConfig`, `IndirectTagBindingConfig`, `ExpressionBindingConfig`, `TagHistoryBindingConfig`, `SQLQueryBindingConfig`, `NamedQueryBindingConfig`, and `PropertyBindingConfig` all implement `BindingConfiguration`.[27][28] A structured Vision scanner should walk each window’s component tree and read each component’s binding configuration where a public accessor exists, mapping results to the same usage taxonomy used for Perspective. The spike must confirm that accessor; if it does not exist, fall back to parsing the serialized window XML when the project uses XML encoding.

Template pass-through is part of the Vision model. Template instances reference a template path and supply template parameters; the template definition is a separate project resource. A tag path can therefore appear as a template parameter value in a window and be consumed by a binding inside the template.[30]

Performance caveat: deserializing every window to walk its component tree is heavier than a text scan. Pass 1 should use the search provider to narrow candidates; pass 2 should structurally load only the windows and templates that contain candidate hits. Cache results per project and invalidate on save.

### 4.3 Existing Designer SearchProvider scan

Designer has a search/replace abstraction. `DesignerContext` exposes registered search providers, and `SearchProvider` returns `SearchObject` instances whose text is searched and whose `locate()` method can bring focus to the result.[4][18][19]

This is a useful cross-module fallback:

- Javadoc lists known implementations including `ViewSearchProvider`, `VisionSearchProvider`, `NamedQuerySearchProvider`, `ScriptLibrarySearchProvider`, `TagSearchProvider`, and others.[18]
- This could give broad coverage faster than building first-party structured scanners for every resource type.
- It likely provides text-level evidence rather than semantic classification. Use it to find potential references and to support locate/open, but do not rely on it alone for “used as parameter vs direct binding” classification.[19]

Candidate behavior:

- Iterate search providers.
- Retrieve searchable objects for default/all categories where safe.
- Exact-match selected canonical tag path and common variants.
- Use `SearchObject.getOwnerName()`, `getName()`, `getText()`, and `locate()` for the result table.[19]
- Mark confidence as `text match` unless the provider/object class lets us classify more precisely.

### 4.4 Runtime reference tracking is out of scope

The Tag Reference Tracker answers a different question: what has a running Gateway observed since tracking began. It can be disabled, its history is incomplete by nature, and IA forum guidance says there is no supported scripting API for third-party use.[10][21]

That makes it a poor fit for a Designer tool whose job is explaining project configuration. Vision attribution in the tracker is also coarse, so it would not add precision to the Vision half of the feature.[22] Skip it for v1. If runtime observation is ever wanted, it belongs in a later optional Gateway RPC overlay, not in the core scan path.

## 5. Data model

### 5.1 Graph node types

- `TagNode`
  - canonical path, provider, tag name, property if selected
  - tag type/value source
- `UpstreamSourceNode`
  - OPC server, OPC item path, reference source tag, expression/query source
- `ResourceNode`
  - project, inherited/local status, resource path, resource type, display name
- `ComponentOrPropertyNode`
  - resource path, component path/name, property path
- `ParameterNode`
  - view/window/template parameter name and value source

### 5.2 Edge types

- `OPC_SOURCE`: OPC server/item → tag.
- `REFERENCE_SOURCE`: source tag → reference/derived tag.
- `DIRECT_TAG_BINDING`: tag → component property.
- `INDIRECT_TAG_BINDING`: tag or tag path pattern → component property.
- `TAG_EXPRESSION_BINDING`: expression result → tag subscription.
- `PROPERTY_BINDING`: property/parameter → property.
- `PARAMETER_PASS`: tag path string → view/template parameter.
- `SCRIPT_READ`: script → tag read.
- `SCRIPT_WRITE`: script → tag write.
- `TEXT_MATCH`: fallback edge when classification is unknown.

### 5.3 Result confidence

- `exact-static`: parsed structure directly matches selected canonical tag path.
- `resolved-static`: indirect/expression/parameter chain resolved to the selected tag with known constants.
- `text-match`: string occurrence with no structural certainty.
- `dynamic-unresolved`: expression/indirection probably related but cannot be resolved without runtime values.

## 6. Matching and normalization rules

The selected tag can appear in multiple textual forms. The scanner should normalize and search variants:

- `[provider]Folder/Tag`
- `Folder/Tag` when provider is the project default tag provider
- `[provider]Folder/Tag.value` or explicit property variants
- escaped JSON strings
- quoted script strings
- case-sensitive and case-insensitive checks should be configurable; Ignition paths are not always safe to treat case-insensitively.

Do not treat any substring match as definitive. Example: `[default]Area/MyNewTag` should not match `[default]Area/MyNewTagBackup` as an exact usage.

## 7. Classification details by target

### 7.1 Perspective direct tag binding

Detect:

- binding type `tag`
- direct mode if present
- config tag path equals selected tag or selected tag property

Graph:

`TagNode → DIRECT_TAG_BINDING → Perspective View / Component / Property`

Evidence to show:

- View path
- component path/name
- property path such as `props.text`
- binding config mode
- bidirectional flag if present, because bidirectional Perspective tag bindings can write back to the target.[12]

### 7.2 Perspective indirect/tag-expression binding

Detect:

- tag binding mode indirect or expression
- tag path template or expression contains selected literal, provider, path segments, or parameter references
- optional parameter resolution if parameter values are static or passed from parent view

Graph:

`TagNode → INDIRECT_TAG_BINDING or TAG_EXPRESSION_BINDING → Component property`

Confidence:

- exact if the selected tag path appears literally
- resolved if parameters can be statically resolved
- dynamic-unresolved otherwise

### 7.3 Parameter pass-through

The user specifically wants to know if a tag is “passed into a parameter.” This should be modeled separately from direct binding:

- Find component/view/template instances where a parameter/property equals a tag path string.
- Find downstream resources where that parameter is used in tag bindings, property bindings, expressions, or scripts.
- Create two edges:
  - `TagNode → PARAMETER_PASS → ParentResource parameter`
  - `ParameterNode → downstream binding/property/script`

This is the key difference between “tag used directly” and “tag path passed around.”

### 7.4 Script usage

Detection methods:

- Search provider text match across script library, event scripts, Perspective scripts, tag event scripts, etc.[18][19]
- Structured resource scanning where scripts are embedded in JSON/XML.

Classify heuristically:

- `system.tag.read*` / `readBlocking` / `readAsync` near tag path → read
- `system.tag.write*` / `writeBlocking` / `writeAsync` near tag path → write
- `system.tag.configure` / tag config APIs → configuration
- otherwise `TEXT_MATCH`

### 7.5 Vision usage

Vision should ship in v1 with two levels of precision.

Window/template level (always available):

- Enumerate Vision window and template resources and report every window or template that references the selected tag.[27][29]
- Include the window/template path, resource type, and window parameters in the result.
- Support locate/open through `SearchObject.locate()`, which is the same path the Designer's Find/Replace uses.[19][29]

Binding level (structured, best effort in v1):

- Walk the loaded window's component tree with `FPMIWindow.getRootContainer()`, and use `getPathForComponent(...)` / `getComponentForPath(...)` to express stable component paths in results.[27]
- Classify bindings using Vision's binding configuration types. In scope for v1: direct tag (`DirectTagBindingConfig`), indirect tag (`IndirectTagBindingConfig`), tag history (`TagHistoryBindingConfig`), and property bindings (`PropertyBindingConfig`).[27][28]
- Report SQL query, named query, and expression Vision bindings as generic binding hits without deep classification. They can be added later if they matter.
- Record the property name via `PropertyAdapter.getTargetPropertyName()` when the adapter is reachable; otherwise report the binding type and component path only.[27]
- Treat tags used inside Vision client event scripts as script usage (section 7.4), with `SCRIPT_READ` / `SCRIPT_WRITE` where the call pattern is clear.

Template pass-through:

- Template instances carry a template path plus parameter values. A tag path supplied as a template parameter creates `PARAMETER_PASS`, and the binding inside the template definition creates the downstream `DIRECT_TAG_BINDING` or `INDIRECT_TAG_BINDING` edge.[30]
- Report both ends so the user can see where the path enters and where it is consumed.

Encoding caveat: when the project uses binary Vision resource encoding, structured inspection depends on the Vision model rather than raw text. If the model accessor for a binding is unavailable, report the window-level hit and mark the binding classification as unknown rather than guessing.[31]

## 8. Candidate MVP phases

### Phase 0 — SDK spike

Purpose: verify public API viability before committing UI.

- Confirm module skeleton builds against Ignition 8.3 SDK and Java 17.[1][24]
- Confirm Tools menu item insertion using `MenuBarMerge`, `JMenuMerge`, and `WellKnownMenuConstants.TOOLS_MENU_*`.[5][6][7]
- Confirm dockable vs dialog approach.
- Confirm tag tree UI option: `TagSelectionTreePanel`/`TagBrowserTree` vs custom `TagManager.browseAsync` tree.[8][20]
- Confirm resource type IDs and data keys for Perspective views and Vision resources.[27]
- Confirm the Vision window-loading path and whether component binding configuration is reachable through a public accessor.[27][28]
- Confirm the default Vision Resource Encoding on a real 8.3.11 project.[31]

### Phase 1 — Designer-only static MVP

- Tools → Data Flow Visualizer action.
- Select tag.
- Upstream tag config display for OPC/reference/derived tags.[9][11]
- Static scan of active project resources using `DesignableProject` / `ResourceCollection` / `Resource` APIs.[14][15][16]
- Perspective direct tag binding detection.[12][13]
- Vision window/template discovery through `VisionSearchProvider` with window-level hits and locate.[29][30]
- SearchProvider fallback scan across registered providers.[18][19]
- Results table with locate where available.
- Simple graph view.

### Phase 2 — Binding-level detail

- Perspective indirect tag binding parsing and partial resolution.[12]
- Perspective tag-expression binding parsing.[12]
- Parameter pass-through edges for Perspective views and Vision templates.
- Vision binding classification: direct tag, indirect tag, tag history, and property binding.[27][28]
- Generic Vision binding hits for SQL/named query and expression bindings; deep classification deferred.
- Component paths and property names for Vision results.[27]
- Bidirectional write indication for Perspective tag bindings.[12]

### Phase 3 — Depth and UX

- Embedded view / template parameter propagation where resource formats are stable.
- Large-project performance: incremental scans, per-resource caching, cancellation.
- Graph layout controls and filtering by usage type.
- Export results as JSON/CSV for design reviews.

## 9. Risks and assumptions

1. Vision resource encoding is the main technical risk. Windows can be stored as binary, so structured inspection must go through Vision’s model rather than raw text; confirm the window-loading and binding-access path early.[27][31]
2. Loading every Vision window to walk its component tree is expensive on large projects. Use search-provider candidates first, then structurally inspect only matching windows, and cache per resource.[27]
3. Resource data keys and versions must be verified on a real 8.3.11 project. Vision uses `window.bin` / `window.xml` depending on resource version and encoding, and Perspective uses its own data file.[15][16][27]
4. Existing Designer search providers are good for broad coverage and locate actions, but the `SearchObject` abstraction is text-centric and not enough by itself to classify direct binding vs parameter pass-through.[18][19]
5. Do not depend on altering built-in right-click menus. Use the Tools menu and our own UI instead.[23]
6. Long scans must not run on the EDT. Use background workers/execution manager; marshal only UI updates to the EDT using Designer utilities.[25][26]
7. Project inheritance matters. `ResourceCollection.getResources()` returns effective resources, while `getAllResources()` includes resources across parent project inheritance; the UI needs an explicit inherited/local toggle.[15]
8. Precision is uneven by design. Some usages are structural (direct bindings), some are resolved (parameter chains), and some are text hits. Label them instead of presenting everything with equal confidence.

## 10. Open product questions

1. Scope: current project only, or include inherited parent projects by default?
2. What should “PLC Rockwell-1” mean in the graph: OPC server name, device name parsed from OPC item path, or a manually configured device mapping?
3. Should the module stay read-only, or eventually offer rename/refactor assistance? Read-only is safer for v1.
4. How should permissions be handled if some tag/project resources are restricted?
5. Is JSON/CSV export needed in v1, or later?

## 11. Recommended next step

Build a small SDK spike, not the full product:

- create a Designer-scoped module skeleton,
- add a Tools menu action,
- show a modeless dialog/dockable frame,
- embed or mock a tag selector,
- when a tag is selected, list tag config source data, Perspective view hits, and Vision window/template hits through `VisionSearchProvider`,
- for one known Vision window, confirm the window-loading and binding-access path end to end.

That spike will validate the critical unknowns before investing in the graph UI and structured Perspective/Vision parsers.

## Sources

[1] https://www.sdk-docs.inductiveautomation.com/docs/8.3/intro — Ignition SDK Programmer Guide 8.3 Introduction
[2] https://www.sdk-docs.inductiveautomation.com/docs/getting-started/anatomy-of-a-module/scopes-hooks-contexts — Scopes, Hooks, and Contexts
[3] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/designer/model/DesignerModuleHook.html — DesignerModuleHook Javadoc 8.3.11
[4] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/designer/model/DesignerContext.html — DesignerContext Javadoc 8.3.11
[5] https://www.sdk-docs.inductiveautomation.com/docs/programming-for-the-designer/creating-menus-and-toolbars — Creating Menus and Toolbars
[6] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/designer/model/menu/JMenuMerge.html — JMenuMerge Javadoc 8.3.11
[7] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/designer/model/menu/WellKnownMenuConstants.html — WellKnownMenuConstants Javadoc 8.3.11
[8] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/common/tags/model/TagManager.html — TagManager Javadoc 8.3.11
[9] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/client/tags/model/ClientTagManager.html — ClientTagManager Javadoc 8.3.11
[10] https://www.docs.inductiveautomation.com/docs/8.3/platform/tags/tag-diagnostics — Tag Diagnostics and Reference Tracker
[11] https://www.docs.inductiveautomation.com/docs/8.3/platform/tags/tag-properties — Tag Properties
[12] https://www.docs.inductiveautomation.com/docs/8.3/ignition-modules/perspective/working-with-perspective-components/bindings-in-perspective/tag-bindings-in-perspective — Perspective Tag Bindings
[13] https://www.docs.inductiveautomation.com/docs/8.3/ignition-modules/perspective — Perspective Overview
[14] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/designer/project/DesignableProject.html — DesignableProject Javadoc 8.3.11
[15] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/common/resourcecollection/ResourceCollection.html — ResourceCollection Javadoc 8.3.11
[16] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/common/resourcecollection/Resource.html — Resource Javadoc 8.3.11
[17] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/common/resourcecollection/ResourceType.html — ResourceType Javadoc 8.3.11
[18] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/designer/findreplace/SearchProvider.html — SearchProvider Javadoc 8.3.11
[19] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/ignition/designer/findreplace/SearchObject.html — SearchObject Javadoc 8.3.11
[20] https://forum.inductiveautomation.com/t/is-there-a-way-to-recall-a-tag-browser-via-the-sdk/104675 — Tag Browser UI via SDK forum thread
[21] https://forum.inductiveautomation.com/t/access-tag-reference-tracker-by-script/97943 — Access Tag Reference Tracker by Script forum thread
[22] https://forum.inductiveautomation.com/t/retrieving-all-tag-references-from-a-vision-window/107856 — Retrieving all tag references from a Vision Window forum thread
[23] https://forum.inductiveautomation.com/t/is-there-a-way-to-modify-the-right-click-context-popup-menu-via-the-sdk/66233 — Designer context menu modification forum thread
[24] https://github.com/inductiveautomation/ignition-sdk-examples/tree/ignition-8.3/perspective-component — Ignition SDK examples Perspective component
[25] https://www.sdk-docs.inductiveautomation.com/docs/8.3/to-83-upgrade-guide — Ignition 8.3 SDK Upgrade Guide
[26] https://www.sdk-docs.inductiveautomation.com/docs/8.3/appendix/useful-utility-classes — Useful Utility Classes
[27] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/factorypmi/application/model/WindowInfo.html — WindowInfo Javadoc 8.3.11
[28] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/vision/api/designer/VisionDesignerInterface.html — VisionDesignerInterface Javadoc 8.3.11
[29] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/factorypmi/designer/search/VisionSearchProvider.html — VisionSearchProvider Javadoc 8.3.11
[30] https://www.docs.inductiveautomation.com/docs/8.3/ignition-modules/vision/vision-windows — Vision Windows user manual 8.3
[31] https://www.docs.inductiveautomation.com/docs/8.3/ignition-modules/vision/vision-project-properties — Vision Project Properties (Resource Encoding)
[32] https://sdk.inductiveautomation.com/javadoc/ignition83/8.3.11/com/inductiveautomation/factorypmi/designer/model/navtree/WindowNode.html — WindowNode Javadoc 8.3.11
