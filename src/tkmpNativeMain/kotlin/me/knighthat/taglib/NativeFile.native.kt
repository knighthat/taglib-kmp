@file:OptIn(ExperimentalForeignApi::class)

package me.knighthat.taglib

import cnames.structs.tkmp_file
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import me.knighthat.taglib.cinterop.tkmp_audio_props
import me.knighthat.taglib.cinterop.tkmp_audio_properties
import me.knighthat.taglib.cinterop.tkmp_bytes
import me.knighthat.taglib.cinterop.tkmp_close
import me.knighthat.taglib.cinterop.tkmp_open_bytes
import me.knighthat.taglib.cinterop.tkmp_open_fd
import me.knighthat.taglib.cinterop.tkmp_open_path
import me.knighthat.taglib.cinterop.tkmp_picture_count
import me.knighthat.taglib.cinterop.tkmp_picture_data
import me.knighthat.taglib.cinterop.tkmp_picture_description
import me.knighthat.taglib.cinterop.tkmp_picture_mime
import me.knighthat.taglib.cinterop.tkmp_picture_set_all
import me.knighthat.taglib.cinterop.tkmp_picture_type
import me.knighthat.taglib.cinterop.tkmp_prop_key
import me.knighthat.taglib.cinterop.tkmp_prop_key_count
import me.knighthat.taglib.cinterop.tkmp_prop_rejected
import me.knighthat.taglib.cinterop.tkmp_prop_set_all
import me.knighthat.taglib.cinterop.tkmp_prop_value
import me.knighthat.taglib.cinterop.tkmp_prop_value_count
import me.knighthat.taglib.cinterop.tkmp_save
import platform.posix.memcpy

internal actual val nativeSupported: Boolean = true

internal actual fun openNativeFile(
    source: AudioSource,
    readOnly: Boolean,
    readStyle: ReadStyle,
): NativeFile = memScoped {
    val err = alloc<IntVar>()
    val ro = if (readOnly) 1 else 0
    val style = readStyle.ordinal
    val handle = when (source) {
        is AudioSource.Path -> tkmp_open_path(source.path, ro, style, err.ptr)
        is AudioSource.FileDescriptor -> tkmp_open_fd(source.fd, ro, style, err.ptr)
        is AudioSource.Bytes ->
            if (source.data.isEmpty()) {
                tkmp_open_bytes(null, 0u, source.fileName, style, err.ptr)
            } else {
                source.data.usePinned {
                    tkmp_open_bytes(
                        it.addressOf(0).reinterpret(), source.data.size.convert(), source.fileName, style, err.ptr,
                    )
                }
            }
    }
    if (handle == null) throwFor(err.value, source.describe())
    NativeBackedFile(handle)
}

private class NativeBackedFile(private var handle: CPointer<tkmp_file>?) : NativeFile {
    private fun h(): CPointer<tkmp_file> = checkNotNull(handle) { "File is closed" }

    override fun audioProperties(): AudioProperties? = memScoped {
        val p = alloc<tkmp_audio_properties>()
        if (tkmp_audio_props(h(), p.ptr) != ErrorCode.OK) return null
        AudioProperties(p.length_ms, p.bitrate_kbps, p.sample_rate, p.channels)
    }

    override fun readProperties(): Map<String, List<String>> {
        val f = h()
        val out = LinkedHashMap<String, List<String>>()
        for (k in 0 until tkmp_prop_key_count(f).toInt()) {
            val key = tkmp_prop_key(f, k.convert())!!.toKString()
            val n = tkmp_prop_value_count(f, k.convert()).toInt()
            out[key] = List(n) { tkmp_prop_value(f, k.convert(), it.convert())!!.toKString() }
        }
        return out
    }

    override fun writeProperties(properties: Map<String, List<String>>): List<String> = memScoped {
        val n = properties.size
        val keys = allocArray<CPointerVar<ByteVar>>(n)
        val counts = allocArray<ULongVar>(n)
        val total = properties.values.sumOf { it.size }
        val values = allocArray<CPointerVar<ByteVar>>(total)
        var v = 0
        properties.entries.forEachIndexed { i, (key, list) ->
            keys[i] = key.cstr.getPointer(this)
            counts[i] = list.size.convert()
            list.forEach { values[v++] = it.cstr.getPointer(this) }
        }
        val f = h()
        val rejected = tkmp_prop_set_all(f, n.convert(), keys, counts, values)
        if (rejected < 0) throwFor(-rejected, "write properties")
        List(rejected) { tkmp_prop_rejected(f, it.convert())!!.toKString() }
    }

    override fun readPictures(): List<Picture> = memScoped {
        val f = h()
        val len = alloc<ULongVar>()
        List(tkmp_picture_count(f).toInt()) { i ->
            val p = tkmp_picture_data(f, i.convert(), len.ptr)
            Picture(
                data = p?.reinterpret<ByteVar>()?.readBytes(len.value.toInt()) ?: ByteArray(0),
                mimeType = tkmp_picture_mime(f, i.convert())!!.toKString(),
                description = tkmp_picture_description(f, i.convert())!!.toKString(),
                type = tkmp_picture_type(f, i.convert())!!.toKString(),
            )
        }
    }

    override fun writePictures(pictures: List<Picture>) = memScoped {
        val n = pictures.size
        val data = allocArray<CPointerVar<UByteVar>>(n)
        val lens = allocArray<ULongVar>(n)
        val mimes = allocArray<CPointerVar<ByteVar>>(n)
        val descs = allocArray<CPointerVar<ByteVar>>(n)
        val types = allocArray<CPointerVar<ByteVar>>(n)
        pictures.forEachIndexed { i, p ->
            val buf = allocArray<UByteVar>(maxOf(p.data.size, 1))
            if (p.data.isNotEmpty()) {
                p.data.usePinned { memcpy(buf, it.addressOf(0), p.data.size.convert()) }
            }
            data[i] = buf
            lens[i] = p.data.size.convert()
            mimes[i] = p.mimeType.cstr.getPointer(this)
            descs[i] = p.description.cstr.getPointer(this)
            types[i] = p.type.cstr.getPointer(this)
        }
        val code = tkmp_picture_set_all(h(), n.convert(), data, lens, mimes, descs, types)
        if (code != ErrorCode.OK) throwFor(code, "write pictures")
    }

    override fun save() {
        val code = tkmp_save(h())
        if (code != ErrorCode.OK) throwFor(code, "save")
    }

    override fun bytes(): ByteArray? = memScoped {
        val len = alloc<ULongVar>()
        val p = tkmp_bytes(h(), len.ptr) ?: return null
        p.reinterpret<ByteVar>().readBytes(len.value.toInt())
    }

    override fun close() {
        handle?.let { tkmp_close(it) }
        handle = null
    }
}
