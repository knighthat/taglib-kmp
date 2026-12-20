package me.knighthat.taglib

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** ID3v2 frames may be zlib-compressed; reading them needs the vendored zlib. */
class CompressedFrameTest {
    private val dir = "native/tests/data/"

    private fun check(name: String, size: Int) {
        if (!TagLib.isSupported) return
        val bytes = readFile(dir + name)

        AudioFile.open(AudioSource.Bytes(bytes, name), readOnly = true).use { file ->
            val picture = assertNotNull(file.pictures.singleOrNull(), "$name: compressed picture")
            assertEquals(size, picture.data.size)
            assertTrue(picture.mimeType.startsWith("image/"), "mime type: ${picture.mimeType}")
        }

        // Editing another tag must not drop the compressed frame.
        val edited = AudioFile.editBytes(bytes, name) { title = "Edited" }
        AudioFile.open(AudioSource.Bytes(edited, name), readOnly = true).use { file ->
            assertEquals("Edited", file.title)
            assertEquals(size, assertNotNull(file.pictures.singleOrNull(), "$name: picture after edit").data.size)
        }
    }

    @Test
    fun compressedFrameIsRead() = check("compressed_id3_frame.mp3", 86414)

    @Test
    fun compressedFrameWithBrokenLengthIsRead() = check("compressed_id3_frame_invalid.mp3", 142)
}
