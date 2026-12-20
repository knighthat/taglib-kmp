import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

group = "me.knighthat"
version = System.getenv("VERSION") ?: "1.0.0-SNAPSHOT"

// ---------------------------------------------------------------------------
// Native build (CMake): TagLib + the C shim in `shim/`.
// CMake comes from `-Ptkmp.cmake=/path/to/cmake`, default `cmake` on PATH.
// ---------------------------------------------------------------------------
val cmake = providers.gradleProperty("tkmp.cmake").orElse("cmake")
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
    commandLine(cmake.get(), "--build", jniBuildDir.get().asFile, "--target", "tkmp_jni", "--parallel")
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

/** Registers configure + build tasks for [target]; returns the build task. */
fun registerStaticLibs(
    target: String,
    toolchain: String,
    env: Map<String, String>,
): TaskProvider<Exec> {
    val dir = layout.buildDirectory.dir("native/$target")
    val toolchainFile = shimDir.file("toolchains/$toolchain")
    val configure = tasks.register<Exec>("tkmpConfigure${target.replaceFirstChar { it.uppercase() }}") {
        group = "tkmp"
        enabled = canBuildKonanLibs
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
            "--target", "tkmp_static", "--target", "tag", "--target", "tkmp_zlib", "--parallel",
        )
    }
}

val linuxX64Build = registerStaticLibs(
    "linuxX64", "konan-linux-x64.cmake",
    mapOf("KONAN_GCC_DIR" to konanDeps.get() + "/x86_64-unknown-linux-gnu-gcc-8.3.0-glibc-2.19-kernel-4.9-2"),
)
val mingwX64Build = registerStaticLibs(
    "mingwX64", "konan-mingw-x64.cmake",
    mapOf(
        "KONAN_LLVM_DIR" to konanDeps.get() + "/llvm-21-x86_64-linux-essentials-116",
        "KONAN_MINGW_DIR" to konanDeps.get() + "/msys2-mingw-w64-x86_64-2",
    ),
)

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

kotlin {
    explicitApi()
    jvmToolchain(21)

    // Android (AGP KMP library plugin)
    android {
        namespace = "me.knighthat.taglib"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTestBuilder {}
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
        browser()
        nodejs()
        binaries.library()
    }
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmWasi {
        wasmtime()
    }

    // Apple
    macosArm64()
    iosX64()
    iosArm64()
    iosSimulatorArm64()
    tvosArm64()
    tvosSimulatorArm64()
    watchosArm64()
    watchosSimulatorArm64()
    watchosDeviceArm64()

    // Linux / Windows
    linuxX64 { tkmpInterop("linuxX64", linuxX64Build) }
    linuxArm64()
    mingwX64 { tkmpInterop("mingwX64", mingwX64Build) }

    // linuxX64 and mingwX64 share one binding over the C interop ("tkmpNativeMain").
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("tkmpNative") {
                withLinuxX64()
                withMingwX64()
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        jvmMain {
            resources.srcDir(jvmNativesDir)
        }
        // Targets whose native binding is not implemented yet share a stub.
        val unsupported = setOf(
            "jsMain", "wasmJsMain", "wasmWasiMain", "androidMain", "linuxArm64Main",
            "macosArm64Main", "iosX64Main", "iosArm64Main", "iosSimulatorArm64Main",
            "tvosArm64Main", "tvosSimulatorArm64Main",
            "watchosArm64Main", "watchosSimulatorArm64Main", "watchosDeviceArm64Main",
        )
        configureEach {
            if (name in unsupported) kotlin.srcDir("src/unsupportedMain/kotlin")
            // Matching test source sets ("jsMain" -> "jsTest", Android's is "androidHostTest").
            if (name in unsupported.map { it.removeSuffix("Main") + "Test" } || name == "androidHostTest") {
                kotlin.srcDir("src/unsupportedTest/kotlin")
            }
        }
    }
}

tasks.matching { it.name == "jvmProcessResources" || it.name == "jvmSourcesJar" }
    .configureEach { dependsOn(jniStage) }
