package me.knighthat.taglib.internal

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object NativeLoader {
    private var loaded = false

    @Synchronized
    fun load() {
        if (loaded) return
        val os = System.getProperty("os.name")!!.lowercase().let {
            when {
                "linux" in it -> "linux"
                "mac" in it || "darwin" in it -> "macos"
                "windows" in it -> "windows"
                else -> it
            }
        }
        val arch = System.getProperty("os.arch").let {
            when (it) {
                "amd64", "x86_64" -> "x86_64"
                "aarch64", "arm64" -> "aarch64"
                else -> it
            }
        }
        val file = when (os) {
            "windows" -> "tkmp_jni.dll"
            "macos" -> "libtkmp_jni.dylib"
            else -> "libtkmp_jni.so"
        }
        val resource = "/native/$os-$arch/$file"
        val stream = NativeLoader::class.java.getResourceAsStream(resource)
        if (stream != null) {
            val dir = Files.createTempDirectory("taglib-kmp").toFile().apply { deleteOnExit() }
            val out = File(dir, file).apply { deleteOnExit() }
            stream.use { Files.copy(it, out.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            System.load(out.absolutePath)
        } else {
            try {
                System.loadLibrary("tkmp_jni") // e.g. Android, or java.library.path
            } catch (e: UnsatisfiedLinkError) {
                throw UnsatisfiedLinkError(
                    "No TagLib native library for $os-$arch (looked for $resource). " +
                        "Add the taglib-natives-$os-$arch artifact to your runtime classpath.",
                ).apply { initCause(e) }
            }
        }
        loaded = true
    }
}
