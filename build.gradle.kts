plugins {
    base
    // Ignition module plugin: https://github.com/inductiveautomation/ignition-module-tools
    id("io.ia.sdk.modl") version "0.1.1"
}

allprojects {
    version = "0.2.0"
    group = "com.zac.dataflowvisualizer"
}

ignitionModule {
    fileName.set("DataFlowVisualizer")

    name.set("Data Flow Visualizer")
    id.set("com.zac.dataflowvisualizer")
    moduleVersion.set("${project.version}")
    moduleDescription.set("Designer tool for tracing tag usage across project resources.")
    requiredIgnitionVersion.set("8.3.11")
    requiredFrameworkVersion.set("8")

    // Free module: no license activation required.
    freeModule.set(true)
    license.set("license.html")

    // Vision is required in the Designer scope: the Vision probe compiles against
    // vision-designer-api and needs the Vision module loaded at runtime.
    moduleDependencies.put("com.inductiveautomation.vision", "D")

    projectScopes.putAll(
        mapOf(
            ":common" to "D",
            ":designer" to "D"
        )
    )

    hooks.putAll(
        mapOf(
            "com.zac.dataflowvisualizer.designer.DataFlowDesignerHook" to "D"
        )
    )

    // Phase 0 spike: unsigned module keeps the build loop short.
    skipModlSigning.set(true)
}
