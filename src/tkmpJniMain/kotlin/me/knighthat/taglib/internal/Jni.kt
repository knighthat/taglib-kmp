package me.knighthat.taglib.internal

/** JNI entry points, implemented in `shim/jni/tkmp_jni.cpp`. Strings are UTF-8 byte arrays. */
internal object Jni {
    init {
        NativeLoader.load()
    }

    /** [kind]: 0 = path, 1 = file descriptor, 2 = bytes. Returns a handle, or 0 and an error in [err]. */
    @JvmStatic external fun open(
        kind: Int, path: ByteArray?, fd: Int, bytes: ByteArray?,
        readOnly: Boolean, style: Int, err: IntArray,
    ): Long

    @JvmStatic external fun close(handle: Long)
    @JvmStatic external fun save(handle: Long): Int
    @JvmStatic external fun bytes(handle: Long): ByteArray?
    @JvmStatic external fun audioProps(handle: Long): IntArray?

    /** Flattened as `[key, "<n>", v1..vn, key, "<n>", ...]`. */
    @JvmStatic external fun properties(handle: Long): Array<ByteArray>

    /** Takes the same flat form; returns rejected keys, or `null` on error. */
    @JvmStatic external fun setProperties(handle: Long, flat: Array<ByteArray>): Array<ByteArray>?

    @JvmStatic external fun pictureCount(handle: Long): Int
    @JvmStatic external fun pictureData(handle: Long, index: Int): ByteArray

    /** [field]: 0 = MIME type, 1 = description, 2 = picture type. */
    @JvmStatic external fun pictureString(handle: Long, index: Int, field: Int): ByteArray
    @JvmStatic external fun setPictures(
        handle: Long, data: Array<ByteArray>, mimes: Array<ByteArray>,
        descriptions: Array<ByteArray>, types: Array<ByteArray>,
    ): Int

    @JvmStatic external fun version(): ByteArray
}
