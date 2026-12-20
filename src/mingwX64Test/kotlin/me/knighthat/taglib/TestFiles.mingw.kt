@file:OptIn(ExperimentalForeignApi::class)

package me.knighthat.taglib

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite
import platform.posix.getenv
import platform.posix.remove

private var counter = 0

internal actual fun readFile(path: String): ByteArray {
    val f = fopen(path, "rb") ?: error("cannot open $path")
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

internal actual fun writeTempFile(name: String, data: ByteArray): String {
    val dir = getenv("TEMP")?.toKString() ?: "."
    val path = "$dir\\taglib-kmp-${platform.windows.GetCurrentProcessId()}-${platform.windows.GetTickCount()}-${counter++}-$name"
    val f = fopen(path, "wb") ?: error("cannot open $path")
    if (data.isNotEmpty()) data.usePinned { fwrite(it.addressOf(0), 1.convert(), data.size.convert(), f) }
    fclose(f)
    return path
}

internal actual fun deleteFile(path: String) {
    // Windows refuses to delete a read-only file.
    platform.posix.chmod(path, 0b110_110_110)
    remove(path)
}

// Windows has no POSIX file descriptors to hand over.
internal actual val fdSupported: Boolean = false

internal actual fun <T> withFd(path: String, block: (Int) -> T): T =
    throw UnsupportedOperationException("File descriptors are not supported on Windows")

internal actual fun makeReadOnly(path: String) {
    check(platform.posix.chmod(path, 0b100_100_100) == 0) { "chmod failed" }
}

internal actual val isRoot: Boolean = false
internal actual fun directoryPath(): String = "src"
internal actual val pathsSupported: Boolean = true
internal actual val savesBrokenLengthFrame: Boolean = true
