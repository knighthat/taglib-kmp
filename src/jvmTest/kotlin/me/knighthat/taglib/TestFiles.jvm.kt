package me.knighthat.taglib

import java.io.File

internal actual fun readFile(path: String): ByteArray = File(path).readBytes()

internal actual fun writeTempFile(name: String, data: ByteArray): String =
    File.createTempFile("taglib-kmp-", "-$name").also { it.writeBytes(data) }.path

internal actual fun deleteFile(path: String) {
    File(path).delete()
}

internal actual val fdSupported: Boolean = false

internal actual fun <T> withFd(path: String, block: (Int) -> T): T =
    throw UnsupportedOperationException("The JVM cannot expose raw file descriptors")

internal actual fun makeReadOnly(path: String) {
    check(File(path).setWritable(false, false)) { "chmod failed" }
}

internal actual val isRoot: Boolean = System.getProperty("user.name") == "root"
internal actual fun directoryPath(): String = "src"
internal actual val pathsSupported: Boolean = true
internal actual val savesBrokenLengthFrame: Boolean = true
