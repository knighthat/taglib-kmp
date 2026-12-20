package me.knighthat.taglib

// Targets without a native binding yet (see PLAN.md milestones).

internal actual val nativeSupported: Boolean = false

internal actual fun openNativeFile(
    source: AudioSource,
    readOnly: Boolean,
    readStyle: ReadStyle,
): NativeFile = throw UnsupportedOperationException("TagLib is not available on this platform yet")
