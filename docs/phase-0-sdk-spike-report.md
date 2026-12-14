# Phase 0 — SDK spike report

Status: Phase 0 implementation complete; build, unit tests, and a first live run on
`samplequickstart` done. Two live follow-ups remain (§7).

Target: Ignition 8.3.11, Designer scope only, Java 17.

## 1. What Phase 0 delivered

- A Gradle multi-project module skeleton (`common`, `designer`) that builds an
  installable `.modl` against the 8.3.11 SDK.
- A Tools → Data Flow Visualizer menu item.
- A modeless spike window: IA tag tree on the left, probe results table + log on
  the right.
- Five runtime probes that answer the Phase 0 questions on a real project:
  environment/module presence, project resource types and data keys, tag
  configuration, Vision window/binding access, Designer search providers.

The spike window is disposable. It exists to print evidence, not to become the
Phase 1 UI.

### Phase 0 question status

| Question | Status |
|---|---|
| Skeleton builds against 8.3.11 SDK + Java 17 | Confirmed (build + 8 unit tests) |
| Tools menu insertion via `MenuBarMerge` / `JMenuMerge` | Confirmed (runtime install smoke test) |
| Dockable vs dialog | Decided: modeless `JDialog` for the spike; `getFrames()` remains the native option for Phase 1 |
| Tag tree: IA panel vs custom `browseAsync` tree | Confirmed: `TagSelectionTreePanel.fullBrowseTree()` is public and embedded |
| Resource type ids / data keys for Perspective + Vision | Confirmed live: `perspective/views` + `view.json`; `vision/windows` + `window.bin`; `vision/templates` + `template.bin` |
| Vision window loading + binding accessor | Accessor chain exists, but `WindowNode.getWindow()` returned null for an unopened window; live binding walk pending an open window |
| Vision search-provider scan | Call semantics found and fixed (`getCategories()` + `WhichWindows.All` + `NO_OP` progress); re-run pending |
| Default Vision Resource Encoding | Pending live project (§7 step 4); this project stores `window.bin` only |

## 2. Build facts (verified)

| Fact | Value |
|---|---|
| Build system | Gradle 8.2.1 wrapper, `io.ia.sdk.modl` 0.1.1 |
| Java | 17 (toolchain), Temurin 17.0.21 verified locally |
| Scopes | Designer only (`:common` → D, `:designer` → D), hook scope `D` |
| Module id | `com.zac.dataflowvisualizer` |
| SDK repositories | `https://nexus.inductiveautomation.com/repository/public/` |
| SDK coordinate shape | `com.inductiveautomation.ignitionsdk:<api>:8.3.11` are POM-only wrappers; the real jars come from `com.inductiveautomation.ignition:*:8.3.11` and `com.inductiveautomation.vision:*:12.3.11` |

Build output: `build/DataFlowVisualizer.unsigned.modl` (rename to `.modl` for install).
The generated descriptor is what we expect:

```xml
<id>com.zac.dataflowvisualizer</id>
<requiredIgnitionVersion>8.3.11</requiredIgnitionVersion>
<hook scope="D">com.zac.dataflowvisualizer.designer.DataFlowDesignerHook</hook>
<depends scope="D">com.inductiveautomation.vision</depends>
<jar scope="D">common-0.1.0.jar</jar>
<jar scope="D">designer-0.1.0.jar</jar>
```

`./gradlew clean build` also runs the `common` unit tests (8 tests, all passing).
Note: `moduleDependencies` is the 8.1-era DSL; the 8.3 plugin supports
`moduleDependencySpecs { register(...) { scope; required } }`. Plugin 0.1.1 only
exposes `moduleDependencies`, and for an 8.3 target it marks the dependency
required, which matches v1 (Vision ships with the product).

## 3. API findings that change the plan

### 3.1 Tools menu — confirmed by compilation

`DesignerModuleHook.getModuleMenu()` → `MenuBarMerge` (constructed with a module
id) → `JMenuMerge(WellKnownMenuConstants.TOOLS_MENU_NAME)` holding the action →
`menu.add(WellKnownMenuConstants.TOOLS_MENU_LOCATION, toolsMenu)`.

`MenuBarMerge` inherits `add(int, IMenuMergeModel)` from `AbstractMenuMerge`; the
location overload is the one to use. `TOOLS_MENU_NAME` names the target menu,
`TOOLS_MENU_LOCATION` is the insertion index.

Runtime smoke test (outside Designer, platform jars on the classpath): calling
`merge.install(new JMenuBar())` installs one Tools menu containing one item,
"Data Flow Visualizer". Note `MenuBarMerge.createMenu()` throws
`UnsupportedOperationException` in 8.3.11 — a merge model is only usable through
`install(...)`. `getName()` is null on a `MenuBarMerge`; the module id lives in
`getMenuId()`.

### 3.2 Tag selection — use IA's panel, not a custom tree

`com.inductiveautomation.ignition.designer.tags.tree.selection.TagSelectionTreePanel`
is public in the 8.3.11 Designer API:

- `static TagSelectionComponent fullBrowseTree(DesignerContext)`
- `static TagSelectionComponent tabbedPanel(DesignerContext)`
- `static TagSelectionComponent simpleSingleProvider(DesignerContext, String)`

`TagSelectionComponent` exposes `getSelectedTagPath()`, `getSelectedTagPaths()`,
`setSelectedTagPath(...)`, `hasPath(...)`, `reset()`. The spike embeds
`fullBrowseTree` directly. This removes the "custom `TagManager.browseAsync`
tree" fallback from the plan: IA's own browser gives providers, folders, UDTs,
and the recent-paths tab for free.

### 3.3 Vision binding configuration is reachable without parsing XML

This was the main unknown in the spec, and it resolves positively:

```
ProjectBrowserRoot
  └─ WindowNode.getWindow()                       // FPMIWindow
       ├─ getRootContainer()                      // BasicContainer
       ├─ getPathForComponent(Component)          // stable component path
       └─ getInteractionController()              // InteractionController
            └─ getAllAdaptersForTarget(Component) // Adapter[]
                 └─ (SearchablePropertyAdapter) getBindingConfiguration()
                      └─ DirectTagBindingConfig     .tagPath, .bidirectional
                         IndirectTagBindingConfig   .path, .references
                         TagHistoryBindingConfig    .tagPaths, .indirection
                         PropertyBindingConfig      .propertyPath, .isBidirectional()
```

Supporting types verified in `vision-client.jar` and `vision-designer.jar`:
`InteractionController.getAllAdaptersForTarget`, `SearchablePropertyAdapter`
(implemented by `SimpleBoundTagAdapter`, `IndirectTagBindingAdapter`,
`TagHistoryAdapter`, `SimpleBoundPropertyAdapter`, and others),
`PropertyAdapter.getTargetPropertyName()`, `ComponentVisitor.walk(VisionContainer, ...)`.

Consequences:

- Phase 1 Vision results can be component/property/binding-level, not only
  window-level.
- No dependency on Vision Resource Encoding for classification, as long as the
  window is loaded.
- The window-level fallback stays as a safety net for windows that fail to load.

### 3.4 Caveats that constrain the implementation

- **Adapters exist only after a window is initialized.** `getWindow()` on a
  `WindowNode` may load lazily; `getInteractionController()` can return null for
  an unloaded window. The probe reports `loaded=false` instead of guessing.
- **Template nodes are not windows.** `TemplateNode.getTemplate()` returns a
  `VisionTemplate` (a `BasicContainer`/`TopLevelContainer`) with no
  `FPMIWindow` interaction controller. Template binding enumeration needs its own
  accessor, still an open item.
- **Window loading is Swing work.** The spike marshals it to the EDT with a hard
  timeout and a cap of five windows. Phase 1 needs a background loader instead of
  EDT work; the public API does not advertise a deserialize-off-EDT entry point
  beyond the Designer's own workspace loading.
- **`getAllAdaptersForTarget` returns all adapters**, including non-tag ones
  (actions, queries). Classification must check the `BindingConfiguration`
  subtype, which the probe does.

### 3.5 Resource identity and data keys

- `WindowInfo.RESOURCE_TYPE` is public; window data keys are
  `window.bin`, `window.xml`, `thumbnail.png` (`WINDOW_BINARY_KEY`,
  `WINDOW_XML_KEY`, `TopLevelContainerInfoBase.THUMBNAIL_KEY`).
- `TemplateInfo` exposes `TEMPLATE_BINARY_KEY`, `TEMPLATE_XML_KEY`,
  `DROP_TARGET_KEY`; it has no public `RESOURCE_TYPE` constant, so templates must
  be identified by resource type id discovered at runtime.
- Perspective resource type ids are not defined by a public constant in
  `perspective-common`. The inventory probe therefore groups all resources by
  `ResourceType.moduleId()/typeId()` and prints the actual ids and data keys from
  the open project. Phase 1 should read that output once and then bake the
  constants into the Perspective scanner.

### 3.6 Search provider fallback

`DesignerContext.getSearchProviders()` returns the registered providers;
`getSearchProvider(id)` resolves one by id. `VisionSearchProvider` publishes
`WINDOW_PROVIDER_ID` and `TEMPLATE_PROVIDER_ID`, and `SearchObject` provides
`getOwnerName()`, `getName()`, `getText()`, and `locate()`.

The probe lists every provider, then runs both Vision providers over all
searchable objects and counts boundary-safe tag-path hits. Text results carry
`TEXT_MATCH` confidence; `locate()` is available for the Phase 1 result table but
is not invoked by the probe.

## 4. Tag configuration path

`ClientTagManager.getTagConfigsAsync(List<TagPath>, false, false)` returns
`TagConfigurationModel` (extends `TagConfiguration`). Properties are read from
`getTagProperties()` (`BoundPropertySet.getValues()` → `PropertyValue`), which
avoids guessing property names. The probe additionally highlights
`valueSource`, `opcServer`, `opcItemPath`, `sourceTagPath`, `expression`, and
`query` when present, which is the upstream edge for the graph.

`TagPathParser.parseSafe(String)` is the right constructor for user/tree input.

## 5. Code layout

```
common/
  ModuleMeta.java                 module id/name constants
  TagPathVariants.java            path variants + boundary-safe matching (+ tests)
designer/
  DataFlowDesignerHook.java       hook, Tools menu, dialog lifecycle
  DataFlowDialog.java             spike window (tag tree, results, log)
  spike/SpikeRunner.java          probe orchestration, failure isolation
  spike/EnvironmentProbe.java     Java version, project, Vision/Perspective presence
  spike/ProjectInventoryProbe.java resource types, data keys, versions
  spike/TagConfigProbe.java       tag configuration and upstream source properties
  spike/VisionProbe.java          window loading, adapter/binding enumeration
  spike/SearchProviderProbe.java  provider registry + Vision text search
```

`TagPathVariants` encodes the matching rule from the spec: a substring is not a
usage. `[default]Area/MyNewTag` does not match `[default]Area/MyNewTagBackup` or
`[default]Area/MyNewTag/Child`.

## 6. Live run — samplequickstart

First run against a real 8.3.11 Designer with the `samplequickstart` project
(291 resources, 200 Perspective views, 1 Vision window, 1 template).

### Confirmed

- Module loaded; Tools menu opened the spike window; tag tree selected
  `[Sample_Tags]Random/RandomInteger1`.
- Both Vision and Perspective modules present:
  `VisionDesignerImpl` and `perspective.designer.DesignerHook`.
- Tag configuration: `valueSource=opc`, `opcServer=Ignition OPC UA Server`,
  `opcItemPath=ns=1;s=[Sample_Device]_Meta:Random/RandomInteger1`. Upstream edge
  extraction works.
- Resource ids and data keys (now facts, not guesses):

  | Module / type | Data keys | Observed count |
  |---|---|---|
  | `com.inductiveautomation.perspective / views` | `view.json`, `thumbnail.png` | 200 |
  | `perspective / page-config` | `config.json` | 1 |
  | `perspective / session-props` | `props.json` | 1 |
  | `perspective / session-scripts` | `data.bin` | 1 |
  | `perspective / style-classes` | `style.json`, `data.bin` | 62 |
  | `com.inductiveautomation.vision / windows` | `window.bin`, `thumbnail.png` | 1 (+folder) |
  | `vision / templates` | `template.bin`, `thumbnail.png` | 1 (+folder) |
  | `vision / client-tags` | `data.bin` | 1 |
  | `ignition / named-query` | `query.sql` | 11 |
  | `ignition / global-props` | `data.bin` | 1 |
  | `reporting / reports` | `data.bin` | 5 |

- `getResourcesOfType(WindowInfo.RESOURCE_TYPE)` returns 1 window while
  `getResources()` grouped by type counts 2 — the folder entry is included in the
  latter and excluded by the typed lookup. Use the typed lookup for scans.

### Failures found (and what they mean)

1. **`WindowNode.getWindow()` returned null for the unopened window**
   (`loaded=false`). Structured binding walking requires the window to be open in
   the Designer workspace. Window-level analysis must not depend on this call.
2. **Vision search providers returned 0 objects.** Root cause found in the
   8.3.11 bytecode: `retrieveSearchableObjects(categories, searchObjects, progress)`
   maps a null/empty `searchObjects` to `WhichWindows.Open`, and an empty
   `categories` collection to `Collections.emptyIterator()`. With no Vision window
   open, both providers scanned nothing. Passing null `progress` would also NPE at
   `setProgressMax`.
   Correct call:
   ```java
   provider.retrieveSearchableObjects(
       provider.getCategories(),          // non-empty
       List.of(WhichWindows.All),         // scan every window/template
       TaskProgressListener.NO_OP);       // never null
   ```
   The probe was updated to this call; the next run should report non-zero objects.

### Still open

- Re-run after the fix to confirm window/template objects and tag matches.
- Vision Resource Encoding: `window.bin` present, no `window.xml`, so this project
  stores binary resources (the project property still needs a manual look to say
  whether that is the default).
- Structured Vision bindings need an open window (see failure 1). Phase 2 should
  either open windows through the workspace or use the search provider's own
  `InstanceCache`-backed cursor.



## 7. Remaining live checks

Re-install the rebuilt module and run again:

1. Tools → Data Flow Visualizer, select `[Sample_Tags]Random/RandomInteger1`.
2. **Search providers**: expect non-zero `objects` for the Windows and Templates
   providers now that the call uses `getCategories()` + `WhichWindows.All` +
   `TaskProgressListener.NO_OP`. If objects are still 0, the provider's root
   folder is not populated and that path needs a different entry point.
3. **Vision bindings**: open the `Testing` window first, re-run, and expect
   `loaded=true` with adapters/binding configs. If a direct binding on that tag
   exists, expect a `**` match line.
4. Project Properties → Vision → Resource Encoding: record whether this project
   is binary or XML (data keys already show `window.bin` only).
5. Copy the report.

## 8. Phase 1 implications

- Keep `TagSelectionTreePanel`, drop the custom tag-browser fallback.
- Build the Vision scanner on `InteractionController` + binding configs; keep the
  resource-level scan as the fallback for unloaded windows.
- Resolve the template binding accessor (open item) before promising template
  component-level results.
- Do not run window loading on the EDT in the real tool; design the scan around
  the Designer workspace's loaded windows and a bounded background loader.
- Perspective still needs its own structured JSON scanner; Phase 0 only proves
  resource identification and data keys.

## Sources

- Ignition 8.3.11 Javadoc: `DesignerModuleHook`, `MenuBarMerge`, `JMenuMerge`,
  `WellKnownMenuConstants`, `DesignerContext`, `TagSelectionTreePanel`,
  `TagSelectionComponent`, `WindowInfo`, `WindowNode`, `TemplateNode`,
  `InteractionController`, `SearchablePropertyAdapter`, `BindingConfiguration`
  and the `factorypmi.application.binding.interchange` config classes.
- SDK guide 8.3: module anatomy, project structure, creating menus and toolbars,
  environment setup.
- Local jar inspection (`javap`) of `designer`, `common`, `client-api`,
  `vision-client`, `vision-designer`, `perspective-common` at 8.3.11 / 12.3.11 /
  3.3.11.
