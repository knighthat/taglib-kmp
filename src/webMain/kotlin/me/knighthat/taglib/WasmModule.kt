package me.knighthat.taglib

import kotlin.io.encoding.Base64

// The shared JS/Wasm glue over tkmp.wasm. Everything that touches JS is a one-expression
// `js("...")` function (the one form both Kotlin/JS and Kotlin/Wasm accept). Bulk data moves as
// base64 text, which is far cheaper than a JS call per byte. The module instance lives on
// `globalThis.__tkmp` so these functions stay free of JS object types.

private fun jsInstantiate(base64: String): String = js(
    """(function () {
    try {
        var bin = atob(base64), bytes = new Uint8Array(bin.length);
        for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
        var module = new WebAssembly.Module(bytes), exp = {}, imports = {};
        // The module needs WASI for libc start-up and random numbers only (never files or the
        // clock): answer "no environment, no preopened directories" and refuse the rest.
        WebAssembly.Module.imports(module).forEach(function (d) {
            (imports[d.module] = imports[d.module] || {})[d.name] = function () { return 52; };
        });
        var wasi = imports.wasi_snapshot_preview1;
        wasi.environ_sizes_get = function (count, size) {
            var v = new DataView(exp.memory.buffer);
            v.setUint32(count, 0, true); v.setUint32(size, 0, true); return 0;
        };
        wasi.environ_get = function () { return 0; };
        wasi.fd_prestat_get = function () { return 8; };
        // Matroska attachment ids come from std::random_device.
        wasi.random_get = function (buf, size) {
            globalThis.crypto.getRandomValues(new Uint8Array(exp.memory.buffer, buf, size));
            return 0;
        };
        wasi.proc_exit = function (code) { throw new Error('tkmp.wasm exited with ' + code); };
        exp = new WebAssembly.Instance(module, imports).exports;
        exp._initialize();
        globalThis.__tkmp = exp;
        return '';
    } catch (e) { return String(e); }
})()""",
)

private fun jsMalloc(size: Int): Int = js("globalThis.__tkmp.malloc(size)")
private fun jsFree(ptr: Int): Unit = js("globalThis.__tkmp.free(ptr)")
private fun jsGetI32(ptr: Int): Int = js("new DataView(globalThis.__tkmp.memory.buffer).getInt32(ptr, true)")
private fun jsSetI32(ptr: Int, value: Int): Unit =
    js("new DataView(globalThis.__tkmp.memory.buffer).setInt32(ptr, value, true)")

private fun jsPut(ptr: Int, base64: String): Unit = js(
    """(function () {
    var bin = atob(base64), view = new Uint8Array(globalThis.__tkmp.memory.buffer, ptr, bin.length);
    for (var i = 0; i < bin.length; i++) view[i] = bin.charCodeAt(i);
})()""",
)

private fun jsGet(ptr: Int, size: Int): String = js(
    """(function () {
    var view = new Uint8Array(globalThis.__tkmp.memory.buffer, ptr, size), text = '';
    for (var i = 0; i < size; i += 8192) {
        text += String.fromCharCode.apply(null, view.subarray(i, Math.min(size, i + 8192)));
    }
    return btoa(text);
})()""",
)

private fun jsStrlen(ptr: Int): Int = js(
    "(function () { var v = new Uint8Array(globalThis.__tkmp.memory.buffer, ptr), n = 0; while (v[n]) n++; return n; })()",
)

// A trap is caught here, in JS: Kotlin/Wasm does not reliably catch a JS error that crosses back.
private fun jsCall(name: String, a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int): Int = js(
    """(function () {
    globalThis.__tkmpTrap = '';
    try { return globalThis.__tkmp[name](a, b, c, d, e, f, g); }
    catch (error) { globalThis.__tkmpTrap = String(error); return 0; }
})()""",
)

private fun jsTrap(): String = js("globalThis.__tkmpTrap")

/** A handle to the instantiated module; `size_t` and pointers are 32-bit (wasm32). */
internal object Wasm {
    private var ready = false

    fun ensureLoaded() {
        if (ready) return
        val error = jsInstantiate(TKMP_WASM_BASE64.joinToString(""))
        if (error.isNotEmpty()) throw UnsupportedOperationException("Could not load tkmp.wasm: $error")
        ready = true
    }

    fun call(name: String, a: Int = 0, b: Int = 0, c: Int = 0, d: Int = 0, e: Int = 0, f: Int = 0, g: Int = 0): Int =
        jsCall(name, a, b, c, d, e, f, g).also {
            // A trap (out-of-bounds access inside TagLib, e.g. on a malformed file) is a JS error.
            val trap = jsTrap()
            if (trap.isNotEmpty()) throw TagLibException("tkmp.wasm trapped in $name: $trap")
        }

    fun malloc(size: Int): Int = jsMalloc(maxOf(size, 1))
    fun free(ptr: Int) = jsFree(ptr)
    fun readInt(ptr: Int): Int = jsGetI32(ptr)
    fun writeInt(ptr: Int, value: Int) = jsSetI32(ptr, value)

    fun write(ptr: Int, data: ByteArray) {
        if (data.isNotEmpty()) jsPut(ptr, Base64.encode(data))
    }

    fun read(ptr: Int, size: Int): ByteArray = if (size <= 0) ByteArray(0) else Base64.decode(jsGet(ptr, size))

    fun readString(ptr: Int): String {
        if (ptr == 0) return ""
        return read(ptr, jsStrlen(ptr)).decodeToString()
    }
}

/** Wasm heap blocks that live for one call. */
internal class Arena : AutoCloseable {
    private val blocks = ArrayList<Int>()

    fun alloc(size: Int): Int = Wasm.malloc(size).also { blocks += it }

    fun bytes(data: ByteArray): Int = alloc(data.size).also { Wasm.write(it, data) }

    /** NUL-terminated UTF-8. */
    fun string(text: String): Int = bytes(text.encodeToByteArray() + 0)

    /** An array of 32-bit words (pointers or `size_t`). */
    fun ints(values: IntArray): Int {
        val ptr = alloc(values.size * 4)
        values.forEachIndexed { i, v -> Wasm.writeInt(ptr + i * 4, v) }
        return ptr
    }

    override fun close() = blocks.forEach(Wasm::free)
}
