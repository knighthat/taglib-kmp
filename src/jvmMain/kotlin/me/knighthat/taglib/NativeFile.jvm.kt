package me.knighthat.taglib

import me.knighthat.taglib.internal.Jni

internal actual val nativeSupported: Boolean = true

internal actual fun openNativeFile(
    source: AudioSource,
    readOnly: Boolean,
    readStyle: ReadStyle,
): NativeFile {
    val err = IntArray(1)
    val style = readStyle.ordinal
    val handle = when (source) {
        is AudioSource.Path ->
            Jni.open(0, source.path.encodeToByteArray(), -1, null, readOnly, style, err)
        is AudioSource.FileDescriptor -> Jni.open(1, null, source.fd, null, readOnly, style, err)
        is AudioSource.Bytes ->
            Jni.open(2, source.fileName?.encodeToByteArray(), -1, source.data, readOnly, style, err)
    }
    if (handle == 0L) throwFor(err[0], source.describe())
    return JvmNativeFile(handle)
}

private class JvmNativeFile(private var handle: Long) : NativeFile {
    private fun h(): Long {
        check(handle != 0L) { "File is closed" }
        return handle
    }

    private fun ByteArray.text() = decodeToString()
    private fun String.bytes() = encodeToByteArray()

    override fun audioProperties(): AudioProperties? =
        Jni.audioProps(h())?.let { AudioProperties(it[0], it[1], it[2], it[3]) }

    override fun readProperties(): Map<String, List<String>> {
        val flat = Jni.properties(h())
        val out = LinkedHashMap<String, List<String>>()
        var i = 0
        while (i < flat.size) {
            val key = flat[i].text()
            val n = flat[i + 1].text().toInt()
            out[key] = List(n) { flat[i + 2 + it].text() }
            i += 2 + n
        }
        return out
    }

    override fun writeProperties(properties: Map<String, List<String>>): List<String> {
        val flat = ArrayList<ByteArray>()
        for ((key, values) in properties) {
            flat += key.bytes()
            flat += values.size.toString().bytes()
            values.forEach { flat += it.bytes() }
        }
        val rejected = Jni.setProperties(h(), flat.toTypedArray())
            ?: throw TagLibException("setProperties failed")
        return rejected.map { it.text() }
    }

    override fun readPictures(): List<Picture> = List(Jni.pictureCount(h())) { i ->
        Picture(
            data = Jni.pictureData(h(), i),
            mimeType = Jni.pictureString(h(), i, 0).text(),
            description = Jni.pictureString(h(), i, 1).text(),
            type = Jni.pictureString(h(), i, 2).text(),
        )
    }

    override fun writePictures(pictures: List<Picture>) {
        val code = Jni.setPictures(
            h(),
            pictures.map { it.data }.toTypedArray(),
            pictures.map { it.mimeType.bytes() }.toTypedArray(),
            pictures.map { it.description.bytes() }.toTypedArray(),
            pictures.map { it.type.bytes() }.toTypedArray(),
        )
        if (code != ErrorCode.OK) throwFor(code, "write pictures")
    }

    override fun save() {
        val code = Jni.save(h())
        if (code != ErrorCode.OK) throwFor(code, "save")
    }

    override fun bytes(): ByteArray? = Jni.bytes(h())

    override fun close() {
        if (handle != 0L) {
            Jni.close(handle)
            handle = 0L
        }
    }
}
