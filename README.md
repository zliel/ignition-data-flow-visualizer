# Data Flow Visualizer

An Ignition 8.3.11 Designer module that shows where a tag is used: a flow graph
plus an evidence table, with click-to-locate. It follows tag bindings in
Perspective views and Vision windows, including chains through view custom
properties (tag -> custom property -> component).

Status: 0.2.0. Designer-only, free (no license activation), built unsigned.
Internal use only; see [License](#license).

## What it does

- Perspective views: direct, indirect, and expression tag bindings, with
  `{N}` references and `{view.params.NAME}` defaults resolved.
- Vision windows/templates: structured decoding of window/template resources
  and classification of tag, history, expression, property, and SQL/named-query
  bindings, with a text-search fallback when decoding is unavailable.
- Custom-property chains: a tag bound to `custom.foo` and referenced by a
  component produces a real chain (tag -> view binding node -> consumer node)
  instead of two unrelated nodes.
- Parameter pass-through for embedded views and flex repeaters.
- A graph (grouped by resource or split by binding row) and an evidence table
  with resource, usage type, confidence, location, and detail.
- Click a graph node to select the evidence rows behind it; click an evidence
  row to locate it in Designer (project browser or the owning search provider).
- A Diagnostics tab with probes for the environment, project inventory, tag
  config, Vision decode, and search providers.

## Requirements

- Ignition 8.3.11 Gateway and Designer, with the Vision module available. The
  module declares a Designer-scope dependency on `com.inductiveautomation.vision`.
- JDK 17 for building. The project uses Gradle 8.2.1, which does not run on the
  default Java 25 in some environments; set `JAVA_HOME` to a JDK 17 install.
- The built module is unsigned. Ignition does not install unsigned modules by
  default (see below).

## Build

From the project root:

```bash
export JAVA_HOME=/path/to/jdk-17
./gradlew clean build
```

Output: `build/DataFlowVisualizer.unsigned.modl`. The build runs the unit tests
(47 currently) and fails if any of them fail.

To install a renamed, signed copy later, sign the module with your normal
build/release process. This repository currently builds unsigned
(`skipModlSigning.set(true)`).

## Install the unsigned module

Ignition refuses unsigned modules unless the gateway is told to allow them.
Do this on a development gateway, not production.

1. Stop the gateway.
2. Edit `ignition.conf` from the Ignition install directory (the one used by
   your gateway service/init script). Find the **Java Additional Parameters**
   section, which contains lines like `wrapper.java.additional.N=...`.
3. Add one line using a number that is not already in use, for example:

   ```properties
   wrapper.java.additional.7=-Dignition.allowunsignedmodules=true
   ```

   Use the next free number; the number does not need to be sequential, and the
   order of these parameters does not matter. This is a JVM argument, so it
   belongs in the Java Additional Parameters section, not as a bare key under
   `[gateway]`.
4. Start the gateway.
5. Install the module from the Gateway web page:
   **Configuration > Modules > Install Module**, select
   `build/DataFlowVisualizer.unsigned.modl`, and accept the unsigned-module
   warning. It may appear in the unsigned modules section.
6. Restart Designer so the Designer hook loads, then open
   **Tools > Data Flow Visualizer**.

Security note: `ignition.allowunsignedmodules=true` allows any unsigned module
to run on that gateway. Remove the parameter (using the next-free-number rule
above if you add other arguments) and restart when you are done, or keep the
gateway dedicated to development. If you distribute signed modules, you do not
need this setting.

## Use


1. In Designer, open **Tools > Data Flow Visualizer**.
2. Select a tag in the tag browser. The module reads the tag config to get the
   canonical path and source, then scans project resources.
3. Choose what to scan and how it behaves:
   - Perspective, Vision, and search providers (all on by default)
   - Include inherited resources (off by default)
   - Group by resource (on by default); turn it off to split the graph by
     binding row
   - Time budget in seconds (default 30)
4. Run the scan. The graph shows the source, the tag, and the resources that
   use it. Custom-property chains appear as tag -> binding node -> consumer
   node, with a `via <property>` edge.
5. Use the evidence table for the details. Confidence values are
   `exact-static`, `resolved-static`, `dynamic-unresolved`, and `text-match`.
   Click a node to highlight its rows; click a row to locate it.

The module scans the Designer's project resources. It does not treat tags
themselves as usages, and it does not scan gateway-level configuration outside
the project.

## Diagnostics

The Diagnostics tab runs read-only probes and prints a report. The **Vision
decode** probe is the quick check that a window/template can be decoded without
opening an editor tab; if it fails, read the FAIL row. If Vision decoding fails
for every resource, the Vision scanner falls back to text search and records a
warning, so Vision evidence is not silently lost.

## Known limitations / status

- Designer-only. There is no standalone/external application yet; an export-based
  CLI/report was explored as a possibility but is not implemented.
- Vision resources must be decodable by the Designer deserializer. The project
  can store Vision resources as binary or XML; the module uses the Designer
  decode path. The Diagnostics probe and the text-search fallback cover most
  failures, but complex or unusual resources are worth checking on your project.
- Cross-view parameter consumption (parent passes a tag into a child view
  parameter) and template-instance pass-through are not resolved yet. Scripts
  are text matches. Vision property bindings are reported when the path names
  the tag directly.
- See `docs/phase-2-implementation.md` and `docs/phase-2-vision-loading-spike.md`
  for the current design, verification status, and gaps.

## Project layout

- `common`: model records, Perspective JSON parsers, indirect/expression
  resolution, parameter pass-through, and custom-property chains. No Ignition
  SDK imports; unit tests live here.
- `designer`: Designer hook, dialog, scanners (Perspective, Vision, search
  providers), graph builder, Swing graph panel, and diagnostics probes.
- `docs`: planning spec, phase reports, and the Vision loading spike.
- `.github/workflows`: build/release workflow.

## Development

- Gradle 8.2.1 wrapper, Java 17 target, `io.ia.sdk.modl` 0.1.1.
- `./gradlew clean build` runs tests and produces the unsigned `.modl`.
- Module ID: `com.zac.dataflowvisualizer`.
- The module intentionally depends only on the Ignition SDK and the relocated
  Gson bundled with it; no third-party runtime dependencies.

## Releases

GitHub Actions builds the module on pushes to `main` and creates a release with
the unsigned `.modl`. The tag is `v<version>-build<run_number>` (for example
`v0.2.0-build42`), and the workflow can also be run manually. Releases do not
become the latest release automatically. The release body reminds users that
the asset is unsigned and how to allow it.

The workflow requires the repository to be pushed to GitHub with Actions
enabled and `contents: write` permission (declared in the workflow). It triggers
on any push to `main`, not only merged pull requests.

## License

Internal use only. This module is not for redistribution. No warranty is
provided; use at your own risk. See `license.html`.

If you make this repository public, the release workflow would publish build
artifacts publicly, which conflicts with the internal/non-redistribution
license. Keep the repository private or resolve licensing before enabling
public releases.
