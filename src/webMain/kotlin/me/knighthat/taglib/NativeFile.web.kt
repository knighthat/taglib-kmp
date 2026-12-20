package me.knighthat.taglib

internal actual val nativeSupported: Boolean = true

internal actual fun openNativeFile(
    source: AudioSource,
    readOnly: Boolean,
    readStyle: ReadStyle,
): NativeFile {
    val bytes = when (source) {
        is AudioSource.Bytes -> source
        is AudioSource.Path -> throw UnsupportedOperationException(
            "File paths are not available on JS and Wasm: read the file yourself and pass AudioSource.Bytes",
        )
        is AudioSource.FileDescriptor -> throw UnsupportedOperationException(
            "File descriptors are not available on JS and Wasm: use AudioSource.Bytes",
        )
    }
    Wasm.ensureLoaded()
    Arena().use { arena ->
        val err = arena.alloc(4)
        val data = arena.bytes(bytes.data)
        val name = bytes.fileName?.let { arena.string(it) } ?: 0
        val handle = Wasm.call("tkmp_open_bytes", data, bytes.data.size, name, readStyle.ordinal, err)
        if (handle == 0) throwFor(Wasm.readInt(err), source.describe())
        return WasmFile(handle)
    }
}

private class WasmFile(private var handle: Int) : NativeFile {
    private fun h(): Int {
        check(handle != 0) { "File is closed" }
        return handle
    }

    override fun audioProperties(): AudioProperties? = Arena().use { arena ->
        val out = arena.alloc(16)
        if (Wasm.call("tkmp_audio_props", h(), out) != ErrorCode.OK) return null
        AudioProperties(
            Wasm.readInt(out), Wasm.readInt(out + 4), Wasm.readInt(out + 8), Wasm.readInt(out + 12),
        )
    }

    override fun readProperties(): Map<String, List<String>> {
        val f = h()
        val out = LinkedHashMap<String, List<String>>()
        for (k in 0 until Wasm.call("tkmp_prop_key_count", f)) {
            val key = Wasm.readString(Wasm.call("tkmp_prop_key", f, k))
            val n = Wasm.call("tkmp_prop_value_count", f, k)
            out[key] = List(n) { Wasm.readString(Wasm.call("tkmp_prop_value", f, k, it)) }
        }
        return out
    }

    override fun writeProperties(properties: Map<String, List<String>>): List<String> = Arena().use { arena ->
        val keys = IntArray(properties.size)
        val counts = IntArray(properties.size)
        val values = ArrayList<Int>()
        properties.entries.forEachIndexed { i, (key, list) ->
            keys[i] = arena.string(key)
            counts[i] = list.size
            list.forEach { values += arena.string(it) }
        }
        val f = h()
        val rejected = Wasm.call(
            "tkmp_prop_set_all", f, properties.size,
            arena.ints(keys), arena.ints(counts), arena.ints(values.toIntArray()),
        )
        if (rejected < 0) throwFor(-rejected, "write properties")
        List(rejected) { Wasm.readString(Wasm.call("tkmp_prop_rejected", f, it)) }
    }

    override fun readPictures(): List<Picture> = Arena().use { arena ->
        val f = h()
        val len = arena.alloc(4)
        List(Wasm.call("tkmp_picture_count", f)) { i ->
            val data = Wasm.call("tkmp_picture_data", f, i, len)
            Picture(
                data = if (data == 0) ByteArray(0) else Wasm.read(data, Wasm.readInt(len)),
                mimeType = Wasm.readString(Wasm.call("tkmp_picture_mime", f, i)),
                description = Wasm.readString(Wasm.call("tkmp_picture_description", f, i)),
                type = Wasm.readString(Wasm.call("tkmp_picture_type", f, i)),
            )
        }
    }

    override fun writePictures(pictures: List<Picture>) {
        Arena().use { arena ->
            val data = IntArray(pictures.size) { arena.bytes(pictures[it].data) }
            val lens = IntArray(pictures.size) { pictures[it].data.size }
            val mimes = IntArray(pictures.size) { arena.string(pictures[it].mimeType) }
            val descs = IntArray(pictures.size) { arena.string(pictures[it].description) }
            val types = IntArray(pictures.size) { arena.string(pictures[it].type) }
            val code = Wasm.call(
                "tkmp_picture_set_all", h(), pictures.size,
                arena.ints(data), arena.ints(lens), arena.ints(mimes), arena.ints(descs), arena.ints(types),
            )
            if (code != ErrorCode.OK) throwFor(code, "write pictures")
        }
    }

    override fun save() {
        val code = Wasm.call("tkmp_save", h())
        if (code != ErrorCode.OK) throwFor(code, "save")
    }

    override fun bytes(): ByteArray? = Arena().use { arena ->
        val len = arena.alloc(4)
        val p = Wasm.call("tkmp_bytes", h(), len)
        if (p == 0) null else Wasm.read(p, Wasm.readInt(len))
    }

    override fun close() {
        if (handle != 0) Wasm.call("tkmp_close", handle)
        handle = 0
    }
}
