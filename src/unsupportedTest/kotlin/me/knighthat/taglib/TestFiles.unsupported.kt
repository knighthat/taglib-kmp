package me.knighthat.taglib

// Targets without a native binding: every test returns early on TagLib.isSupported.

internal actual fun readFile(path: String): ByteArray = throw UnsupportedOperationException()
internal actual fun writeTempFile(name: String, data: ByteArray): String = throw UnsupportedOperationException()
internal actual fun deleteFile(path: String): Unit = throw UnsupportedOperationException()
internal actual val fdSupported: Boolean = false
internal actual fun <T> withFd(path: String, block: (Int) -> T): T = throw UnsupportedOperationException()
internal actual fun makeReadOnly(path: String): Unit = throw UnsupportedOperationException()
internal actual val isRoot: Boolean = false
internal actual fun directoryPath(): String = "src"
internal actual val pathsSupported: Boolean = false
internal actual val savesBrokenLengthFrame: Boolean = true
