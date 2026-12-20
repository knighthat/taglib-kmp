package me.knighthat.taglib

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * ID3v2 frames may be zlib-compressed; reading them needs the vendored zlib.
 *
 * `compressed_id3_frame.mp3` is only read, not edited: its ID3v2 header declares a tag larger
 * than the file (5112 bytes in a 4088-byte file). Saving it makes TagLib's
 * `ByteVectorStream::insert` pass a negative length to `memmove`, which only works by luck
 * with glibc and crashes elsewhere (Wine's msvcrt).
 */
class CompressedFrameTest {
    private val dir = "native/tests/data/"

    private fun check(name: String, size: Int, edit: Boolean) {
        if (!TagLib.isSupported) return
        val bytes = readFile(dir + name)

        AudioFile.open(AudioSource.Bytes(bytes, name), readOnly = true).use { file ->
            val picture = assertNotNull(file.pictures.singleOrNull(), "$name: compressed picture")
            assertEquals(size, picture.data.size)
            assertTrue(picture.mimeType.startsWith("image/"), "mime type: ${picture.mimeType}")
        }

        if (!edit) return

        if (!savesBrokenLengthFrame && name.endsWith("_invalid.mp3")) {
            // WebAssembly traps on the negative memmove instead of getting lucky: it must surface
            // as a TagLibException, not a raw runtime error.
            assertFailsWith<TagLibException> { AudioFile.editBytes(bytes, name) { title = "Edited" } }
            return
        }

        // Editing another tag must not drop the compressed frame.
        val edited = AudioFile.editBytes(bytes, name) { title = "Edited" }
        AudioFile.open(AudioSource.Bytes(edited, name), readOnly = true).use { file ->
            assertEquals("Edited", file.title)
            assertEquals(size, assertNotNull(file.pictures.singleOrNull(), "$name: picture after edit").data.size)
        }
    }

    @Test
    fun compressedFrameIsRead() = check("compressed_id3_frame.mp3", 86414, edit = false)

    @Test
    fun compressedFrameWithBrokenLengthIsRead() = check("compressed_id3_frame_invalid.mp3", 142, edit = true)
}
