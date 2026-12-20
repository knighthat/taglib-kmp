package me.knighthat.taglib

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class RoundTripTest {
    /** A silent 1-second, 16-bit, mono, 44.1 kHz WAV. */
    private fun wav(): ByteArray {
        val dataSize = 44100 * 2
        val out = ArrayList<Byte>()
        fun str(s: String) = s.forEach { out += it.code.toByte() }
        fun u32(v: Int) { for (i in 0..3) out += (v shr (8 * i)).toByte() }
        fun u16(v: Int) { for (i in 0..1) out += (v shr (8 * i)).toByte() }
        str("RIFF"); u32(36 + dataSize); str("WAVE")
        str("fmt "); u32(16); u16(1); u16(1); u32(44100); u32(44100 * 2); u16(2); u16(16)
        str("data"); u32(dataSize)
        repeat(dataSize) { out += 0 }
        return out.toByteArray()
    }

    @Test
    fun tagsAndPictureRoundTrip() {
        if (!TagLib.isSupported) return
        val cover = ByteArray(64) { it.toByte() }
        val edited = AudioFile.editBytes(wav()) {
            title = "Héllo ✓ 𝄞"
            tags[TagKeys.ARTIST] = listOf("One", "Two")
            pictures += Picture(cover, "image/jpeg", "front")
        }

        AudioFile.open(AudioSource.Bytes(edited), readOnly = true).use { file ->
            assertEquals("Héllo ✓ 𝄞", file.title)
            assertEquals(listOf("One", "Two"), file.tags[TagKeys.ARTIST])
            val picture = file.pictures.single()
            assertContentEquals(cover, picture.data)
            assertEquals("image/jpeg", picture.mimeType)
            val props = assertNotNull(file.properties)
            assertEquals(1000, props.lengthMillis)
            assertEquals(44100, props.sampleRate)
            assertEquals(1, props.channels)
        }
    }

    @Test
    fun garbageIsRejected() {
        if (!TagLib.isSupported) return
        assertFailsWith<TagLibException> {
            AudioFile.open(AudioSource.Bytes(ByteArray(100) { 7 }))
        }
    }
}
