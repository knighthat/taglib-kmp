package me.knighthat.taglib

/** File access for tests; commonTest has no I/O of its own. Paths are relative to the project dir. */
internal expect fun readFile(path: String): ByteArray

/** Writes [data] to a fresh temporary file and returns its path. */
internal expect fun writeTempFile(name: String, data: ByteArray): String

internal expect fun deleteFile(path: String)

/** Whether [withFd] works here. */
internal expect val fdSupported: Boolean

/** Opens [path] read-write as a raw POSIX file descriptor for the duration of [block]. */
internal expect fun <T> withFd(path: String, block: (Int) -> T): T

/** Removes write permission from [path]. */
internal expect fun makeReadOnly(path: String)

/** Whether permission checks are bypassed (running as root). */
internal expect val isRoot: Boolean

/** A path that exists and is a directory. */
internal expect fun directoryPath(): String

/** Whether [AudioSource.Path] works here (not on JS or Wasm, which have bytes only). */
internal expect val pathsSupported: Boolean

/** Whether the broken-length ID3v2 fixture can be saved (WebAssembly traps on it, see CompressedFrameTest). */
internal expect val savesBrokenLengthFrame: Boolean
