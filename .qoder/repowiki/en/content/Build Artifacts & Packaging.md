# Build Artifacts & Packaging

<cite>
**Referenced Files in This Document**
- [build.gradle.kts](file://build.gradle.kts)
- [app/build.gradle.kts](file://app/build.gradle.kts)
- [app/proguard-rules.pro](file://app/proguard-rules.pro)
- [app/proguard-rules-play.pro](file://app/proguard-rules-play.pro)
- [app/proguard-rules-dev-optimized.pro](file://app/proguard-rules-dev-optimized.pro)
- [app/src/main/AndroidManifest.xml](file://app/src/main/AndroidManifest.xml)
- [app/src/play/AndroidManifest.xml](file://app/src/play/AndroidManifest.xml)
- [Makefile](file://Makefile)
- [DEVELOPER.md](file://DEVELOPER.md)
</cite>

## Table of Contents

1. [Introduction](#introduction)
2. [Project Structure](#project-structure)
3. [Core Components](#core-components)
4. [Architecture Overview](#architecture-overview)
5. [Detailed Component Analysis](#detailed-component-analysis)
6. [Dependency Analysis](#dependency-analysis)
7. [Performance Considerations](#performance-considerations)
8. [Troubleshooting Guide](#troubleshooting-guide)
9. [Conclusion](#conclusion)

## Introduction

This document explains how this project builds, shrinks, and packages its Android application artifacts. It covers the four build types — `debug`, `dev`, `devOptimized`, and `release` — and the two distribution flavors `play` (default) and `foss`. It records where APKs and AAB bundles are produced, how their names change across flavors and variants, which R8 rules apply to each variant, which symbols must survive shrinking, and how native libraries, resources, assets, and flavor-specific sources are folded into the final package. It also gives practical instructions for locating outputs and verifying them without relying on an IDE.

The central artifact is the application module. Its Gradle script defines dimensions, build types, flavors, packaging behavior, and minification. ProGuard/R8 rules are defined alongside it. Manifest merging and packaging settings together determine what ships to users.

[No sources needed since this section summarizes scope rather than analyzing specific files]

## Project Structure

The build lives under a single application module. Flavor and build-type-specific code and resources are grouped by source-set directory:

```mermaid
graph TB
    Root["Repository root"] --> AppModule["app/ module"]
    AppModule --> Scripts["Build scripts<br/>build.gradle.kts"]
    AppModule --> Rules["R8 rules<br/>proguard-rules*.pro"]
    AppModule --> MainSource["src/main"]
    AppModule --> PlaySource["src/play"]
    AppModule --> FossSource["src/foss"]
    AppModule --> DevRes["src/dev/res"]
    AppModule --> Outputs["Gradle output tree"]

    MainSource --> Manifest["AndroidManifest.xml"]
    PlaySource --> PlayManifest["AndroidManifest.xml"]
    DevRes --> DevIcons["Dev icon and shortcuts"]

    Outputs --> ApkDir["outputs/apk/<flavor>/<buildType>/"]
    Outputs --> BundleDir["outputs/bundle/<flavor>/<buildType>/"]
```

**Diagram sources**
- [app/build.gradle.kts:90-190](file://app/build.gradle.kts#L90-L190)
- [Makefile:20-35](file://Makefile#L20-L35)

### Output locations

| Variant | Task suffix | Directory layout | Common file pattern |
|---|---|---|---|
| Debug | `Debug` | `app/build/outputs/apk/<flavor>/debug` | `app-<flavor>-debug.apk` |
| Development side-by-side | `Dev` | `app/build/outputs/apk/<flavor>/dev` | `app-<flavor>-dev.apk` |
| Development with R8 shrinking but no obfuscation | `DevOptimized` | `app/build/outputs/apk/<flavor>/devOptimized` | `app-<flavor>-devOptimized.apk` |
| Release | `Release` | `app/build/outputs/apk/<flavor>/release` or signed bundle output | `app-<flavor>-release.apk` or AAB |

The `Makefile` binds its variables to the same expected layouts. For example, `DEBUG_APK`, `DEV_APK`, and `DEV_OPTIMIZED_APK` all assume `<flavor>` is embedded between `apk/` and the build type name. The `bundle` target invokes only the release AAB task for the default flavor, which is `play`.

**Section sources**
- [Makefile:21-35](file://Makefile#L21-L35)
- [Makefile:112-114](file://Makefile#L112-L114)

## Core Components

### Build variants

Four build types exist inside the application module:

| Build type | Base | Minification | Resource shrinking | Obfuscation | NDK ABIs | Signing | Primary purpose |
|---|---|---|---|---|---|---|---|
| `debug` | AGP default | No | Implicit through base type; explicitly not enabled in this file's debug block | No | All configured ABIs | Debug keystore | Local testing and installation over production data |
| `dev` | Inherits `debug` | No | No | No | Only `arm64-v8a` | Debug keystore | Side-by-side app that preserves a separate database and SAF grants |
| `devOptimized` | Inherits `dev` | Yes | Yes | No | Same as `dev` | Debug keystore | Fast-transfer test build with dead-code elimination but readable log symbols |
| `release` | AGP default | Yes | Yes | Yes via optimization rule set | Not filtered here | Optional keystore | Signed storeable publication |

Key behaviors:

- `debug` explicitly sets `isMinifyEnabled = false` and does not include any project-level ProGuard files.
- `release` enables minification, resource shrinking, and applies the shared optimization rules plus `proguard-rules.pro`.
- `dev` changes the package name suffix, appends `-dev` to the version name, and filters native ABIs to a single 64-bit ARM configuration. The comment documents that removing the other architectures saves roughly 45 MB from the Play APK.
- `devOptimized` enables both shrinking modes, adds fallbacks for `release` and `debug`, applies shared rules plus `proguard-rules-dev-optimized.pro`, and forces legacy native-lib packaging so `.so` files are kept in `lib/` inside the APK.
- `release` signing is optional. When `keystore.properties` is absent, the build completes unsigned instead of failing. When properties are present but incomplete, a descriptive `GradleException` lists the missing fields. A signed `enableV3Signing` configuration produces v3 signing lineage required for later key rotation.

**Section sources**
- [app/build.gradle.kts:19-58](file://app/build.gradle.kts#L19-L58)
- [app/build.gradle.kts:89-141](file://app/build.gradle.kts#L89-L141)
- [app/build.gradle.kts:201-245](file://app/build.gradle.kts#L201-L245)

### Distribution flavors

A `distribution` dimension has two flavors:

| Flavor | Default | Extra behavior |
|---|---|---|
| `play` | Yes | Declares a reporting token, applies `proguard-rules-play.pro`, and brings in ML Kit and Play Services dependencies declared with `playImplementation` |
| `foss` | No | Shares everything else; omit ML Kit and Google-specific dependencies so F-Droid and GitHub releases are reproducible without encrypted dependency metadata |

The default `applicationId` is `com.chmouel.liseur.fork`. `dev` adds `.dev`, producing `com.chmouel.liseur.fork.dev`. Because the two install locations have different identifiers, they maintain independent databases, DataStore values, SAF storage grants, and installed-package state. The build intentionally avoids deriving `dev` from `release` so that an F-Droid byte-for-byte rebuild cannot inherit local-only dev differences.

**Section sources**
- [app/build.gradle.kts:60-88](file://app/build.gradle.kts#L60-L88)
- [app/build.gradle.kts:143-175](file://app/build.gradle.kts#L143-L175)

### Resource packaging and native library handling

The packaging configuration performs three related tasks:

| Setting | Effect | Rationale in this project |
|---|---|---|
| `resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"` | Removes Apache 2.0 and LGPL 2.1 license headers found inside third-party JARs | Prevents redundant license noise from end-user packages |
| `jniLibs.keepDebugSymbols += "**/*.so"` | Preserves debug symbols inside packaged `.so` files | Enables meaningful crash stacks for prebuilt native libraries without rebuilding AndroidX-native binaries on every machine |
| `dependenciesInfo.includeInApk = false` and `includeInBundle = false` | Drops AGP's dependency manifest | The manifest is encrypted with a Google-provided key; excluding it allows identical F-Droid and local rebuilds |

The comment in the build script notes that prebuilt native libraries already arrive stripped from upstream AARs. Enabling the normal re-strip step would tie artifact bytes to the local NDK toolchain. Keeping debug symbols is therefore deliberate for traceability, while the excluded metadata guarantees reproducibility.

For the `devOptimized` variant, AGP is instructed to use legacy JNI packaging. Modern packed ABI directories are not sufficient for the workflow this project uses, so `useLegacyPackaging.set(true)` keeps traditional `lib/<abi>/<name>.so` entries inside the APK.

**Section sources**
- [app/build.gradle.kts:193-207](file://app/build.gradle.kts#L193-L207)
- [app/build.gradle.kts:225-238](file://app/build.gradle.kts#L225-L238)

### Source set folding

Flavor and build-type resources are merged by AGP according to standard priority. The special case is the `devOptimized` build type, which registers its own additional resource source directory:

```mermaid
flowchart TD
    Start["Build starts"] --> DetectVariant{"Variant is devOptimized?"}
    DetectVariant -->|Yes| AddDevRes["Register src/dev/res"]
    DetectVariant -->|No| SkipRes["Use normal resource hierarchy"]
    AddDevRes --> MergeResources["Merge manifests, resources, assets, and Kotlin sources"]
    SkipRes --> MergeResources
    MergeResources --> Package["Package APK or AAB"]
```

The `src/dev` resource directory provides the development launcher icon, alternate strings, alternate shortcuts XML, and color resources. These resources are not shipped with `release` or `play` unless they are also present under `main`. They are included because `devOptimized` is intended as a developer-visible side-by-side installation.

Assets added through the asset manager are likewise merged by variant. Notably, Room schema JSON directories are registered only into the `debug` source set. The comment explains that release builds must not carry those hundreds of kilobytes of database migration descriptions.

**Diagram sources**
- [app/build.gradle.kts:145-149](file://app/build.gradle.kts#L145-L149)
- [app/build.gradle.kts:245-256](file://app/build.gradle.kts#L245-L256)

**Section sources**
- [app/build.gradle.kts:145-149](file://app/build.gradle.kts#L145-L149)
- [app/build.gradle.kts:245-256](file://app/build.gradle.kts#L245-L256)

## Architecture Overview

This section maps the complete build-to-package pipeline from task entry point to verified artifact contents.

```mermaid
flowchart LR
    Variant["gradle assemble&lt;Flavor&gt;&lt;BuildType&gt;"] --> Compile["Compile Kotlin, Compose, KSP, and Java"]
    Compile --> ProcessManifest["Merge main + flavor manifests"]
    ProcessManifest --> CompileCode["Produce bytecode"]
    CompileCode --> Shrink{"Variant enables minification?"}
    Shrink -->|Yes|R8["R8 shrinking and optimization"]
    Shrink -->|No| KeepClasses["Keep unminified classes"]
    R8 --> ApplyRules["Apply proguard-rules*.pro"]
    ApplyRules --> Resources["Package resources"]
    KeepClasses --> Resources
    Resources --> Assets["Package assets"]
    Assets --> Native["Package jniLibs"]
    Native --> Final{"Output type"}
    Final -->|APK| Apk["APK under outputs/apk"]
    Final -->|Bundle| Aab["AAB under outputs/bundle"]
```

**Diagram sources**
- [app/build.gradle.kts:89-175](file://app/build.gradle.kts#L89-L175)
- [Makefile:80-114](file://Makefile#L80-L114)

### Flavored flow

```mermaid
graph TB
    subgraph "Common module"
        Main["src/main"]
        Schemas["Room schemas"]
        Rules["Shared R8 rules"]
    end

    subgraph "Distribution flavors"
        Play["src/play"]
        Foss["src/foss"]
    end

    subgraph "Developer build types"
        Debug["debug"]
        Dev["dev - separate package name"]
        DevOpt["devOptimized - shrink without obfuscation"]
        Release["release - full shrink and optional signing"]
    end

    Play --> RulePlay["proguard-rules-play.pro"]
    DevOpt --> RuleDevOpt["proguard-rules-dev-optimized.pro"]
    Release --> RuleMain["proguard-rules.pro"]
    DevOpt --> RuleMain

    Main --> Merge["AGP merge layer"]
    Play --> Merge
    Foss --> Merge
    Schemas --> DebugOnly["debug assets only"]
    Merge --> Pack["APK / AAB"]
```

**Diagram sources**
- [app/build.gradle.kts:120-175](file://app/build.gradle.kts#L120-L175)
- [app/build.gradle.kts:193-207](file://app/build.gradle.kts#L193-L207)
- [Makefile:21-35](file://Makefile#L21-L35)

## Detailed Component Analysis

### Naming conventions by variant

| Variant | Application ID | Version-name suffix | Package name difference |
|---|---|---|---|
| `play` | `com.chmouel.liseur.fork` | None | Production identity |
| `foss` | `com.chmouel.liseur.fork` | None | Production identity; different source and dependencies |
| `debug` | `com.chmouel.liseur.fork` | None | Replaces production data |
| `dev` | `com.chmouel.liseur.fork` with `.dev` appended | `-dev` | Own database, cache, grants, and preferences |
| `devOptimized` | `com.chmouel.liseur.fork` with `.dev` appended | `-dev` inherited from `dev` | Own isolated app data |
| `release` | `com.chmouel.liseur.fork` | None | Requires explicit signing setup |

The naming difference matters operationally. Installing `dev` or `devOptimized` never corrupts the production reader's saved positions, highlights, notes, or synced settings. Conversely, running ordinary `debug` against a device with an already installed production app can overwrite that shared database.

**Section sources**
- [app/build.gradle.kts:60-88](file://app/build.gradle.kts#L60-L88)
- [app/build.gradle.kts:93-141](file://app/build.gradle.kts#L93-L141)

### R8 shrinking and optimization per variant

#### Release variant

Release enables:

- `isMinifyEnabled = true`
- `isShrinkResources = true`
- Shared `proguard-android-optimize.txt`
- `proguard-rules.pro`

There is no variant-specific exclusion list. Aggressive mode includes both class/member removal and optimization passes. Source-file and line-number attributes are retained deliberately so JVM crash reports become retraced even after minification.

#### `devOptimized` variant

`devOptimized` enables minification and resource shrinking again, but overrides obfuscation through `proguard-rules-dev-optimized.pro`, which disables renaming. Consequently:

- Dead code and unused resources are removed.
- Class and method names remain human-readable.
- Logcat and crash stacks stay understandable during local testing.
- Size reduction still occurs, making transfers faster over slow links.

Both variants depend on the shared rule file, whereas `debug` and plain `dev` do not apply any project-level ProGuard files at all.

#### `play` flavor

`proguard-rules-play.pro` extends the shared rule set for the Play flavor. It prevents R8 full-mode from removing `ComponentRegistrar` implementations whose constructors Firebase reflects over. Without this rule, ML Kit initialization fails at runtime through a reflection path even though the registrar class appears present.

**Section sources**
- [app/build.gradle.kts:96-141](file://app/build.gradle.kts#L96-L141)
- [app/build.gradle.kts:160-175](file://app/build.gradle.kts#L160-L175)
- [app/proguard-rules-dev-optimized.pro:1-3](file://app/proguard-rules-dev-optimized.pro#L1-L3)
- [app/proguard-rules-play.pro:1-8](file://app/proguard-rules-play.pro#L1-L8)

### Classes preserved by `proguard-rules.pro`

| Rule | Kept element | Reason |
|---|---|---|
| `-keepattributes SourceFile,LineNumberTable` | Debug symbol tables | Enables retracing JVM stack traces |
| `-keep,allowshrinking,allowoptimization class com.chmouel.liseur.** { *; }` | Every class and member in the application namespace | Allows reflection-based discovery, dynamic UI, serialization frameworks, generated classes, and future access patterns while still permitting R8 to remove unreferenced members |
| `-keep class ai.onnxruntime.** { *; }` | ONNX Runtime API surface | Microsoft's own guidance recommends keeping the whole API when the library resolves methods by string during JNI calls |

The second rule is unusually broad but intentional: it is scoped only to the application namespace, not third-party artifacts, and marks classes as eligible for shrinking so unused members can still be removed. The third rule exists because a downstream AAR keeps only telemetry code, but ONNX Runtime constructs and invokes `ai.onnxruntime` types by name through JNI. Full R8 mode removes unobserved members, which previously caused the first model run to crash on a release build.

The `play` flavor additionally preserves every class implementing Firebase's `ComponentRegistrar` along with its constructor. This guards against reflective initialization paths used by ML Kit's component discovery mechanism.

```mermaid
flowchart TD
    KeepAll["App classes under com.chmouel.liseur"] --> AllowShrink{"Reachable from app entry points?"}
    AllowShrink -->|Yes| Retain["Retained"]
    AllowShrink -->|No| Remove["Removed by R8"]

    Onnx["ai.onnxruntime.*"] --> Preserve["Always preserved"]
    Registrar["Firebase ComponentRegistrar"] --> Reflect["Reflection-init by Firebase"]

    Preserve --> Ship["Included in minified package"]
    Reflect --> Ship
    Retain --> Ship
```

**Diagram sources**
- [app/proguard-rules.pro:1-11](file://app/proguard-rules.pro#L1-L11)
- [app/proguard-rules-play.pro:1-8](file://app/proguard-rules-play.pro#L1-L8)

**Section sources**
- [app/proguard-rules.pro:1-11](file://app/proguard-rules.pro#L1-L11)
- [app/proguard-rules-play.pro:1-8](file://app/proguard-rules-play.pro#L1-L8)

### JNI and native library stripping

Native code is not compiled by this module. It arrives prebuilt inside dependency AARs. The build makes two explicit decisions:

1. Do not re-strip existing `.so` files. Re-stripping depends on the local NDK toolchain and can break byte-reproducible builds.
2. Keep debug symbols inside `.so` files so crashes originating from native code report real function information instead of generic addresses.

The `dev` and `devOptimized` build types restrict ABIs to `arm64-v8a`. This reduces the Play APK by approximately 45 MB. Any device requiring another ABI will fail at runtime with an unresolved-symbol error rather than carrying unnecessary binary copies.

`devOptimized` activates legacy JNI packaging. Under modern packaged ABI layout, `.so` files are stored in compressed, split ABI archives. Legacy packaging places them directly under `lib/<abi>/`, matching expectations of packaging inspection workflows used by the release tooling.

**Section sources**
- [app/build.gradle.kts:125-141](file://app/build.gradle.kts#L125-L141)
- [app/build.gradle.kts:193-207](file://app/build.gradle.kts#L193-L207)
- [app/build.gradle.kts:225-238](file://app/build.gradle.kts#L225-L238)
- [DEVELOPER.md:2740-2748](file://DEVELOPER.md#L2740-L2748)

### Resource excludes and flavor resources

Resource packaging excludes `META-INF/AL2.0` and `META-INF/LGPL2.1` entries contributed by transitive dependencies. These are licensing notices included for redistribution compatibility of the dependency itself, not application content.

Flavor-specific resources are folded by AGP:

- `src/play/*` contributes Play-specific code, resources, and an Android manifest fragment.
- `src/foss/*` contributes FOSS-specific code and resources.
- `src/dev/res/*` contributes only to the `devOptimized` build type through the explicit `res.srcDir("src/dev/res")` assignment.
- `src/main/*` is the common baseline for all variants.

The Play manifest fragment removes `MlKitInitProvider` using `tools:node="remove"`. That provider would otherwise start at every launch, starting ML Kit before the user selects translation on the device. Removing it defers SDK activation until first use.

**Section sources**
- [app/build.gradle.kts:193-207](file://app/build.gradle.kts#L193-L207)
- [app/build.gradle.kts:143-149](file://app/build.gradle.kts#L143-L149)
- [app/src/play/AndroidManifest.xml:1-17](file://app/src/play/AndroidManifest.xml#L1-L17)
- [app/src/main/AndroidManifest.xml:1-50](file://app/src/main/AndroidManifest.xml#L1-L50)

### Generated outputs and verification

| Task | Produces | Location |
|---|---|---|
| `assembleFossDebug` | Debug APK(s) | `app/build/outputs/apk/foss/debug` |
| `assemblePlayDebug` | Debug APK(s) | `app/build/outputs/apk/play/debug` |
| `assembleFossDev` | Development APK(s) | `app/build/outputs/apk/foss/dev` |
| `assemblePlayDev` | Development APK(s) | `app/build/outputs/apk/play/dev` |
| `assembleFossDevOptimized` | Optimized development APK(s) | `app/build/outputs/apk/foss/devOptimized` |
| `assemblePlayDevOptimized` | Optimized development APK(s) | `app/build/outputs/apk/play/devOptimized` |
| `assembleFossRelease` | Unsigned release APK(s) if signing is not configured | `app/build/outputs/apk/foss/release` |
| `assemblePlayRelease` | Signed release APK(s), when `keystore.properties` is present | `app/build/outputs/apk/play/release` |
| `bundlePlayRelease` | Google Play AAB | `app/build/outputs/bundle/playRelease/app-play-release.aab` |

Verification steps follow the same structure: identify the variant, inspect the ZIP-style archive, and compare expected contents.

#### Inspect a released package

Because APK and AAB archives are ZIP-compatible, their contents may be listed without building on a device.

| Check | Command idea | What to look for |
|---|---|---|
| Verify base package | List APK root entries | Expect `classes.dex`, `resources.arsc`, `META-INF/MANIFEST.MF`, and `AndroidManifest.xml` |
| Verify ABI-specific libs | List `lib/` directory | `dev` and `devOptimized` should show only `arm64-v8a`; `release` shows every selected ABI |
| Verify manifest | Extract and read `AndroidManifest.xml` | Confirm application ID, permissions, services, and providers match expected variant |
| Verify size | Compare uncompressed sizes | Optimized variants should be substantially smaller than unshrunken `debug` builds |

#### Inspect a bundle

An AAB is not a runnable APK. Use Android Studio's Bundle Tool or `zipinfo`-style listing tools approved by your environment. Key checks remain the same: ABI filtering, presence of required resources, absence of unexpected play-only components in the FOSS bundle, and correct manifest.

### Symbol listing

To confirm that critical classes survived shrinking:

1. Find the relevant `classes*.dex` file for the target architecture under `lib/arm64-v8a/` or the dex root.
2. Search the dex listing for `ai.onnxruntime` and application namespaces.
3. For the `play` flavor, verify that `ComponentRegistrar` implementations appear.
4. For `dev` and `devOptimized`, note that class names remain readable because `-dontobfuscate` is active there; for release builds, use the retained `SourceFile` and `LineNumberTable` attributes with a mapped symbol dump to interpret stack traces.

For native symbols, rely on the preserved `.so` debug information rather than assuming `.so` symbol tables were stripped twice. If a crash occurs inside native code without a useful address, confirm that `keepDebugSymbols` was not replaced by a global strip and that the packaged `.so` matches the one built by the same dependency resolution chain.

[No sources needed since this subsection describes general verification commands; command syntax differs by environment and is not part of the repository]

## Dependency Analysis

```mermaid
graph TB
    Shared["Shared app rules<br/>proguard-rules.pro"] --> Release["release variant"]
    Shared --> DevOpt["devOptimized variant"]
    Play["play flavor rules<br/>proguard-rules-play.pro"] --> PlayVariant["play flavor"]
    DevOptRule["devOptimized rules<br/>proguard-rules-dev-optimized.pro"] --> DevOpt

    PlayVariant --> PlayDep["ML Kit and Play Services dependencies"]
    FossVariant["foss flavor"] --> FossDeps["FOSS-only dependencies"]

    NativeLib["onnxruntime.android"] --> OnnxRule["ONNX JNI keep rule"]
    AppCode["com.chmouel.liseur.*"] --> AppRule["Application keep rule"]

    OnnxRule --> Release
    AppRule --> Release
    AppRule --> DevOpt
    PlayDep --> PlayVariant
```

**Diagram sources**
- [app/build.gradle.kts:96-175](file://app/build.gradle.kts#L96-L175)
- [app/proguard-rules.pro:1-11](file://app/proguard-rules.pro#L1-L11)
- [app/proguard-rules-play.pro:1-8](file://app/proguard-rules-play.pro#L1-L8)
- [app/proguard-rules-dev-optimized.pro:1-3](file://app/proguard-rules-dev-optimized.pro#L1-L3)

### Coupling considerations

- The shared rule file couples every minified variant to application-namespaced reflection and to ONNX Runtime's JNI surface. Adding a new JNI-heavy dependency usually requires adding its package path to `proguard-rules.pro`.
- The Play rule file couples every Play build to Firebase's component-registrar reflection contract. Upgrading Firebase may require reviewing that rule.
- Native ABI filtering in `dev` and `devOptimized` couples packaging behavior to CPU architecture selection. A request for a new ABI should be made intentionally, because it increases package size.
- Debug-schema assets couple only to the `debug` build type. Moving that source directory out of `debug` will unintentionally publish database migration descriptors into release packages.

**Section sources**
- [app/build.gradle.kts:125-149](file://app/build.gradle.kts#L125-L149)
- [app/build.gradle.kts:245-256](file://app/build.gradle.kts#L245-L256)
- [app/proguard-rules.pro:1-11](file://app/proguard-rules.pro#L1-L11)

## Performance Considerations

R8 shrinks bytecode and removes unused resources in `release` and `devOptimized`. Both flags affect the packaged artifact, but differently:

- **Class/method shrinking and optimization**: reduce heap pressure, load time, and total dex size.
- **Resource shrinking**: removes referenced and unreferenced `res/` entries after resource table generation.
- **ABI filtering**: limits `.so` footprint primarily on platforms where multiple ABIs are available.

The `devOptimized` variant achieves near-production size reduction without obfuscation by combining `isMinifyEnabled = true` with `-dontobfuscate`. It is suitable when diagnostic readability outweighs the small extra size caused by retaining class and member names.

Composable compiler output is deliberately reduced by excluding source information and Compose trace markers. This affects only generated composition artifacts, not business logic, and remains safe unless a Compose debugging feature requires that information. The build comments state that once the affected screen is refactored upstream, this workaround can be removed.

The most important runtime risk of shrinking is not heap size but lost reflection targets. This project protects three such areas explicitly:

1. Application-class access patterns under `com.chmouel.liseur`.
2. ONNX Runtime API members used from JNI.
3. Firebase `ComponentRegistrar` implementation constructors for ML Kit.

Adding more reflection, serialization annotations, generated models, or native-callable APIs requires expanding these keep lists narrowly rather than disabling shrinking.

[No sources needed since this section provides general optimization guidance based on existing configuration]

## Troubleshooting Guide

### Accidental inclusion of debug symbols

**Symptom:** Release or optimized packages are larger than expected, or crash logs contain unmapped offsets.

**Checklist:**

1. Confirm `release.isMinifyEnabled = true` is intact.
2. Confirm `release.isShrinkResources = true` is intact.
3. Verify that `proguard-android-optimize.txt` and `proguard-rules.pro` appear in the release ProGuard file list.
4. Confirm `packaging.jniLibs.keepDebugSymbols` is still set for `.so` files. This setting preserves native debug information by design and should not be removed for reproduce-and-diagnose workflows.
5. Verify that `dependenciesInfo.includeInApk` and `includeInBundle` are disabled, or expect nondeterministic Google-encrypted metadata to influence fingerprint comparisons.

**Likely cause:** Someone edited the release block to remove optimization, or replaced `keepDebugSymbols` with an unconditional strip of `.so` files. Either action degrades diagnostics. Neither action should disable R8.

**Section sources**
- [app/build.gradle.kts:96-109](file://app/build.gradle.kts#L96-L109)
- [app/build.gradle.kts:193-207](file://app/build.gradle.kts#L193-L207)
- [DEVELOPER.md:2740-2748](file://DEVELOPER.md#L2740-L2748)

### Missing native libraries

**Symptom:** `UnsatisfiedLinkError` at startup or on first model run; crashes only on devices without the expected ABI.

**Checklist:**

1. Identify the variant being installed. `debug` and release aggregate multiple ABIs unless overridden.
2. For `dev` and `devOptimized`, expect only `arm64-v8a`. Devices using x86, x86_64, or 32-bit ARM will fail.
3. Inspect the APK for `lib/arm64-v8a/` and confirm the expected `.so` file is present.
4. Confirm `devOptimized` still has `useLegacyPackaging = true` if downstream tools assume `lib/<abi>/<nativeLibraryName>.so`.
5. Check whether the missing library came from a transitive AAR and whether a newer version relocated its native directory.

**Likely cause:** ABI filtering changed, a dependency updated its ABI layout, or an incompatible ABI pack was published. Because prebuilt `.so` files come from dependencies, the fix often belongs upstream, not in project R8 rules.

**Section sources**
- [app/build.gradle.kts:125-141](file://app/build.gradle.kts#L125-L141)
- [app/build.gradle.kts:225-238](file://app/build.gradle.kts#L225-L238)

### Crashes caused by aggressive obfuscation

**Symptom:** `NoSuchMethodException`, reflection failures, or runtime component instantiation errors occurring only in minified packages.

Common failure categories:

| Failure category | Likely indicator | Resolution location |
|---|---|---|
| ONNX Runtime JNI crash | Model loads fail or native call throws after first execution | `ai.onnxruntime.*` keep rule |
| Application reflection crash | Unknown class or member resolved dynamically | `com.chmouel.liseur.*` keep rule |
| ML Kit initialization failure | `RemoteModelManager` is null or registrar instantiation fails | `playImplementation` rules |
| Serialization framework crash | Database or preference mapping fails | Application namespace keep rule |
| Compose-generated class removed | Unexpected rendering or navigation failure | Generators should generate reachable entry points; avoid broadening rules blindly |

**Recommended approach:**

1. Reproduce with `devOptimized`. Because obfuscation is off there, the stack trace retains readable names.
2. Confirm whether the problem appears in unminified `debug`. If it does, the issue is not R8-related.
3. Narrow the failing class and add the smallest possible `-keep` rule for its package or interface.
4. Avoid `-keep class *.* { *; }` at the root, because it defeats shrinking across the entire dependency graph.
5. After applying the fix, rebuild `release` and verify that the problematic symbol is present and that package size did not increase unexpectedly.

The project currently protects ONNX Runtime through a documented Microsoft-supported rule and ML Kit through a Firebase-reflective rule. New JNI or reflection integration should be handled in the same way.

**Section sources**
- [app/proguard-rules.pro:5-11](file://app/proguard-rules.pro#L5-L11)
- [app/proguard-rules-play.pro:1-8](file://app/proguard-rules-play.pro#L1-L8)
- [app/proguard-rules-dev-optimized.pro:1-3](file://app/proguard-rules-dev-optimized.pro#L1-L3)

### Duplicate or unexpected package elements

**Symptom:** `AndroidManifest.xml` conflict, duplicate provider authorities, permission duplicates, or manifest merging warnings.

**Checklist:**

1. Compare `src/main/AndroidManifest.xml` with `src/play/AndroidManifest.xml`.
2. Confirm the Play fragment uses `tools:node="remove"` or `tools:replace` only where necessary.
3. Ensure `${applicationId}` tokens expand correctly for `dev`'s `.dev` suffix.
4. Verify that `foss` and `play` do not define overlapping application components unintentionally.

**Section sources**
- [app/src/main/AndroidManifest.xml:1-50](file://app/src/main/AndroidManifest.xml#L1-L50)
- [app/src/play/AndroidManifest.xml:1-17](file://app/src/play/AndroidManifest.xml#L1-L17)

## Conclusion

This project produces four build types and two distribution flavors with clearly separated responsibilities. Debug and plain `dev` prioritize correctness and install safety over package size. `devOptimized` closes the gap between developer experience and production optimization by shrinking without obfuscation. `release` enables full shrinking and optional third-party-signed v3 packaging.

Naming conventions exist specifically so development work cannot mutate production reader state. Application IDs and version-name suffixes make that guarantee visible rather than accidental.

R8 behavior is intentionally narrow: application symbols and the ONNX Runtime API survive because they are accessed indirectly, and Firebase registrars survive because ML Kit discovers them reflectively. Resource excludes protect reproducibility rather than functionality, while `.so` debug symbols are preserved so native crashes can actually be investigated.

When a build stops producing usable outputs, follow the symptom-first checklist: locate the exact variant, list its archive, inspect its manifest and ABI tree, and then adjust only the rule or packaging setting responsible for the observed difference. Broadly disabling shrinking is almost never the right fix; adding precise preservation rules is usually safer and more maintainable.

[No sources needed since this section summarizes findings without analyzing additional source files]