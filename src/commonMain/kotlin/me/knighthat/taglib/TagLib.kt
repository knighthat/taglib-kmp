package me.knighthat.taglib

/** Library-wide information. */
public object TagLib {
    /**
     * Whether this platform has a native TagLib binding. When `false`, opening any
     * [AudioFile] throws [UnsupportedOperationException].
     */
    public val isSupported: Boolean get() = nativeSupported
}
