package me.knighthat.taglib

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Runs every format TagLib ships a fixture for through read, edit, save and re-read.
 * Fixtures come from TagLib's own test data (the `native` submodule).
 */
class FormatTest {
    private class Fixture(
        val file: String,
        val pictures: Boolean = true,
        val multiValue: Boolean = true,
        val properties: Boolean = true,
        /** Only a title can be stored (tracker modules). */
        val titleOnly: Boolean = false,
        /** Can the format store non-Latin-1 text? (Tracker modules cannot.) */
        val unicode: Boolean = true,
        /** Can TagLib write this format? */
        val writable: Boolean = true,
        /** Does the format store a picture's MIME type? (APE-style items do not.) */
        val mimeType: Boolean = true,
        /** Matroska derives the bitrate from the file size, so tags change it. */
        val stableBitrate: Boolean = true,
    )

    private val dir = "native/tests/data/"

    private val fixtures = listOf(
        // MPEG / ID3
        Fixture("xing.mp3"), Fixture("lame_cbr.mp3"), Fixture("itunes10.mp3"),
        // FLAC / Ogg
        Fixture("no-tags.flac"), Fixture("sinewave.flac"), Fixture("empty.ogg"), Fixture("empty_flac.oga"),
        Fixture("correctness_gain_silent_output.opus"), Fixture("empty.spx"),
        // MP4
        Fixture("has-tags.m4a"), Fixture("no-tags.m4a"), Fixture("empty_alac.m4a"), Fixture("no-tags.3g2"),
        // RIFF / AIFF
        Fixture("empty.wav"), Fixture("empty.aiff"), Fixture("noise.aif"),
        // APE family
        Fixture("mac-399.ape", mimeType = false), Fixture("click.wv", mimeType = false),
        Fixture("tagged.wv", mimeType = false), Fixture("click.mpc", mimeType = false),
        Fixture("sv8_header.mpc", mimeType = false), Fixture("empty.tta"),
        // ASF stores a single artist string; DSD
        Fixture("silence-1.wma", multiValue = false), Fixture("lossless.wma", multiValue = false),
        Fixture("empty10ms.dsf"), Fixture("empty10ms.dff"),
        // Matroska
        Fixture("no-tags.mka", stableBitrate = false), Fixture("no-tags.webm", stableBitrate = false),
        Fixture("optimized.mkv", stableBitrate = false),
        // Shorten is read-only in TagLib; tracker modules have a few fixed fields
        Fixture("2sec-silence.shn", pictures = false, multiValue = false, writable = false),
        Fixture("test.mod", pictures = false, multiValue = false, properties = false, unicode = false, titleOnly = true),
        Fixture("test.s3m", pictures = false, multiValue = false, properties = false, unicode = false, titleOnly = true),
        Fixture("test.xm", pictures = false, multiValue = false, properties = false, unicode = false, titleOnly = true),
        Fixture("test.it", pictures = false, multiValue = false, properties = false, unicode = false, titleOnly = true),
    )

    private val cover = ByteArray(300) { (it * 7).toByte() }
    private val artists = listOf("Ünïcode Artist", "Second 𝄞")

    private fun forEachFixture(body: (Fixture, ByteArray) -> Unit) {
        if (!TagLib.isSupported) return
        val failures = mutableListOf<String>()
        for (f in fixtures) {
            try {
                body(f, readFile(dir + f.file))
            } catch (e: Throwable) {
                failures += "${f.file}: ${e::class.simpleName}: ${e.message}"
            }
        }
        assertTrue(failures.isEmpty(), "${failures.size}/${fixtures.size} failed:\n" + failures.joinToString("\n"))
    }

    private fun titleFor(f: Fixture) = if (f.unicode) "Title ✓ 𝄞" else "Title"

    private fun AudioFile.applyEdit(f: Fixture) {
        title = titleFor(f)
        if (f.titleOnly) return
        album = "Album"
        tags[TagKeys.ARTIST] = if (f.multiValue) artists else artists.take(1)
        if (f.pictures) {
            pictures.clear() // some fixtures already carry a picture
            pictures += Picture(cover, "image/png", "cover")
        }
    }

    private fun AudioFile.verifyEdit(f: Fixture) {
        assertEquals(titleFor(f), title, "title")
        if (f.titleOnly) return
        assertEquals("Album", album, "album")
        val wantArtists = if (f.multiValue) artists else artists.take(1)
        assertEquals(wantArtists, tags[TagKeys.ARTIST], "artist")
        if (f.pictures) {
            val p = assertNotNull(pictures.firstOrNull(), "picture")
            assertContentEquals(cover, p.data, "picture data")
            if (f.mimeType) assertEquals("image/png", p.mimeType, "picture mime type")
            assertEquals(1, pictures.size, "picture count")
        }
    }

    @Test
    fun readAll() = forEachFixture { f, bytes ->
        AudioFile.open(AudioSource.Bytes(bytes, f.file), readOnly = true).use { file ->
            if (f.properties) {
                val p = assertNotNull(file.properties, "audio properties")
                assertTrue(p.sampleRate > 0 || p.channels > 0 || p.lengthMillis > 0, "empty properties: $p")
            }
        }
    }

    @Test
    fun editBytesAll() = forEachFixture { f, bytes ->
        val original = bytes.copyOf()
        val before = AudioFile.open(AudioSource.Bytes(bytes, f.file), readOnly = true).use { it.properties }
        if (!f.writable) {
            assertFailsWith<TagLibException>("save should fail") {
                AudioFile.editBytes(bytes, f.file) { applyEdit(f) }
            }
            return@forEachFixture
        }
        val edited = AudioFile.editBytes(bytes, f.file) { applyEdit(f) }
        assertContentEquals(original, bytes, "source array was modified")
        AudioFile.open(AudioSource.Bytes(edited, f.file), readOnly = true).use { file ->
            file.verifyEdit(f)
            val after = file.properties
            assertEquals(
                if (f.stableBitrate) before else before?.copy(bitrate = 0),
                if (f.stableBitrate) after else after?.copy(bitrate = 0),
                "audio properties changed by the edit",
            )
        }
    }

    @Test
    fun editPathAll() = forEachFixture { f, bytes ->
        if (!f.writable || !pathsSupported) return@forEachFixture
        val path = writeTempFile(f.file, bytes)
        try {
            AudioFile.open(path).use { file ->
                file.applyEdit(f)
                file.save()
            }
            AudioFile.open(AudioSource.Bytes(readFile(path), f.file), readOnly = true).use { it.verifyEdit(f) }
        } finally {
            deleteFile(path)
        }
    }

    @Test
    fun editFileDescriptorAll() {
        if (!TagLib.isSupported || !fdSupported) return
        forEachFixture { f, bytes ->
            // A descriptor carries no file name, so extension-only formats cannot be detected.
            if (!f.writable || f.titleOnly) return@forEachFixture
            val path = writeTempFile(f.file, bytes)
            try {
                withFd(path) { fd ->
                    AudioFile.open(AudioSource.FileDescriptor(fd)).use { file ->
                        file.applyEdit(f)
                        file.save()
                    }
                }
                AudioFile.open(AudioSource.Bytes(readFile(path), f.file), readOnly = true).use { it.verifyEdit(f) }
            } finally {
                deleteFile(path)
            }
        }
    }

    @Test
    fun unsupportedKeysAreReported() {
        if (!TagLib.isSupported) return
        val name = "test.mod"
        AudioFile.open(AudioSource.Bytes(readFile(dir + name), name)).use { file ->
            file.album = "Album"
            val rejected = file.save()
            assertTrue("ALBUM" in rejected, "rejected keys: $rejected")
        }
    }
}
