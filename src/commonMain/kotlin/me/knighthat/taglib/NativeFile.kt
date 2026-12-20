package me.knighthat.taglib

/** The per-platform binding to the C shim (`shim/include/tkmp.h`). */
internal interface NativeFile : AutoCloseable {
    fun audioProperties(): AudioProperties?
    fun readProperties(): Map<String, List<String>>

    /** Returns the keys TagLib rejected. */
    fun writeProperties(properties: Map<String, List<String>>): List<String>
    fun readPictures(): List<Picture>
    fun writePictures(pictures: List<Picture>)
    fun save()

    /** Current content of a byte-backed file, otherwise `null`. */
    fun bytes(): ByteArray?
}

internal expect val nativeSupported: Boolean

internal expect fun openNativeFile(
    source: AudioSource,
    readOnly: Boolean,
    readStyle: ReadStyle,
): NativeFile

/** Mirrors `TKMP_*` in tkmp.h. */
internal object ErrorCode {
    const val OK = 0
    const val IO = 1
    const val UNSUPPORTED = 2
    const val CORRUPT = 3
    const val READONLY = 4
    const val ARGUMENT = 5
}

internal fun throwFor(code: Int, what: String): Nothing = throw when (code) {
    ErrorCode.UNSUPPORTED -> UnsupportedFormatException("$what: unsupported format")
    ErrorCode.CORRUPT -> CorruptFileException("$what: corrupt file")
    ErrorCode.IO -> TagLibIOException("$what: I/O error")
    ErrorCode.READONLY -> IllegalStateException("$what: file is read-only")
    ErrorCode.ARGUMENT -> IllegalArgumentException("$what: invalid argument")
    else -> TagLibException("$what: unknown error ($code)")
}
