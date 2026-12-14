# Phase 2 — Vision binding-level loading spike

Status: jar-level research complete (bytecode read with `javap -p -c` on the 8.3.11
SDK jars). No source or build files touched. One live Designer run still required to
confirm three runtime behaviours; see §7.

Target: Ignition 8.3.11, Designer scope, Java 17.
Question: get Vision window/template **binding-level** data (window, component path,
property, binding type, tag path) for every window, **without opening editor tabs**.

## 0. Verdict

| # | Question | Answer | Confidence |
|---|---|---|---|
| 1 | Search object granularity | One object per **`@Searchable` field of one binding config**, not per component. `getOwnerName()` = `windowPath - componentPath.property`; `getName()` = `<localized binding-type label> /<field path>`; `getText()` = the single field value (e.g. `tagPath`). The typed `BindingConfiguration` is **not** reachable from the `SearchObject`. | High — bytecode direct |
| 2 | Public non-tab decode | **Yes.** `window.bin` / `template.bin` are gzip-compressed serialized XML; `DesignerContext.deserialize(byte[], Logger)` decodes them to `FPMIWindow` / `VisionTemplate` with no cache, lock or tab. `new WindowCache(ctx)` is not needed and is a bad idea. | High for the API chain; Medium that every resource variant decodes (live test) |
| 3 | Are bindings live after decode? | **Yes, adapters and their configs are restored by deserialization.** `initialize()` / `connectAdapters()` only *subscribe* them (and must not be called in a scan). | Medium-High — inferred from IA's own search path; live test pending |
| 4 | Template binding accessor | `VisionTemplate.getInteractionController()` → `DefaultInteractionController.getPropertyAdapters()` — the template analogue of `FPMIWindow`. Same call shape as windows. | High for the accessor; Medium for populated-by-decode |
| 5 | Phase 2 approach | **(b) + (c-lite) hybrid**: structured decode from resource bytes for closed resources, live `WindowNode.getWindow()` only for windows already open; `VisionSearchProvider` kept as a locate/breadth fallback, never as the evidence source. | Recommended |

## 1. What the Vision search objects actually contain

### 1.1 Provider shape

`VisionSearchProvider` is instantiated twice by `VisionDesignerImpl.initSearchProviders()`:

```java
// vision-designer.jar
public VisionSearchProvider(VisionDesignerImpl designer, String id, String resourceType,
                            FolderNode rootNode, VisionSearchProvider.CursorCreator creator);
// ids: "com.inductiveautomation.vision.Windows" / "com.inductiveautomation.vision.Templates"
//      (constants WINDOW_PROVIDER_ID / TEMPLATE_PROVIDER_ID), labels "Windows"/"Templates"
//      creator = WindowCursor::new / TemplateCursor::new
```

The constructor itself does `new InstanceCache(designer)`. (Earlier notes said the
provider takes an `InstanceCache`; it does not — it owns one, keyed on
`VisionDesignerImpl`, not on `DesignerContext`.) Retrieve the live instance with
`designerContext.getSearchProvider(VisionSearchProvider.WINDOW_PROVIDER_ID)` rather
than constructing a second one.

`CursorCreator.createCursor(ResourcePath, InstanceCache, TaskProgressListener, int, Collection<VisionSearchCategories>)`
— one cursor per window/template id returned by `getIds(WhichWindows)`.

### 1.2 Cursor tree per resource

| Cursor | Emits | Evidence |
|---|---|---|
| `WindowCursor` | two `ComponentCursor`s: pseudo-component `"_parent"` (window-level props: title, parameters, …) and the root container's path | `ldc "String _parent"`; second cursor uses `window.getPathForComponent(window.getRootContainer())` |
| `TemplateCursor` | one `ComponentCursor` at `template.getName()`; `next()` returns null after that | `checkcast VisionTemplate` → `CachedComponent(cache, templateId, template.getName())` |
| `ComponentCursor` | sub-cursors selected by category (below) | constructor bytecode switch on `VisionSearchCategories` |
| `ComponentCursor$BindingIterator` | one `SearchablePropertyAdapterCursor` **per adapter** | `window().getInteractionController().getAllAdaptersForTarget(component())`, filter `instanceof SearchablePropertyAdapter`, then `new SearchablePropertyAdapterCursor(comp, adapter.getBindingConfiguration(), adapter.getTargetPropertyName())` |
| `ComponentCursor$ChildCursor` | recurses into children when the component is a `VisionContainer` | `instanceof Vision/api/.../VisionContainer` |

Category → sub-cursor map: `ComponentProperties` → `PropertyIterator` (+
`DynamicPropertyIterator` for `DynamicPropertyProvider`); `Scripts` → `EventIterator`,
`CustomFunctionIterator`, `ExtensionFunctionIterator`; `PropertyBindings` →
`BindingIterator`; `Security` → `SecuritySettingsIterator`. Children are always walked.

### 1.3 Anatomy of a `PropertyBindings` object

`SearchablePropertyAdapterCursor` reflects over the `BindingConfiguration` and creates
one object per field annotated `@Searchable` (`com.inductiveautomation.factorypmi.application.binding.interchange.Searchable`):

- `String` field → `StringFieldSearchObject`
- `Integer` field → `IntegerFieldSearchObject`
- `Map` field → one `MapEntrySearchObject` per entry whose value is a `String`, else recurses
- `List` / `String[]` → one `ListEntrySearchObject` / `StringArraySearchObject` per element

`AbstractBindingConfigSearchObject` (the shared superclass) implements the three
accessors as follows (bootstrap string constants shown):

| Accessor | Recipe | Example |
|---|---|---|
| `getOwnerName()` | `windowPath + " - " + componentPath + "." + targetProperty` (`"\u0001 - \u0001.\u0001"`) | `Main Windows/Overview - Root Container/Status Label.text` |
| `getName()` | `namePath + fieldName`; root `namePath` = `BundleUtil.getStringLenient("fpmi.Bindings." + cfg.getBindingType()) + " /"`; nested recursion uses `"%s%s[%s] / "` | `Direct Tag Binding /tagPath` |
| `getText()` | the field value itself | `[default]Plant/Line1/Speed` |

`CachedComponent.getWindowPath()` = `windowId.getFolderPath()` (no type prefix);
`getComponentPath()` = the stored string, `"_parent"` for the window itself.

`@Searchable` fields per config type (verified field-by-field in the constant pool):

| Config (`getBindingType()`) | Searchable fields → objects per binding |
|---|---|
| `DirectTagBindingConfig` (`tag`) | `tagPath` → 1 |
| `IndirectTagBindingConfig` (`indirect-tag`) | `path`, `references` (map) → 1 + N |
| `TagHistoryBindingConfig` (`tag-history`) | `tagPaths`, `indirection`, `startDate`, `endDate`, `rangeLength`, `intervalLength`, `returnSize`, `polling` → many |
| `PropertyBindingConfig` (`property`) | `propertyPath` → 1 |
| `ExpressionBindingConfig` (`expression`) | `expression` → 1 |
| `SQLQueryBindingConfig` (`sql`) | `query`, `datasource`, `updateQuery`, `fallbackValue` → up to 4 |
| `NamedQueryBindingConfig` (`named-query`) | `path`, `pushPath`, `arguments`, `pushArguments` → 2 + N |
| `CellUpdateBindingConfig` (`cell`) | `updates` (list of `Spec`, recursed) |
| `ExtensibleBindingConfig` (`extensible`), `DBBrowseBindingConfig` (`sql-browse`), `PropertyColormapBindingConfig` (`property-colormap`) | analogous |

### 1.4 Consequence for Phase 2

- **Good**: `PropertyBindings` is fine-grained and already carries everything the
  graph needs *except* the binding type: owner = window + component + property,
  text = the configured (unresolved) tag path or reference expression.
- **Bad**: the `BindingConfiguration` lives in a package-private field
  (`SearchablePropertyAdapterCursor.config`); no public getter. To learn the type you
  would have to parse the localized `getName()` prefix or the field name — both
  fragile (the prefix is bundle-localized, so `Direct Tag Binding` becomes
  `Direktbindung` in a German Designer).
- Therefore the search provider is a good **cross-check and locate** source, and a
  poor **type-of-record** source. This is the main reason to prefer §2.

## 2. Public, non-tab decode path

### 2.1 The resource bytes are self-contained

`WindowCache.projectResourceToWindowInfo(Resource)` reads exactly:
attributes `open-on-start`, `about-window`, `xml-format-version`, `parameter-names`;
data keys `permissions.json`, then `window.bin` (as `SerializationEncoding.BINARY`) or
`window.xml` (`XML`). `TemplateManager.projectResourceToTemplateInfo(Resource)` reads
`template.bin` / `template.xml` / `droptarget.bin|.xml` / `thumbnail.png`. **There is no
separate bindings data key** — bindings are inside that one blob.

`WindowInfo.getInputStream(Tracker)` proves the container format:

```
switch (serializedCodeEncoding) { XML -> raw ByteArrayInputStream
                                  BINARY, AUTO -> new GZIPInputStream(in, 4096) }
```

so `window.bin`/`template.bin` = **gzip-compressed serialized XML**. Public constants:
`WindowInfo.WINDOW_BINARY_KEY = "window.bin"`, `WINDOW_XML_KEY = "window.xml"`,
`WindowInfo.RESOURCE_TYPE`; `TemplateInfo.TEMPLATE_BINARY_KEY` / `TEMPLATE_XML_KEY`.

### 2.2 The decode call (fully public API)

`XMLDeserializer.deserialize(byte[]|InputStream)` auto-detects gzip and the binary XML
variant (`isGZipped(byte[])`, `isBinaryFormat(PushableInputStream)`), and the
Designer context hands out a **fully configured** deserializer:

```
DesignerContextImpl.createDeserializer()
  -> new XMLDeserializer()
  -> IgnitionDesigner.configureDeserializer(d)        // iterates every loaded module hook
       -> VisionDesignerImpl.configureDeserializer(d)
            -> ClientContextImpl.configureDeserializer(d)   // ColorState, LayoutConstraints,
                                                            // Shape, Component, TagQuality handlers
                                                            // + ClassNameResolver aliases
DesignerContextImpl.deserialize(byte[], Logger)
  -> XMLDeserializer.deserialize(createDeserializer(), bytes, logger)   // returns rootObjects.get(0)
```

So the whole path for a closed window is:

```java
byte[] bytes = designerContext.getProject()
        .getResource(windowPath)                       // ResourcePath (WindowInfo.RESOURCE_TYPE)
        .flatMap(r -> r.getData(WindowInfo.WINDOW_BINARY_KEY)
                       .or(() -> r.getData(WindowInfo.WINDOW_XML_KEY)))
        .map(ImmutableBytes::getBytes)
        .orElseThrow();

Object root = designerContext.deserialize(bytes, Logger.getLogger("dfv.vision"));
FPMIWindow window = (FPMIWindow) root;                 // one root object
DefaultInteractionController ic = (DefaultInteractionController) window.getInteractionController();
```

Templates are identical with `TemplateInfo.TEMPLATE_BINARY_KEY` / `TEMPLATE_XML_KEY`
and `VisionTemplate` as the root type.

No `WindowCache`, no `TemplateManager`, no `Workspace`, no lock, no tab, no
`WindowInfo.windows` mutation.

### 2.3 Why `new WindowCache(designerContext)` is viable but wrong

`WindowCache(ClientContext)` is public and `DesignerContext extends ClientContext`, and
`getWindowInfo(ResourcePath)` does read `context.getProject()` and deserialize on
demand — so it would work in isolation. Do not use it:

- Its `windows` map is filled by `applyDiff(...)`, which only the Designer's own
  instance receives. A second cache never sees project changes and has no invalidation
  hook other than manual `clear(path)` — stale `WindowInfo` after every save.
- `openWindow(String, List<String>, boolean)` is public but ends in
  `WindowInfo.notifyWindowOpened(window)`, i.e. it registers the instance as an *open
  window* in a `WindowInfo` you own, and only `_loadWindow` is `private`. You would be
  reimplementing half of `InstanceCache` and inheriting its bookkeeping.
- Two live caches double the memory cost per window (`WindowInfo` holds
  `serializedCode` *and* a `SoftReference`/`alwaysCacheRef` to the decoded window).

Same verdict for `new TemplateManager(ctx)`: its constructor registers a project
change listener (`TemplateManager$TemplateInternalProjectChangeListener`), so a second
instance leaks a listener per project open/close cycle. If a manager is genuinely
needed, use the module's own:
`((VisionDesignerImpl) designerContext.getModule(VisionDesignerImpl.MODULE_ID)).getRoot().getTemplateManager()`
— but §2.2 makes it unnecessary.

### 2.4 What `InstanceCache` / the search provider does under the hood

`InstanceCache.getWindow(ResourcePath)` (bytecode):

- `WindowInfo.RESOURCE_TYPE` → `designer.getRoot().getWindowCache().openWindow(path.getFolderPath(), null, false)`;
  `null` return → `throw new WindowLockedException()`.
- `TemplateManager.RESOURCE_TYPE` → if `workspace.isOpen(path)` reuse
  `workspace.findDesignableContainer(path)`, else
  `designer.getRoot().getTemplateManager().getTemplateInstance(path.getFolderPath())`.

and `VisionSearchProvider.notifySearchClosed()` → `InstanceCache.closeAndSerialize()`,
which walks every cached, non-workspace-open container and calls
`WindowWorkspace.onClose(container)` with `COMMIT_HINT=false`. `VisionSearchProvider$1.onFinished()`
(the returned aggregator) calls `releaseUnmodifiedLocks()`, which does the same for
unmodified entries. So the built-in provider is already a "deserialize everything
without tabs" engine — but it does it **inside the Designer's shared window cache and
workspace bookkeeping**, holds every decoded window until the search closes, and, being
a singleton with one `InstanceCache`, is not re-entrant with the user's own Find
session. Great precedent; poor API to build a scanner on.

## 3. Are bindings initialised without the workspace?

**Yes — at deserialization time, not at workspace time.** Evidence chain:

1. There is only one blob per resource and no bindings data key (§2.1), so binding data
   must live in the object graph.
2. `FPMIWindow` exposes `getInteractionController()` / `setInteractionController(...)`;
   `VisionTemplate` likewise; its constructor already does
   `interactions = new DefaultInteractionController()`. So the controller is a bean
   property and is serialized with the container.
3. `DefaultInteractionController` exposes `getPropertyAdapters()` / `setPropertyAdapters(...)`
   (`HashMap<PropertyKey, PropertyAdapter>`) and `getGeneralAdapters()` /
   `setGeneralAdapters(...)` — also bean properties, no `transient`, no exclusion
   annotation. Adapter state (`AbstractPropertyAdapter.target`,
   `targetPropertyName`, `AbstractTagAdapter.tagPathString`, `IndirectTagBindingAdapter.references`)
   is likewise plain fields with getters/setters.
4. The product would lose every binding across a Designer restart otherwise, and it
   does not.
5. `WindowCache._loadWindow` performs **only** `getInputStream` → `createDeserializer()`
   → `deserialize` → `notifyWindowOpened` → `setNameBypass` → `setResourcePath`. No
   `initialize`, no `startup`, no `connectAdapters`. The very next step in IA's search,
   `ComponentCursor$BindingIterator`, then reads `getAllAdaptersForTarget(...)` and
   `getBindingConfiguration()` from that object. IA's own Find therefore depends on
   adapters existing right after deserialization.

What `initialize` / `initializeUIRoot` actually add
(`FPMIWindow.initializeUIRoot(VisionClientContext, DefaultInteractionController, VisionContainer, boolean, LoggerEx)`):
`interactionController.connectAdapters(context)` (log line "Connecting adapters"), then
template pre-deserialization. `connect(...)` subscribes tag listeners. **Never call it
in a read-only scan** — it creates subscriptions and requires a `VisionClientContext`.

Reading configs directly (per adapter, no reflection, no locale):

```java
for (PropertyAdapter pa : ic.getPropertyAdapters().values()) {
    if (pa instanceof SearchablePropertyAdapter spa) {          // vision-client.jar
        BindingConfiguration cfg = spa.getBindingConfiguration(); // typed: DirectTagBindingConfig, ...
        String property = pa.getTargetPropertyName();
        String componentPath = window.getPathForComponent(pa.getTarget()); // "_parent" for the window
    }
}
// non-property adapters (actions, navigation, SQL update): ic.getGeneralAdapters()
```

`getBindingConfiguration()` is a cheap *constructor call over the adapter's fields*,
not a live query — e.g. `SimpleBoundTagAdapter` returns
`new DirectTagBindingConfig(getTagPathString(), isBidirectional(), getFallbackDelay(), isOverlayOptOut(), colorMappingTable)`,
and `IndirectTagBindingAdapter` rebuilds `Map<Integer,String>` from
`PropertyListenerDescriptor.getPath()`. Values are the **configured, unresolved** text
(`{1}/Speed`), which is exactly what a static analysis wants.

## 4. Templates

`VisionTemplate implements TopLevelContainer` and has
`public InteractionController getInteractionController()` (field created in its
constructor) plus `getPathForComponent(Component)` / `getComponentForPath(String)`.
So answer to Q4 is: **yes, the same accessor exists** —
`((DefaultInteractionController) template.getInteractionController()).getPropertyAdapters()`.

Two differences from windows, both verified:

- `TemplateNode.getTemplate()` may return null/null-ish for a closed template; the
  supported reload path is `TemplateManager.getTemplateInstance(String)` (public, throws
  `TemplateNotFoundException` / `SerializationException`) or the direct decode in §2.2
  using `TemplateInfo.TEMPLATE_*_KEY`. `getTemplateInstance` internally does
  `context.deserialize(info.getSerializedBytes(), log)` and then the static
  `TemplateManager.initDeserializedTemplate(id, info, template)` — which only calls
  `setResourcePath` and stamps `vision.orig.length`. Nothing binding-related happens
  outside deserialization, which reinforces §3.
- A template instance nested inside a window is its own `TopLevelContainer` with its
  own controller. The enclosing window's controller only holds the *parameter*
  pass-through bindings that target the instance's properties. A scan must, for each
  child that is `instanceof TopLevelContainer`, read that child's controller too
  (`ComponentVisitor.walk(VisionContainer, visitor)` reaches them; `ChildCursor` shows
  the same recursion inside IA's search).

## 5. Recommended Phase 2 approach

**(b) structured decode as the primary source, (c-lite) live read for already-open
windows, (a) search provider demoted to fallback + locate.** Do not adopt (c) as the
baseline (it is what Phase 1 has and it is why Vision results are window-level today).

Pipeline per scan (background worker, never EDT):

1. Enumerate resources: `designerContext.getProject().getResourcesOfType(WindowInfo.RESOURCE_TYPE)`
   and the template type (via `TemplateManager.RESOURCE_TYPE` when present).
2. For each resource, if the Designer already has it open
   (`ProjectBrowserRoot` → `WindowNode.getWindow() != null`, or
   `VisionDesignerImpl.getWorkspace().isOpen(path)`), read that live container — it has
   the user's unsaved edits. Otherwise decode the bytes with
   `designerContext.deserialize(...)` from step §2.2.
3. From the `TopLevelContainer`, take
   `(DefaultInteractionController) getInteractionController()`, iterate
   `getPropertyAdapters().values()`, keep `SearchablePropertyAdapter`, call
   `getBindingConfiguration()`, and switch on the concrete config class (or on
   `getBindingType()`: `tag`, `indirect-tag`, `tag-history`, `property`, `expression`,
   `sql`, `named-query`, `cell`, `sql-browse`, `property-colormap`, `extensible`).
   Record: resource path, `getPathForComponent(adapter.getTarget())`,
   `getTargetPropertyName()`, binding type, and the raw tag text
   (`DirectTagBindingConfig.tagPath`, `IndirectTagBindingConfig.path` + `references`,
   `TagHistoryBindingConfig.tagPaths` + `indirection`, `PropertyBindingConfig.propertyPath`).
4. Recurse into child `TopLevelContainer`s for nested templates; also emit
   `getGeneralAdapters()` rows (actions/nav) if the graph should show those.
5. Cache per resource keyed by `Resource.getDataDigest(dataKey)` (cheap, per-data-key,
   changes on save). Drop the decoded window immediately after extraction — do not
   retain `FPMIWindow`s (they are `JInternalFrame`s).
6. Keep `VisionSearchProvider` only for `SearchObject.locate()` navigation and as the
   fallback when decode throws on a resource (report those rows as `text-match`).

Threading: build a fresh deserializer per resource via `designerContext.createDeserializer()`
and serialize all Vision decode work on **one** worker thread.
`WindowCache._deserializeWindow` guards itself with `synchronized (VisionModule.DESERIALIZE_LOCK)`;
`com.inductiveautomation.factorypmi.common.VisionModule` is **not present in the supplied
jars** (referenced by `WindowCache`, shipped elsewhere), so we cannot verify that field's
visibility. Single-threaded decode, or acquiring that lock reflectively if present, is
the safe posture.

### Unproven until a live Designer run

1. That `designerContext.deserialize(bytes, …)` succeeds for **every** resource variant
   (binary vs XML encoding, legacy `xml-format-version` < 1, project-specific component
   class names resolved through the Designer's class-name map).
2. That adapter `target` references survive XML deserialization for all component types,
   i.e. `window.getPathForComponent(adapter.getTarget())` returns a real path rather than
   null for adapters restored from the blob. (IA's own Find relies on it; unverified by us.)
3. That `VisionTemplate` decoded standalone has a populated controller (same argument as
   windows, same missing test).
4. Cost: decode time and peak heap per window on a realistic project (Phase 0 measured
   `samplequickstart` at 200 views; Vision window count there is small). Measure before
   choosing a cache policy.
5. Whether `VisionModule.DESERIALIZE_LOCK` is reachable from a third-party module.

## 6. Evidence index

| Claim | Class / method | Jar |
|---|---|---|
| Provider ctor, ids, one cursor per resource | `VisionSearchProvider`, `VisionSearchProvider$CursorCreator`, `VisionDesignerImpl.initSearchProviders` | vision-designer |
| Binding objects per adapter | `ComponentCursor$BindingIterator`, `SearchablePropertyAdapterCursor` | vision-designer |
| owner/name/text recipes | `SearchablePropertyAdapterCursor$AbstractBindingConfigSearchObject` (+ bootstrap `"\u0001 - \u0001.\u0001"`, `"fpmi.Bindings.\u0001"`, `"\u0001 /"`) | vision-designer |
| `_parent` pseudo-component | `WindowCursor.next()` (`ldc "String _parent"`), `FPMIWindow.getPathForComponent` | vision-designer / vision-client |
| Deserialize-without-workspace | `WindowCache._loadWindow`, `_deserializeWindow` | vision-client |
| Context deserializer chain | `DesignerContextImpl.createDeserializer`, `IgnitionDesigner.configureDeserializer`, `VisionDesignerImpl.configureDeserializer`, `ClientContextImpl.configureDeserializer` | designer / vision-client |
| gzip container format | `WindowInfo.getInputStream` (`new GZIPInputStream(in, 4096)`), `SerializationEncoding.{XML,BINARY,AUTO}` | vision-client |
| Resource keys | `WindowInfo.WINDOW_*_KEY`, `TemplateInfo.TEMPLATE_*_KEY`, `WindowCache.projectResourceToWindowInfo` | vision-client |
| Adapters carry config | `SearchablePropertyAdapter.getBindingConfiguration`, `SimpleBoundTagAdapter`, `IndirectTagBindingAdapter`, `DefaultInteractionController.getPropertyAdapters` | vision-client |
| Templates | `VisionTemplate.getInteractionController`, `TemplateManager.getTemplateInstance`, `initDeserializedTemplate` | vision-client |
| What initialize does | `FPMIWindow.initializeUIRoot` → `DefaultInteractionController.connectAdapters` | vision-client |
| Search side effects | `InstanceCache.{getWindow,releaseUnmodifiedLocks,closeAndSerialize}`, `VisionSearchProvider.notifySearchClosed` | vision-designer |

## 7. Live test checklist (one Designer session, `samplequickstart`)

1. **Decode a closed window.** Pick a window with a known direct tag binding. Run the
   probe: read `window.bin`, `designerContext.deserialize`, print the root class, then
   `getInteractionController().getPropertyAdapters().size()`. Expect
   `FPMIWindow` and `> 0`. Note wall time and `VisionModule.DESERIALIZE_LOCK`
   availability.
2. **Adapter fidelity.** For that window print, per adapter:
   `getPathForComponent(getTarget())`, `getTargetPropertyName()`,
   `getBindingConfiguration().getClass().getSimpleName()` and the tag text. Compare with
   the window open in the editor (same numbers, same paths). This validates §3 and
   settles unproven item 2.
3. **Encoding matrix.** Repeat on a project (or a copied window) stored as `window.xml`
   and on one legacy window if available. Expect identical results; record failures.
4. **Template.** Decode `template.bin` the same way; expect `VisionTemplate` with a
   populated controller. Then open a window that instances the template and confirm the
   window's controller only holds the pass-through bindings while the template's holds
   the internal ones.
5. **Search cross-check.** Run the existing `VisionSearchProvider` path with
   `getCategories()` + `List.of(WhichWindows.All)` + `TaskProgressListener.NO_OP` for
   `PropertyBindings` only, and confirm each `getOwnerName()` from step 2 appears with
   the same tag text in `getText()`. This calibrates the fallback and proves the
   provider and the decode agree.
6. **Footprint.** Scan every Vision window: total time, peak heap, and confirm no
   window opened as a tab and `workspace.isOpen` is unchanged for all paths afterwards.
7. **No side effects on the user's session.** With one window open and modified but
   unsaved, run the scan and confirm that window's evidence came from the live editor
   (unsaved value visible) and that no extra tab, dirty flag or `COMMIT_HINT` change
   appeared on the others.
