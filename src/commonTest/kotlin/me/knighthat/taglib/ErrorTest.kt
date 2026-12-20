package me.knighthat.taglib

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ErrorTest {
    private val flac = "native/tests/data/no-tags.flac"

    private fun <T> withTemp(name: String, data: ByteArray, block: (String) -> T): T {
        val path = writeTempFile(name, data)
        try {
            return block(path)
        } finally {
            deleteFile(path)
        }
    }

    @Test
    fun missingFileIsNotFound() {
        if (!TagLib.isSupported || !pathsSupported) return
        val e = assertFailsWith<FileNotFoundException> { AudioFile.open("/nonexistent/dir/song.mp3") }
        assertTrue("/nonexistent/dir/song.mp3" in e.message.orEmpty(), e.message)
    }

    @Test
    fun directoryIsAnIllegalArgument() {
        if (!TagLib.isSupported || !pathsSupported) return
        assertFailsWith<IllegalArgumentException> { AudioFile.open(directoryPath()) }
    }

    @Test
    fun writeAccessIsCheckedBeforeOpening() {
        if (!TagLib.isSupported || !pathsSupported || isRoot) return
        withTemp("a.flac", readFile(flac)) { path ->
            makeReadOnly(path)
            assertFailsWith<FileAccessDeniedException> { AudioFile.open(path) }
            AudioFile.open(path, readOnly = true).use { assertTrue(it.properties != null) }
        }
    }

    @Test
    fun unreadableContentWithSupportedExtensionIsCorrupted() {
        if (!TagLib.isSupported) return
        if (pathsSupported) {
            withTemp("song.ogg", ByteArray(64) { 7 }) {
                assertFailsWith<CorruptedFileException> { AudioFile.open(it) }
            }
            withTemp("track.flac", ByteArray(0)) {
                assertFailsWith<CorruptedFileException> { AudioFile.open(it) }
            }
        }
        assertFailsWith<CorruptedFileException> {
            AudioFile.open(AudioSource.Bytes(ByteArray(64) { 7 }, "song.flac"))
        }
    }

    @Test
    fun unrecognisedContentWithoutSupportedExtensionIsUnsupported() {
        if (!TagLib.isSupported) return
        if (pathsSupported) {
            withTemp("notes.txt", "hello".encodeToByteArray()) {
                assertFailsWith<UnsupportedFormatException> { AudioFile.open(it) }
            }
            withTemp("empty.bin", ByteArray(0)) {
                assertFailsWith<UnsupportedFormatException> { AudioFile.open(it) }
            }
        }
        assertFailsWith<UnsupportedFormatException> { AudioFile.open(AudioSource.Bytes(ByteArray(64) { 7 })) }
    }

    @Test
    fun fileProblemsShareOneParent() {
        if (!TagLib.isSupported) return
        if (pathsSupported) assertFailsWith<TagLibIOException> { AudioFile.open("/nonexistent/song.mp3") }
        assertFailsWith<TagLibIOException> { AudioFile.open(AudioSource.Bytes(ByteArray(64) { 7 })) }
    }

    @Test
    fun savingAReadOnlyFileIsAnIllegalState() {
        if (!TagLib.isSupported) return
        AudioFile.open(AudioSource.Bytes(readFile(flac), "a.flac"), readOnly = true).use {
            assertFailsWith<IllegalStateException> { it.save() }
        }
    }
}
