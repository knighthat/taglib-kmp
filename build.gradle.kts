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

// Linux x64 (Kotlin/Native): static libraries built with Kotlin/Native's bundled gcc,
// so they link against the same glibc sysroot Kotlin/Native uses.
val konanHome = providers.environmentVariable("KONAN_DATA_DIR")
    .orElse(File(System.getProperty("user.home"), ".konan").path)
val linuxX64Dir = layout.buildDirectory.dir("native/linuxX64")
val linuxX64Configure = tasks.register<Exec>("tkmpConfigureLinuxX64") {
    group = "tkmp"
    enabled = hostOs == "linux" && hostArch == "x86_64"
    inputs.files(shimDir.file("CMakeLists.txt"), shimDir.file("toolchains/konan-linux-x64.cmake"))
    outputs.file(linuxX64Dir.map { it.file("CMakeCache.txt") })
    environment(
        "KONAN_GCC_DIR",
        konanHome.map { "$it/dependencies/x86_64-unknown-linux-gnu-gcc-8.3.0-glibc-2.19-kernel-4.9-2" }.get(),
    )
    commandLine(
        cmake.get(), "-S", shimDir.asFile, "-B", linuxX64Dir.get().asFile,
        "-DCMAKE_TOOLCHAIN_FILE=${shimDir.file("toolchains/konan-linux-x64.cmake").asFile}",
        "-DCMAKE_BUILD_TYPE=Release",
    )
}
val linuxX64Build = tasks.register<Exec>("tkmpBuildLinuxX64") {
    group = "tkmp"
    enabled = hostOs == "linux" && hostArch == "x86_64"
    dependsOn(linuxX64Configure)
    inputs.files(nativeInputs)
    outputs.files(
        linuxX64Dir.map { it.file("libtkmp.a") },
        linuxX64Dir.map { it.file("taglib/taglib/libtag.a") },
        linuxX64Dir.map { it.file("zlib/libtkmp_z.a") },
    )
    commandLine(
        cmake.get(), "--build", linuxX64Dir.get().asFile,
        "--target", "tkmp_static", "--target", "tag", "--target", "tkmp_zlib", "--parallel",
    )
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
    linuxX64 {
        compilations.getByName("main").cinterops.create("tkmp") {
            definitionFile = layout.projectDirectory.file("src/nativeInterop/cinterop/tkmp.def")
            includeDirs(shimDir.dir("include"))
            extraOpts("-libraryPath", linuxX64Dir.get().asFile.path)
            extraOpts("-libraryPath", linuxX64Dir.get().dir("taglib/taglib").asFile.path)
            extraOpts("-libraryPath", linuxX64Dir.get().dir("zlib").asFile.path)
            // Re-run when the native libraries change, otherwise a stale libtag.a is reused.
            tasks.named(interopProcessingTaskName) {
                dependsOn(linuxX64Build)
                inputs.files(linuxX64Build.map { it.outputs.files })
            }
        }
    }
    linuxArm64()
    mingwX64()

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
            "jsMain", "wasmJsMain", "wasmWasiMain", "androidMain", "linuxArm64Main", "mingwX64Main",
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
