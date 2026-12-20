package me.knighthat.taglib

import kotlin.io.encoding.Base64

// Tests run on Node. Fixtures are found by walking up from the working directory (which is
// somewhere under build/) to the project root.
private fun jsReadFixture(path: String): String = js(
    """(function () {
    var fs = process.getBuiltinModule('fs'), p = process.getBuiltinModule('path');
    for (var dir = process.cwd(), i = 0; i < 10; i++, dir = p.dirname(dir)) {
        var file = p.join(dir, path);
        if (fs.existsSync(file)) return fs.readFileSync(file).toString('base64');
    }
    throw new Error('fixture not found: ' + path);
})()""",
)

internal actual fun readFile(path: String): ByteArray = Base64.decode(jsReadFixture(path))

internal actual fun writeTempFile(name: String, data: ByteArray): String = throw UnsupportedOperationException()
internal actual fun deleteFile(path: String): Unit = throw UnsupportedOperationException()
internal actual val fdSupported: Boolean = false
internal actual fun <T> withFd(path: String, block: (Int) -> T): T = throw UnsupportedOperationException()
internal actual fun makeReadOnly(path: String): Unit = throw UnsupportedOperationException()
internal actual val isRoot: Boolean = false
internal actual fun directoryPath(): String = "src"
internal actual val pathsSupported: Boolean = false
internal actual val savesBrokenLengthFrame: Boolean = false
