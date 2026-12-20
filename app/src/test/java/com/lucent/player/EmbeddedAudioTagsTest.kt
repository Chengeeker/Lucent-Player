package com.lucent.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class EmbeddedAudioTagsTest {
    private val front = byteArrayOf(-1, -40, -1, -31, 1, 2, 3, 4, 5, 6)
    private val back = byteArrayOf(-1, -40, -1, -31, 7, 8, 9, 10, 11, 12)
    private val url = "https://example.invalid/artwork.png".toByteArray()

    private fun be(n: Int) = ByteBuffer.allocate(4).putInt(n).array()
    private fun le(n: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()
    private fun sync(n: Int) = byteArrayOf((n ushr 21).toByte(), ((n ushr 14) and 127).toByte(),
        ((n ushr 7) and 127).toByte(), (n and 127).toByte())
    private fun frame(name: String, value: ByteArray) =
        name.toByteArray() + be(value.size) + byteArrayOf(0, 0) + value
    private fun id3(content: ByteArray) =
        "ID3".toByteArray() + byteArrayOf(3, 0, 0) + sync(content.size) + content
    private fun photo(bytes: ByteArray, type: Int, mime: String = "image/jpeg") =
        frame("APIC", byteArrayOf(3) + mime.toByteArray() + byteArrayOf(0, type.toByte(), 0) + bytes)
    private fun block(type: Int, content: ByteArray) = byteArrayOf(type.toByte()) +
        be(content.size).copyOfRange(1, 4) + content
    private fun flacPhoto(bytes: ByteArray, type: Int, mime: String = "image/jpeg") =
        block(6, be(type) + be(mime.length) + mime.toByteArray() + be(0) +
            be(Int.MAX_VALUE) + be(Int.MAX_VALUE) + be(24) + be(0) + be(bytes.size) + bytes)
    private fun chunk(name: String, body: ByteArray) =
        name.toByteArray() + le(body.size) + body + ByteArray(body.size and 1)
    private fun wave(body: ByteArray) = chunk("RIFF", "WAVE".toByteArray() + body)

    @Test fun apicUsesFirstFrontIgnoringReferencesBeforeAndAfterIt() {
        val tag = id3(photo(url, 3, "-->") + photo(back, 4) + photo(front, 3) +
            photo(back, 3) + photo(url, 3, "-->"))
        assertArrayEquals(front, parseEmbeddedMusicTags(tag).cover)
        assertArrayEquals(back, parseEmbeddedMusicTags(id3(photo(back, 4) + photo(url, 3, "-->"))).cover)
        assertNull(parseEmbeddedMusicTags(id3(photo(url, 3))).cover)
    }

    @Test fun id3PrefixKeepsMissingFieldsButNativeFlacArtAndCreditsPrevail() {
        val prefix = id3(frame("TALB", byteArrayOf(3) + "唱片".toByteArray()) + photo(back, 4))
        val fields = listOf("TITLE=山水", "ARTIST=甲", "ARTIST=乙", "ARTIST=甲")
        val comments = fields.fold(le(0) + le(fields.size)) { data, s ->
            val text = s.toByteArray()
            data + le(text.size) + text
        }
        val data = prefix + "fLaC".toByteArray() + block(4, comments) +
            flacPhoto(url, 3, "-->") + flacPhoto(front, 3) + flacPhoto(back, 4)
        val tags = parseEmbeddedMusicTags(data)
        assertEquals("山水", tags.title)
        assertEquals("甲、乙", tags.artist)
        assertEquals("唱片", tags.album)
        assertArrayEquals(front, tags.cover)
    }

    @Test fun id3TagBoundariesAndV24FooterAreHonoured() {
        val tag = id3(frame("TIT2", byteArrayOf(3) + "inside".toByteArray()))
        val trailing = frame("TIT2", byteArrayOf(3) + "outside".toByteArray())
        assertEquals("inside", parseEmbeddedMusicTags(tag + trailing).title)
        val v4 = "ID3".toByteArray() + byteArrayOf(4, 0, 16) + sync(0) +
            "3DI".toByteArray() + byteArrayOf(4, 0, 16) + sync(0)
        assertArrayEquals(front, parseEmbeddedMusicTags(v4 + "fLaC".toByteArray() + flacPhoto(front, 3)).cover)
        assertNull(parseEmbeddedMusicTags(tag + byteArrayOf(0) + "fLaC".toByteArray() + flacPhoto(front, 3)).cover)
    }

    @Test fun waveInfoAccountsForPaddingAndSkipsPictureReferencesInNestedId3() {
        val info = "INFO".toByteArray() + chunk("INAM", "云舟\u0000".toByteArray()) +
            chunk("IART", "River".toByteArray()) + chunk("IPRD", "蓝天".toByteArray())
        val id = id3(photo(url, 3, "-->") + photo(front, 3))
        val tags = parseEmbeddedMusicTags(wave(chunk("JUNK", byteArrayOf(7)) +
            chunk("LIST", info) + chunk("id3 ", id)))
        assertEquals("云舟", tags.title)
        assertEquals("River", tags.artist)
        assertEquals("蓝天", tags.album)
        assertArrayEquals(front, tags.cover)
    }

    @Test fun malformedPictureSizesAndTruncatedRiffNeverReadPastThePrefix() {
        val bad = block(6, be(3) + be(0) + be(Int.MAX_VALUE) + ByteArray(20))
        val flac = "fLaC".toByteArray() + bad + flacPhoto(url, 3, "-->") + flacPhoto(front, 3)
        assertArrayEquals(front, parseEmbeddedMusicTags(flac).cover)
        assertNull(parseEmbeddedMusicTags(flac.copyOf(flac.size - 1)).cover)
        val wav = wave("LIST".toByteArray() + le(Int.MAX_VALUE) + "INFO".toByteArray())
        assertEquals(EmbeddedMusicTags(), parseEmbeddedMusicTags(wav))
        val all = id3(photo(url, 3, "-->")) + flac
        for (len in 0..all.size) parseEmbeddedMusicTags(all.copyOf(len))
    }
}
