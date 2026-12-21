@file:OptIn(ExperimentalForeignApi::class)

package me.knighthat.taglib

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.O_RDWR
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.close
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite
import platform.posix.getenv
import platform.posix.mkstemps
import platform.posix.open
import platform.posix.unlink

// Fixture paths are relative to the project. A simulator does not start tests there, so Gradle
// passes the project directory in TKMP_ROOT (see build.gradle.kts).
private fun resolve(path: String): String {
    val root = getenv("TKMP_ROOT")?.toKString()
    return if (path.startsWith("/") || root == null) path else "$root/$path"
}

internal actual fun readFile(path: String): ByteArray {
    val f = fopen(resolve(path), "rb") ?: error("cannot open ${resolve(path)}")
    try {
        fseek(f, 0, SEEK_END)
        val size = ftell(f).toInt()
        fseek(f, 0, SEEK_SET)
        val out = ByteArray(size)
        if (size > 0) out.usePinned { fread(it.addressOf(0), 1.convert(), size.convert(), f) }
        return out
    } finally {
        fclose(f)
    }
}

internal actual fun writeTempFile(name: String, data: ByteArray): String = memScoped {
    val suffix = "-$name" // keep the extension: some formats are detected by it
    val template = "/tmp/taglib-kmp-XXXXXX$suffix"
    val buf = allocArray<ByteVar>(template.length + 1)
    template.encodeToByteArray().forEachIndexed { i, b -> buf[i] = b }
    val fd = mkstemps(buf, suffix.length)
    check(fd >= 0) { "mkstemp failed" }
    close(fd)
    val path = buf.toKString()
    val f = fopen(path, "wb") ?: error("cannot open $path")
    if (data.isNotEmpty()) data.usePinned { fwrite(it.addressOf(0), 1.convert(), data.size.convert(), f) }
    fclose(f)
    path
}

internal actual fun deleteFile(path: String) {
    unlink(path)
}

internal actual val fdSupported: Boolean = true

internal actual fun <T> withFd(path: String, block: (Int) -> T): T {
    val fd = open(path, O_RDWR)
    check(fd >= 0) { "cannot open $path" }
    try {
        return block(fd)
    } finally {
        close(fd)
    }
}

internal actual fun makeReadOnly(path: String) {
    check(platform.posix.chmod(path, 0b100_100_100u) == 0) { "chmod failed" }
}

internal actual val isRoot: Boolean = platform.posix.getuid() == 0u
internal actual fun directoryPath(): String = resolve("src")
internal actual val pathsSupported: Boolean = true
internal actual val savesBrokenLengthFrame: Boolean = true
