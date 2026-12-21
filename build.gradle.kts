import java.util.Base64
import java.util.Properties
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    `maven-publish`
    signing
}

group = "me.knighthat"
version = System.getenv("VERSION")?.takeIf { it.isNotBlank() } ?: "1.0.0-SNAPSHOT"

// ---------------------------------------------------------------------------
// Native build (CMake): TagLib + the C shim in `shim/`.
// CMake comes from `-Ptkmp.cmake=/path/to/cmake`, default `cmake` on PATH.
// ---------------------------------------------------------------------------
val cmake = providers.gradleProperty("tkmp.cmake").orElse("cmake")
// Always give a job count: a bare `--parallel` is `make -j` with no limit, and with several ABIs
// building at once that runs a CI runner out of memory.
val buildJobs = Runtime.getRuntime().availableProcessors().toString()
val shimDir = layout.projectDirectory.dir("shim")
val nativeInputs = files(
    fileTree(shimDir) { exclude("**/build/**") },
    fileTree(layout.projectDirectory.dir("native/taglib")),
    fileTree(layout.projectDirectory.dir("native/cmake")),
    layout.projectDirectory.file("native/CMakeLists.txt"),
)

val osName = System.getProperty("os.name").lowercase()
val hostOs = when {
    "linux" in osName -> "linux"
    "mac" in osName || "darwin" in osName -> "macos"
    "windows" in osName -> "windows"
    else -> "unknown"
}
val hostArch = when (System.getProperty("os.arch")) {
    "amd64", "x86_64" -> "x86_64"
    "aarch64", "arm64" -> "aarch64"
    else -> "unknown"
}

// JVM: JNI shared library for the host, bundled as a resource.
val jniBuildDir = layout.buildDirectory.dir("native/jni")
val jniConfigure = tasks.register<Exec>("tkmpConfigureJni") {
    group = "tkmp"
    inputs.files(shimDir.file("CMakeLists.txt"))
    outputs.file(jniBuildDir.map { it.file("CMakeCache.txt") })
    commandLine(
        cmake.get(), "-S", shimDir.asFile, "-B", jniBuildDir.get().asFile,
        "-DCMAKE_BUILD_TYPE=Release", "-DTKMP_JNI=ON",
    )
}
val jniLibName = when (hostOs) {
    "windows" -> "tkmp_jni.dll"
    "macos" -> "libtkmp_jni.dylib"
    else -> "libtkmp_jni.so"
}
val jniBuild = tasks.register<Exec>("tkmpBuildJni") {
    group = "tkmp"
    dependsOn(jniConfigure)
    inputs.files(nativeInputs)
    outputs.file(jniBuildDir.map { it.file(jniLibName) })
    commandLine(cmake.get(), "--build", jniBuildDir.get().asFile, "--target", "tkmp_jni", "--config", "Release", "--parallel", buildJobs)
    // Checked here: the Copy that stages a missing file is just skipped (NO-SOURCE), which
    // would ship a natives jar without a library.
    val library = jniBuildDir.map { it.file(jniLibName) }
    doLast { check(library.get().asFile.exists()) { "JNI library not built: ${library.get().asFile}" } }
}
val jvmNativesDir = layout.buildDirectory.dir("generated/jvmNatives")
val jniStage = tasks.register<Copy>("tkmpStageJni") {
    group = "tkmp"
    from(jniBuild.map { jniBuildDir.get().file(jniLibName) })
    into(jvmNativesDir.map { it.dir("native/$hostOs-$hostArch") })
}

// Kotlin/Native targets: static libraries (libtkmp.a, libtag.a, libtkmp_z.a) built with the
// toolchain Kotlin/Native itself uses, so they link against the same sysroot. Cross-building
// is done from a Linux x64 host.
val konanDeps = providers.environmentVariable("KONAN_DATA_DIR")
    .orElse(File(System.getProperty("user.home"), ".konan").path)
    .map { "$it/dependencies" }
val canBuildKonanLibs = hostOs == "linux" && hostArch == "x86_64"

// On a fresh machine (CI) those toolchains are not there yet: Kotlin/Native only downloads them
// when it first compiles, which is after CMake needs them. Ask its compiler to fetch them now.
val konanHome = konanDeps.map {
    val data = File(it).parent
    "$data/kotlin-native-prebuilt-linux-x86_64-${libs.versions.kotlin.get()}"
}

fun registerToolchainDownload(target: String, konanTarget: String): TaskProvider<Exec> =
    tasks.register<Exec>("tkmpToolchain${target.replaceFirstChar { it.uppercase() }}") {
        group = "tkmp"
        enabled = canBuildKonanLibs
        dependsOn("downloadKotlinNativeDistribution")
        commandLine(konanHome.get() + "/bin/konanc", "-Xcheck-dependencies", "-target", konanTarget)
    }

/** Registers configure + build tasks for [target]; returns the build task. */
fun registerStaticLibs(
    target: String,
    toolchain: String,
    env: Map<String, String>,
    konanTarget: String,
): TaskProvider<Exec> {
    val download = registerToolchainDownload(target, konanTarget)
    val dir = layout.buildDirectory.dir("native/$target")
    val toolchainFile = shimDir.file("toolchains/$toolchain")
    val configure = tasks.register<Exec>("tkmpConfigure${target.replaceFirstChar { it.uppercase() }}") {
        group = "tkmp"
        enabled = canBuildKonanLibs
        dependsOn(download)
        inputs.files(shimDir.file("CMakeLists.txt"), toolchainFile)
        outputs.file(dir.map { it.file("CMakeCache.txt") })
        environment(env)
        commandLine(
            cmake.get(), "-S", shimDir.asFile, "-B", dir.get().asFile,
            "-DCMAKE_TOOLCHAIN_FILE=${toolchainFile.asFile}", "-DCMAKE_BUILD_TYPE=Release",
        )
    }
    return tasks.register<Exec>("tkmpBuild${target.replaceFirstChar { it.uppercase() }}") {
        group = "tkmp"
        enabled = canBuildKonanLibs
        dependsOn(configure)
        inputs.files(nativeInputs)
        outputs.files(
            dir.map { it.file("libtkmp.a") },
            dir.map { it.file("taglib/taglib/libtag.a") },
            dir.map { it.file("zlib/libtkmp_z.a") },
        )
        environment(env)
        commandLine(
            cmake.get(), "--build", dir.get().asFile,
            "--target", "tkmp_static", "--target", "tag", "--target", "tkmp_zlib", "--parallel", buildJobs,
        )
    }
}

val linuxX64Build = registerStaticLibs(
    "linuxX64", "konan-linux-x64.cmake",
    mapOf("KONAN_GCC_DIR" to konanDeps.get() + "/x86_64-unknown-linux-gnu-gcc-8.3.0-glibc-2.19-kernel-4.9-2"),
    "linux_x64",
)
val mingwX64Build = registerStaticLibs(
    "mingwX64", "konan-mingw-x64.cmake",
    mapOf(
        "KONAN_LLVM_DIR" to konanDeps.get() + "/llvm-21-x86_64-linux-essentials-116",
        "KONAN_MINGW_DIR" to konanDeps.get() + "/msys2-mingw-w64-x86_64-2",
    ),
    "mingw_x64",
)

// Apple: the same static libraries built with Apple clang from the Xcode SDKs (a Mac only; on
// other hosts the tasks are disabled and Kotlin/Native ignores these targets).
/** Registers Apple configure + build tasks. [sysroot] is the `xcrun --sdk` name. */
fun registerAppleLibs(
    target: String,
    systemName: String,
    sysroot: String,
    arch: String,
    deploymentTarget: String,
): TaskProvider<Exec> {
    val dir = layout.buildDirectory.dir("native/$target")
    val configure = tasks.register<Exec>("tkmpConfigure${target.replaceFirstChar { it.uppercase() }}") {
        group = "tkmp"
        enabled = hostOs == "macos"
        inputs.files(shimDir.file("CMakeLists.txt"))
        outputs.file(dir.map { it.file("CMakeCache.txt") })
        commandLine(
            cmake.get(), "-S", shimDir.asFile, "-B", dir.get().asFile,
            "-DCMAKE_SYSTEM_NAME=$systemName", "-DCMAKE_OSX_SYSROOT=$sysroot",
            "-DCMAKE_OSX_ARCHITECTURES=$arch", "-DCMAKE_OSX_DEPLOYMENT_TARGET=$deploymentTarget",
            "-DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY", "-DCMAKE_BUILD_TYPE=Release",
        )
    }
    return tasks.register<Exec>("tkmpBuild${target.replaceFirstChar { it.uppercase() }}") {
        group = "tkmp"
        enabled = hostOs == "macos"
        dependsOn(configure)
        inputs.files(nativeInputs)
        outputs.files(
            dir.map { it.file("libtkmp.a") },
            dir.map { it.file("taglib/taglib/libtag.a") },
            dir.map { it.file("zlib/libtkmp_z.a") },
        )
        commandLine(
            cmake.get(), "--build", dir.get().asFile,
            "--target", "tkmp_static", "--target", "tag", "--target", "tkmp_zlib", "--parallel", buildJobs,
        )
    }
}

val macosArm64Build = registerAppleLibs("macosArm64", "Darwin", "macosx", "arm64", "11.0")
val iosArm64Build = registerAppleLibs("iosArm64", "iOS", "iphoneos", "arm64", "14.0")
val iosSimulatorArm64Build = registerAppleLibs("iosSimulatorArm64", "iOS", "iphonesimulator", "arm64", "14.0")
val iosX64Build = registerAppleLibs("iosX64", "iOS", "iphonesimulator", "x86_64", "14.0")
val tvosArm64Build = registerAppleLibs("tvosArm64", "tvOS", "appletvos", "arm64", "14.0")
val tvosSimulatorArm64Build = registerAppleLibs("tvosSimulatorArm64", "tvOS", "appletvsimulator", "arm64", "14.0")
val watchosDeviceArm64Build = registerAppleLibs("watchosDeviceArm64", "watchOS", "watchos", "arm64", "7.0")
val watchosSimulatorArm64Build = registerAppleLibs("watchosSimulatorArm64", "watchOS", "watchsimulator", "arm64", "7.0")

/** Binds the `tkmp` C interop of [target] to the libraries built by [build]. */
fun KotlinNativeTarget.tkmpInterop(name: String, build: TaskProvider<Exec>) {
    val dir = layout.buildDirectory.dir("native/$name").get()
    compilations.getByName("main").cinterops.create("tkmp") {
        definitionFile = layout.projectDirectory.file("src/nativeInterop/cinterop/tkmp.def")
        includeDirs(shimDir.dir("include"))
        extraOpts("-libraryPath", dir.asFile.path)
        extraOpts("-libraryPath", dir.dir("taglib/taglib").asFile.path)
        extraOpts("-libraryPath", dir.dir("zlib").asFile.path)
        // Re-run when the native libraries change, otherwise a stale libtag.a is reused.
        tasks.named(interopProcessingTaskName) {
            dependsOn(build)
            inputs.files(build.map { it.outputs.files })
        }
    }
}

// Android: one JNI library per ABI, built with the Android NDK. The NDK is the newest one in
// `<sdk>/ndk`, or `-Ptkmp.ndk=/path/to/ndk` / ANDROID_NDK_ROOT. (Kotlin/Native's bundled
// NDK is r19, too old for TagLib's C++17.) The SDK comes from local.properties or ANDROID_HOME.
val androidSdk: String? = Properties()
    .apply { file("local.properties").takeIf { it.exists() }?.reader()?.use { load(it) } }
    .getProperty("sdk.dir")
    ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
val androidNdk: File? = (
    providers.gradleProperty("tkmp.ndk").orNull ?: System.getenv("ANDROID_NDK_ROOT")
)?.let(::File)
    ?: androidSdk?.let { File(it, "ndk").listFiles { f -> f.isDirectory }?.maxByOrNull { it.name } }
val androidAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
val androidAssetsDir = layout.buildDirectory.dir("generated/androidTestAssets")
val androidJniLibsDir = layout.buildDirectory.dir("generated/androidJniLibs")

// Without an NDK, anything that needs the JNI libraries fails with this message. (A Copy task
// with no sources is skipped, so the failure has to live in a task of its own.)
val requireNdk = tasks.register("tkmpRequireNdk") {
    group = "tkmp"
    doLast {
        if (androidNdk == null) {
            throw GradleException(
                "Android NDK not found. Install one (Android Studio: SDK Manager > SDK Tools > " +
                    "NDK (Side by side)) or pass -Ptkmp.ndk=/path/to/ndk.",
            )
        }
    }
}

val androidJniStages = androidAbis.map { abi ->
    val dir = layout.buildDirectory.dir("native/android-$abi")
    val stage = tasks.register<Copy>("tkmpStageAndroid${abi.filter { it.isLetterOrDigit() }}") {
        group = "tkmp"
        into(androidJniLibsDir.map { it.dir(abi) })
    }
    if (androidNdk == null) {
        stage.configure { dependsOn(requireNdk) }
    } else {
        val configure = tasks.register<Exec>("tkmpConfigureAndroid${abi.filter { it.isLetterOrDigit() }}") {
            group = "tkmp"
            inputs.files(shimDir.file("CMakeLists.txt"))
            outputs.file(dir.map { it.file("CMakeCache.txt") })
            commandLine(
                cmake.get(), "-S", shimDir.asFile, "-B", dir.get().asFile,
                "-DCMAKE_TOOLCHAIN_FILE=${androidNdk.resolve("build/cmake/android.toolchain.cmake")}",
                "-DANDROID_ABI=$abi", "-DANDROID_PLATFORM=android-${libs.versions.android.minSdk.get()}",
                "-DANDROID_STL=c++_static", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                "-DCMAKE_BUILD_TYPE=Release", "-DTKMP_JNI=ON",
            )
        }
        val build = tasks.register<Exec>("tkmpBuildAndroid${abi.filter { it.isLetterOrDigit() }}") {
            group = "tkmp"
            dependsOn(configure)
            inputs.files(nativeInputs)
            outputs.file(dir.map { it.file("libtkmp_jni.so") })
            commandLine(cmake.get(), "--build", dir.get().asFile, "--target", "tkmp_jni", "--parallel", buildJobs)
        }
        stage.configure { from(build.map { dir.get().file("libtkmp_jni.so") }) }
    }
    stage
}

// JS / Wasm: one tkmp.wasm (wasi-sdk reactor module), embedded in the library as base64 text so
// it loads the same way in Node and browsers. The SDK is `-Ptkmp.wasiSdk=/path`, WASI_SDK_PATH,
// or an unpacked `build/toolchains/wasi-sdk-*` (from https://github.com/WebAssembly/wasi-sdk).
val wasiSdk: File? = (providers.gradleProperty("tkmp.wasiSdk").orNull ?: System.getenv("WASI_SDK_PATH"))
    ?.let(::File)
    ?: layout.buildDirectory.dir("toolchains").get().asFile
        .listFiles { f -> f.name.startsWith("wasi-sdk-") && f.isDirectory }?.maxByOrNull { it.name }
val wasmBuildDir = layout.buildDirectory.dir("native/wasm")
val wasmDataDir = layout.buildDirectory.dir("generated/wasmData")
val wasmBuild = wasiSdk?.let { sdk ->
    val configure = tasks.register<Exec>("tkmpConfigureWasm") {
        group = "tkmp"
        inputs.files(shimDir.file("CMakeLists.txt"))
        outputs.file(wasmBuildDir.map { it.file("CMakeCache.txt") })
        environment("WASI_SDK_PREFIX", sdk)
        // TagLib uses C++ exceptions, so this is wasm exception handling (-fwasm-exceptions).
        commandLine(
            cmake.get(), "-S", shimDir.asFile, "-B", wasmBuildDir.get().asFile,
            "-DCMAKE_TOOLCHAIN_FILE=${sdk.resolve("share/cmake/wasi-sdk-p1.cmake")}",
            "-DCMAKE_BUILD_TYPE=Release", "-DTKMP_WASM=ON",
            "-DCMAKE_C_FLAGS=-fwasm-exceptions", "-DCMAKE_CXX_FLAGS=-fwasm-exceptions",
            "-DCMAKE_EXE_LINKER_FLAGS=-fwasm-exceptions",
        )
    }
    tasks.register<Exec>("tkmpBuildWasm") {
        group = "tkmp"
        dependsOn(configure)
        inputs.files(nativeInputs)
        outputs.file(wasmBuildDir.map { it.file("tkmp.wasm") })
        environment("WASI_SDK_PREFIX", sdk)
        commandLine(cmake.get(), "--build", wasmBuildDir.get().asFile, "--target", "tkmp_wasm", "--parallel", buildJobs)
    }
}
val wasmData = tasks.register("tkmpGenerateWasmData") {
    group = "tkmp"
    val wasm = wasmBuildDir.map { it.file("tkmp.wasm") }
    val out = wasmDataDir.map { it.file("me/knighthat/taglib/TkmpWasmData.kt") }
    outputs.file(out)
    // Built here with wasi-sdk, or already there (a CI job that cannot run wasi-sdk downloads it).
    if (wasmBuild != null) dependsOn(wasmBuild)
    inputs.files(wasm).optional()
    doLast {
        val file = wasm.get().asFile
        if (!file.exists()) {
            throw GradleException(
                "wasi-sdk not found. Unpack https://github.com/WebAssembly/wasi-sdk/releases into " +
                    "build/toolchains/ or pass -Ptkmp.wasiSdk=/path/to/wasi-sdk (or set WASI_SDK_PATH).",
            )
        }
        val b64 = Base64.getEncoder().encodeToString(file.readBytes())
        out.get().asFile.apply {
            parentFile.mkdirs()
            writeText(
                "package me.knighthat.taglib\n\n// Generated by tkmpGenerateWasmData: tkmp.wasm as base64, in chunks.\n" +
                    "internal val TKMP_WASM_BASE64: Array<String> = arrayOf(\n" +
                    b64.chunked(16384).joinToString("") { "    \"$it\",\n" } + ")\n",
            )
        }
    }
}

kotlin {
    explicitApi()
    jvmToolchain(21)

    // Android (AGP KMP library plugin)
    android {
        namespace = "me.knighthat.taglib"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTestBuilder {}
        // On-device tests (connectedAndroidDeviceTest) share commonTest.
        withDeviceTestBuilder { sourceSetTreeName = "test" }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }

    // JVM
    jvm()

    // JS / Wasm
    js {
        browser()
        nodejs()
        binaries.library()
    }
    wasmJs {
        compilerOptions.optIn.add("kotlin.js.ExperimentalWasmJsInterop")
        browser()
        nodejs()
        binaries.library()
    }
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmWasi {
        wasmtime()
    }

    // Apple
    macosArm64 { tkmpInterop("macosArm64", macosArm64Build) }
    iosX64 { tkmpInterop("iosX64", iosX64Build) }
    iosArm64 { tkmpInterop("iosArm64", iosArm64Build) }
    iosSimulatorArm64 { tkmpInterop("iosSimulatorArm64", iosSimulatorArm64Build) }
    tvosArm64 { tkmpInterop("tvosArm64", tvosArm64Build) }
    tvosSimulatorArm64 { tkmpInterop("tvosSimulatorArm64", tvosSimulatorArm64Build) }
    watchosArm64()
    watchosSimulatorArm64 { tkmpInterop("watchosSimulatorArm64", watchosSimulatorArm64Build) }
    watchosDeviceArm64 { tkmpInterop("watchosDeviceArm64", watchosDeviceArm64Build) }

    // Linux / Windows
    linuxX64 { tkmpInterop("linuxX64", linuxX64Build) }
    linuxArm64()
    mingwX64 { tkmpInterop("mingwX64", mingwX64Build) }

    // linux, mingw and Apple share one binding over the C interop ("tkmpNativeMain").
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("tkmpNative") {
                withLinuxX64()
                withMingwX64()
                // watchosArm64 is arm64_32 (32-bit size_t), which this binding does not handle:
                // it stays on the stub.
                group("tkmpApple") {
                    withMacos()
                    withIos()
                    withTvos()
                    withWatchosDeviceArm64()
                    withWatchosSimulatorArm64()
                }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.androidx.test.runner)
            implementation(libs.androidx.test.ext.junit)
        }
        // Fixtures travel as Java resources (the variant API's assets hook did not apply).
        getByName("androidDeviceTest").resources.srcDir(androidAssetsDir)
        // js and wasmJs share one binding over tkmp.wasm.
        getByName("webMain").kotlin.srcDir(files(wasmDataDir).builtBy(wasmData))
        // The JNI library is not in the published jar (it ships as taglib-natives-<os>-<arch>);
        // tests get the host's from here.
        jvmTest {
            resources.srcDir(jvmNativesDir)
        }
        // Targets whose native binding is not implemented yet share a stub.
        val unsupported = setOf(
            "wasmWasiMain", "linuxArm64Main",
            "watchosArm64Main",
        )
        configureEach {
            // The JVM and Android share the JNI binding. A srcDir, not a hierarchy group:
            // the group matcher does not see the Android library target.
            if (name == "jvmMain" || name == "androidMain") kotlin.srcDir("src/tkmpJniMain/kotlin")
            if (name in unsupported) kotlin.srcDir("src/unsupportedMain/kotlin")
            // Matching test source sets ("jsMain" -> "jsTest", Android's is "androidHostTest").
            if (name in unsupported.map { it.removeSuffix("Main") + "Test" }) {
                kotlin.srcDir("src/unsupportedTest/kotlin")
            }
            // Android host tests run on the build machine's JVM, so they use the JVM test
            // helpers and the host's JNI library (not the Android ones).
            if (name == "androidHostTest") {
                kotlin.srcDir("src/jvmTest/kotlin")
            }
        }
    }
}

tasks.matching { it.name == "jvmTestProcessResources" }.configureEach { dependsOn(jniStage) }

// Package the JNI libraries into the AAR (jni/<abi>/libtkmp_jni.so).
extensions.getByType<com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension>().onVariants { variant ->
    variant.sources.jniLibs?.addStaticSourceDirectory(androidJniLibsDir.get().asFile.path)
}
tasks.matching { it.name.endsWith("JniLibFolders") || it.name.endsWith("JniLibsProjectOnly") }
    .configureEach { dependsOn(androidJniStages) }

// Host tests of the Android target run on the build machine's JVM: load the host JNI library
// through java.library.path (NativeLoader falls back to System.loadLibrary, as Android does).
tasks.matching { it.name == "testAndroidHostTest" }.configureEach {
    dependsOn(jniStage)
    (this as Test).systemProperty(
        "java.library.path",
        jvmNativesDir.get().dir("native/$hostOs-$hostArch").asFile.path,
    )
}

// Fixtures for the on-device tests, packaged as resources under native/tests/data/.
val androidTestAssets = tasks.register<Copy>("tkmpStageAndroidTestAssets") {
    from("native/tests/data")
    into(androidAssetsDir.map { it.dir("native/tests/data") })
}
tasks.matching { it.name.contains("DeviceTest") && (it.name.contains("JavaRes") || it.name.contains("Resources")) }
    .configureEach { dependsOn(androidTestAssets) }

// JS and Wasm tests run on the Node from PATH: the plugin's own download needs a repository
// that this build's FAIL_ON_PROJECT_REPOS setting forbids.
rootProject.plugins.withType<org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsPlugin> {
    rootProject.extensions.getByType<org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsEnvSpec>().download = false
}
rootProject.plugins.withType<org.jetbrains.kotlin.gradle.targets.wasm.nodejs.WasmNodeJsPlugin> {
    rootProject.extensions.getByType<org.jetbrains.kotlin.gradle.targets.wasm.nodejs.WasmNodeJsEnvSpec>().download = false
}

// The npm lock files record the project version, so a release build (VERSION set) always differs
// from the committed ones. Nothing is published to npm: leave the lock files alone then.
if (providers.environmentVariable("VERSION").isPresent) {
    rootProject.tasks.matching { it.name == "kotlinStorePackageLock" || it.name == "kotlinWasmStorePackageLock" }
        .configureEach { enabled = false }
}

// ---------------------------------------------------------------------------
// Publishing (Maven Central, Central Portal). The JVM jar carries no native code: each
// platform's JNI library is its own artifact, `taglib-natives-<os>-<arch>`, built by the CI
// matrix on a matching host (see .github/workflows). The JVM variant lists all of them as
// runtime dependencies, so the default works everywhere and a consumer can `exclude` the
// platforms it does not ship. NativeLoader's error for a missing one names the artifact.
// ---------------------------------------------------------------------------
val nativePlatforms = listOf("linux-x86_64", "linux-aarch64", "macos-x86_64", "macos-aarch64", "windows-x86_64")
val hostPlatform = "$hostOs-$hostArch"

// Runtime-only, and only on the published variant: jvmRuntimeElements is an outgoing
// configuration, so the project's own classpaths (and its tests) do not resolve these.
val publishedNatives = configurations.create("tkmpPublishedNatives") {
    isCanBeConsumed = false
    isCanBeResolved = false
    nativePlatforms.forEach { dependencies.add(project.dependencies.create("$group:taglib-natives-$it:$version")) }
}
configurations.named("jvmRuntimeElements") { extendsFrom(publishedNatives) }

val nativesJar = tasks.register<Jar>("tkmpNativesJar") {
    group = "tkmp"
    description = "Packages the host's JNI library as taglib-natives-$hostPlatform."
    archiveBaseName = "taglib-natives-$hostPlatform"
    dependsOn(jniStage)
    from(jvmNativesDir)
    from(layout.projectDirectory.file("NOTICE"))
    from(layout.projectDirectory.dir("licenses")) { into("licenses") }
}
val nativesSourcesJar = tasks.register<Jar>("tkmpNativesSourcesJar") {
    archiveBaseName = "taglib-natives-$hostPlatform"
    archiveClassifier = "sources"
    from(shimDir.dir("src")); from(shimDir.dir("jni")); from(shimDir.dir("include"))
}
val nativesJavadocJar = tasks.register<Jar>("tkmpNativesJavadocJar") {
    archiveBaseName = "taglib-natives-$hostPlatform"
    archiveClassifier = "javadoc" // empty: Central requires one
}
if (hostPlatform in nativePlatforms) {
    publishing.publications.register<MavenPublication>("natives") {
        artifactId = "taglib-natives-$hostPlatform"
        artifact(nativesJar)
        artifact(nativesSourcesJar)
        artifact(nativesJavadocJar)
        pom.description = "Native TagLib binding (JNI) for $hostPlatform, used by taglib-kmp on the JVM."
    }
}

// Every publication gets the same POM, an empty javadoc jar (Central requires one) and, when
// SIGNING_KEY is set, a signature. They go to build/staging in Maven layout; CI zips that and
// uploads it to the Central Portal (the Portal takes a bundle, not a Gradle repository).
publishing {
    repositories {
        maven {
            name = "staging"
            url = uri(layout.buildDirectory.dir("staging"))
        }
    }
    publications.withType<MavenPublication>().configureEach {
        // One jar per publication: a shared one gets a shared signature file, which ties every
        // publish task to all the signing tasks, and so to every target's build.
        if (name != "natives") {
            val publication = name
            artifact(tasks.register<Jar>("tkmp${publication.replaceFirstChar { it.uppercase() }}JavadocJar") {
                archiveBaseName = "taglib-kmp-$publication"
                archiveClassifier = "javadoc"
            })
        }
        pom {
            name = "taglib-kmp"
            description = "Kotlin Multiplatform wrapper around TagLib: read and write audio tags and cover art."
            inceptionYear = "2026"
            url = providers.gradleProperty("POM_URL")
            licenses {
                license {
                    name = "The Apache License, Version 2.0"
                    url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                    distribution = "repo"
                }
                license {
                    name = "Mozilla Public License 1.1 (TagLib, linked statically)"
                    url = "https://www.mozilla.org/MPL/1.1/"
                    distribution = "repo"
                }
            }
            developers {
                developer {
                    id = "knighthat"
                    name = "knighthat"
                    url = "https://github.com/knighthat"
                }
            }
            scm {
                url = providers.gradleProperty("POM_URL")
                connection = providers.gradleProperty("POM_URL").map { "scm:git:$it.git" }
                developerConnection = providers.gradleProperty("POM_URL").map { "scm:git:$it.git" }
            }
        }
    }
}
signing {
    val key = providers.environmentVariable("SIGNING_KEY")
    if (key.isPresent) {
        useInMemoryPgpKeys(key.get(), providers.environmentVariable("SIGNING_KEY_PASSWORD").orNull)
        sign(publishing.publications)
    }
}

// Simulator tests run elsewhere than the project directory and need to be told where the fixtures
// are. `simctl` hands a child only the variables prefixed with SIMCTL_CHILD_.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    val root = layout.projectDirectory.asFile.absolutePath
    environment("TKMP_ROOT", root)
    environment("SIMCTL_CHILD_TKMP_ROOT", root)
}
