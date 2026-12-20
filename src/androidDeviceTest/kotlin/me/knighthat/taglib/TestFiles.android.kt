package me.knighthat.taglib

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

// Fixtures are packaged as Java resources with the same relative path the other targets use.
internal actual fun readFile(path: String): ByteArray =
    // Absolute paths are temp files written by the tests; relative ones are packaged fixtures.
    if (File(path).isAbsolute) File(path).readBytes() else (object {}.javaClass.classLoader!!.getResourceAsStream(path) ?: throw java.io.FileNotFoundException(path))
        .use { it.readBytes() }

internal actual fun writeTempFile(name: String, data: ByteArray): String =
    File.createTempFile("taglib-kmp-", "-$name", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        .also { it.writeBytes(data) }.path

internal actual fun deleteFile(path: String) {
    File(path).delete()
}

internal actual val fdSupported: Boolean = true

internal actual fun <T> withFd(path: String, block: (Int) -> T): T =
    ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_WRITE).use { block(it.fd) }

internal actual fun makeReadOnly(path: String) {
    check(File(path).setWritable(false, false)) { "chmod failed" }
}

internal actual val isRoot: Boolean = false
internal actual fun directoryPath(): String = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.path
internal actual val pathsSupported: Boolean = true
internal actual val savesBrokenLengthFrame: Boolean = true
