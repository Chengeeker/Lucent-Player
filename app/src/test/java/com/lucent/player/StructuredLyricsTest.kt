package com.lucent.player

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class StructuredLyricsTest {
    private fun parse(file: String, text: String) = parseLyricFile(text.trimIndent().toByteArray(), file)

    @Test fun disablingTranslationCannotHideAnOrdinaryWrappedSubtitle() {
        val wrapped = listOf(
            "a.srt" to "00:00:01,000 --> 00:00:03,000\nWe walk\ninto the light",
            "a.vtt" to "WEBVTT\n\n00:01.000 --> 00:03.000\nWe walk<br>into the light",
            "a.ass" to "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,We walk\\Ninto the light",
            "a.mpl2" to "[10][30]We walk|into the light",
        )
        for ((file, text) in wrapped) {
            val lyric = parse(file, text)
            assertEquals("We walk\ninto the light", lyric.forDisplay(false).lines.single().text)
            assertEquals("", lyric.lines.single().translation)
        }
        val zh = parse("a.srt", "00:00:01,000 --> 00:00:03,000\n大海\n与天空\nSea and sky")
        assertEquals("大海\n与天空", zh.forDisplay(false).lines.single().text)
        assertEquals("Sea and sky", zh.lines.single().translation)
    }

    @Test fun explicitLanguageTagsDistinguishTranslationsUsingTheSameScript() {
        val samples = listOf(
            "a.vtt" to "WEBVTT\n\n00:01.000 --> 00:02.000\n<lang en>Sea</lang>\n<lang fr>Mer</lang>",
            "a.smi" to "<SAMI><BODY><SYNC Start=1000><P Class=en>Sea<P Class=fr>Mer</BODY></SAMI>",
            "a.srt" to "00:00:01,000 --> 00:00:02,000\nSea\n[Translation] Mer",
        )
        for ((name, source) in samples) {
            val lyric = parse(name, source)
            assertEquals("Sea", lyric.lines.single().text)
            assertEquals("Mer", lyric.lines.single().translation)
            assertEquals("", lyric.forDisplay(false).lines.single().translation)
        }
    }
    @Test fun ttmlKeepsWordsVoiceColorSectionHarmonyAndIndependentLanguages() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata"
                xmlns:tts="http://www.w3.org/ns/ttml#styling" xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
              <head><metadata>
                <ttm:agent xml:id="v1"><ttm:name>轻舟</ttm:name></ttm:agent>
                <ttm:title>午后</ttm:title>
              </metadata><styling><style xml:id="lead" tts:color="#FFEEC0"/></styling></head>
              <body><div itunes:song-part="Chorus" begin="00:04.000">
                <p begin="00:04.000" end="00:06.000" ttm:agent="v1" style="lead">
                  <span begin="00:04.000" end="00:04.600">Blue</span> <span begin="00:04.600" end="00:05.800">sky</span>
                  <span ttm:role="x-translation">晴空</span><span ttm:role="x-roman">qing kong</span>
                  <span ttm:role="x-bg"><span>啦</span><span ttm:role="x-translation">La</span></span>
                </p><p begin="00:06.000" dur="2s">海浪</p>
              </div></body>
            </tt>
        """
        for (ext in listOf("ttml", "ttml2", "ITt", "dfxp", "xml")) {
            val lyric = parse("song.$ext", xml)
            assertEquals(2, lyric.lines.size)
            val first = lyric.lines.first()
            assertEquals("Blue sky", first.text)
            assertEquals("晴空", first.translation)
            assertEquals("qing kong", first.marks.pronunciation)
            assertEquals("啦", first.marks.harmony)
            assertEquals("轻舟", first.marks.singer)
            assertEquals("Chorus", first.marks.section)
            assertEquals(0xffffeec0.toInt(), first.marks.color)
            assertEquals(listOf(4000L, 4600L), first.words.map { it.timeMs })
            assertEquals("Blue sky", first.words.joinToString("") { it.text })
            assertEquals(6000L, first.endMs)
            assertEquals(8000L, lyric.lines.last().endMs)
            assertTrue(lyric.lines.last().marks.section.isEmpty())
            assertEquals(listOf("午后"), lyric.credits)
        }
    }

    @Test fun ttmlJoinsHeaderTranslationsByKeyAndKeepsSimultaneousVoicesSeparate() {
        val lyric = parse("track.ttml", """
            <tt xmlns:itunes="urn:itunes" xmlns:ttm="urn:metadata">
              <head><metadata>
                <translations><translation><text for="L1">海浪</text></translation></translations>
                <transliterations><transliteration><text for="L1">hǎi làng</text></transliteration></transliterations>
              </metadata></head>
              <body><div>
                <p begin="1.5s" itunes:key="L1" ttm:agent="v1">Waves</p>
                <p begin="1.5s" itunes:key="L2" ttm:agent="v2">Again</p>
              </div></body>
            </tt>
        """).lines.single()
        assertEquals(1500L, lyric.timeMs)
        assertEquals("海浪", lyric.translation)
        assertEquals("hǎi làng", lyric.marks.pronunciation)
        assertEquals("v2 · Again", lyric.marks.harmony)
    }

    @Test fun ttmlUsesRelativeOffsetsRubyTicksAndFrameRates() {
        val lyric = parse("track.ttml", """
            <tt xmlns:ttp="urn:tt" xmlns:tts="urn:style" ttp:tickRate="100" ttp:frameRate="25">
              <body><div begin="2s">
                <p begin="100t" dur="50f"><span begin="0s">风</span><span begin="400ms">声</span><span tts:ruby="text">fēng shēng</span></p>
              </div></body>
            </tt>
        """).lines.single()
        assertEquals("风声", lyric.text)
        assertEquals("fēng shēng", lyric.marks.pronunciation)
        assertEquals(3000L, lyric.timeMs)
        assertEquals(5000L, lyric.endMs)
        assertEquals(listOf(3000L, 3400L), lyric.words.map { it.timeMs })
    }

    @Test fun standardTtmlAgentUsesItsParentTimeEvenForClockExpressions() {
        val line = parse("track.ttml", """
            <tt xmlns:ttm="urn:meta"><body begin="00:00:04.000">
                <p begin="00:00:01.000" end="00:00:03.000" ttm:agent="lead">
                    <span begin="00:00:00.000">轻</span><span begin="00:00:00.800">舟</span>
                </p>
            </body></tt>
        """).lines.single()
        assertEquals("lead", line.marks.singer)
        assertEquals(5000L, line.timeMs)
        assertEquals(7000L, line.endMs)
        assertEquals(listOf(5000L, 5800L), line.words.map { it.timeMs })
    }

    @Test fun invalidOrExternalXmlIsNotResolvedOrShownAsLyrics() {
        assertFalse(parseLyricXml("""<!DOCTYPE tt [<!ENTITY test SYSTEM "file:///no-such-file">]><tt><body><p>&test;</p></body></tt>""").hasText)
        assertFalse(parseLyricXml("<tt>" + "<div>".repeat(45) + "text" + "</div>".repeat(45) + "</tt>").hasText)
        assertFalse(parseLyricXml("<tt><body>").hasText)
        assertFalse(parseLyricXml("<html><body>Not lyrics</body></html>").hasText)
        assertEquals("无时间轴", parseLyricXml("<tt><body><p>无时间轴</p></body></tt>").plain)
    }

    @Test fun musicXmlUsesTempoAndRestsForTheSungPartOnly() {
        val result = parse("tune.musicxml", """
            <score-partwise><part id="P1"><measure><note><duration>4</duration></note></measure></part>
              <part id="P2"><measure><attributes><divisions>2</divisions></attributes>
                <direction><sound tempo="60"/></direction>
                <harmony><root><root-step>A</root-step></root><kind>minor</kind></harmony>
                <note><rest/><duration>1</duration></note>
                <note><pitch><step>A</step><octave>4</octave></pitch><duration>2</duration><lyric><text>山</text></lyric></note>
                <note><pitch><step>C</step><alter>1</alter><octave>5</octave></pitch><duration>1</duration><lyric><text>川</text></lyric></note>
              </measure></part>
            </score-partwise>
        """).lines.single()
        assertEquals("山川", result.text)
        assertEquals(500L, result.timeMs)
        assertEquals(2000L, result.endMs)
        assertEquals("A4  C♯5", result.marks.melody)
        assertEquals("Am", result.marks.chords)
        assertEquals(listOf(500L, 1500L), result.words.map { it.timeMs })
    }

    @Test fun songBooksRetainTheirLinesWithoutMakingUpTimings() {
        val a = parse("book.openlyrics", """
            <song><properties><titles><title>海</title></titles></properties>
            <lyrics><verse name="v1"><lines><chord name="G"/>风<br/>浪</lines></verse></lyrics></song>
        """)
        assertFalse(a.isTimed)
        assertEquals("[v1]\n[G]风\n浪", a.plain)
        assertEquals(listOf("海"), a.credits)
        assertEquals("[V1]\n一句", parse("a.opensong", "<song><lyrics>[V1]\n一句</lyrics></song>").plain)
    }

    @Test fun srtWebVttAndSbvPreserveTimeMultilineTextAndWordAnnotations() {
        val srt = parse("a.srt", "1\n00:00:03,120 --> 00:00:04,930\n<i>Sea &amp; sky</i>\n海天一色")
        assertEquals("Sea & sky", srt.lines.single().text)
        assertEquals("海天一色", srt.lines.single().translation)
        assertEquals(3120L, srt.lines.single().timeMs)
        assertEquals(4930L, srt.lines.single().endMs)
        val vtt = """
            WEBVTT

            00:01.000 --> 00:02.500 align:start
            <v 乙><c.yellow><ruby>春<rt>chūn</rt></ruby><00:01.500>天</c></v>
            <v 甲>合声</v>
        """
        for (ext in listOf("vtt", "webvtt")) {
            val line = parse("b.$ext", vtt).lines.single()
            assertEquals("春天", line.text)
            assertEquals("乙", line.marks.singer)
            assertEquals("合声", line.marks.harmony)
            assertEquals("chūn", line.marks.pronunciation)
            assertEquals(0xffffff00.toInt(), line.marks.color)
            assertEquals(listOf(1000L, 1500L), line.words.map { it.timeMs })
        }
        assertEquals(2325L, parse("a.sbv", "0:00:02.325,0:00:04.500\nhello").lines.single().timeMs)
    }

    @Test fun samiAndMpl2RespectTheirOwnTimeUnits() {
        for (ext in listOf("smi", "sami")) {
            val lines = parse("a.$ext", "<SAMI><BODY><SYNC Start=250><P Class=en>Sea<P Class=zh>海<SYNC Start=750><P>&nbsp;</BODY></SAMI>").lines
            assertEquals(250L, lines.single().timeMs)
            assertEquals(750L, lines.single().endMs)
            assertEquals("海", lines.single().translation)
        }
        for (ext in listOf("mpl", "mpl2")) {
            val line = parse("a.$ext", "[23][42]/Sea|海").lines.single()
            assertEquals(2300L, line.timeMs)
            assertEquals(4200L, line.endMs)
            assertEquals("Sea", line.text)
            assertEquals("海", line.translation)
        }
    }

    @Test fun assAndSsaFollowEventColumnsAndKaraokeCentiseconds() {
        val file = """
            [V4+ Styles]
            Format: Name, PrimaryColour
            Style: Pink,&H00BB66FF
            [Events]
            Format: Start, End, Name, Style, Text
            Dialogue: 0:00:01.20,0:00:03.00,舟,Pink,{\k30}Sea, {\kf65}sky\N海天
        """
        for (ext in listOf("ass", "ssa")) {
            val line = parse("a.$ext", file).lines.single()
            assertEquals("Sea, sky", line.text)
            assertEquals(0xffff66bb.toInt(), line.marks.color)
            assertEquals("舟", line.marks.singer)
            assertEquals("海天", line.translation)
            assertEquals(listOf(1200L, 1500L), line.words.map { it.timeMs })
            assertEquals(2150L, line.words.last().endMs)
        }
    }

    @Test fun plaintextWordFormatsUseRelativeAndAbsoluteTimings() {
        val samples = mapOf(
            "krc" to "[1000,800]<0,200,0>星<200,600,0>光",
            "yrc" to "[1000,800](1000,200,0)星(1200,600,0)光",
            "qrc" to "[1000,800]星(1000,200)光(1200,600)",
            "lys" to "[4]星(1000,200)光(1200,600)",
        )
        for ((ext, text) in samples) {
            val row = parse("t.$ext", text).lines.single()
            assertEquals("星光", row.text)
            assertEquals(1000L, row.timeMs)
            assertEquals(1800L, row.endMs)
            assertEquals(listOf(1000L, 1200L), row.words.map { it.timeMs })
        }
        val voice = parse("t.lys", "[5]星(1000,800)\n[8]啦(1300,400)").lines.single()
        assertEquals("B", voice.marks.singer)
        assertEquals("啦", voice.marks.harmony)
        assertFalse(parse("broken.yrc", "[1000,800](invalid)").hasText)
        assertFalse(parse("bad.srt", "00:00:07,000 --> 00:00:01,000\ninvalid").hasText)
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun midi(vararg tracks: ByteArray): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeBytes("MThd")
            out.writeInt(6)
            out.writeShort(if (tracks.size == 1) 0 else 1)
            out.writeShort(tracks.size)
            out.writeShort(96)
            for (track in tracks) {
                out.writeBytes("MTrk")
                out.writeInt(track.size + 4)
                out.write(track)
                out.write(bytes(0, 0xff, 0x2f, 0))
            }
        }
        return buffer.toByteArray()
    }

    @Test fun midiUsesConductorTempoAndMelodyNotesAtEachSyllable() {
        val conductor = bytes(96, 0xff, 0x51, 3, 0x0f, 0x42, 0x40)
        val words = bytes(0, 0x90, 60, 90, 0, 0xff, 5, 3) + "Hi ".toByteArray() +
            bytes(96, 0x90, 62, 90, 0, 0xff, 5, 3) + "you".toByteArray() +
            bytes(96, 0xff, 5, 4) + "\rBye".toByteArray()
        val data = midi(conductor, words)
        for (ext in listOf("mid", "midi")) {
            val lyric = parseLyricFile(data, "a.$ext")
            assertEquals("Hi you", lyric.lines.first().text)
            assertEquals("C4  D4", lyric.lines.first().marks.melody)
            assertEquals(listOf(0L, 500L), lyric.lines.first().words.map { it.timeMs })
            assertEquals(1500L, lyric.lines.last().timeMs)
        }
        assertFalse(parseMidiLyrics(data.copyOf(data.size - 1)).hasText)
        assertFalse(parseMidiLyrics(midi(bytes(0x81, 0x80, 0x80, 0x80, 0x00))).hasText)
    }

    @Test fun softKaraokeAndRiffWrappedMidiReadTextEvents() {
        val kar = midi(bytes(0, 0xff, 1, 4) + "/Sky".toByteArray() + bytes(96, 0xff, 1, 4) + "\\Sea".toByteArray())
        val padded = if (kar.size % 2 == 0) kar else kar + 0.toByte()
        val riff = "RIFF".toByteArray() + bytes(12 + padded.size, 0, 0, 0) +
            "RMIDdata".toByteArray() + bytes(kar.size, 0, 0, 0) + padded
        for ((file, data) in listOf("a.kar" to kar, "a.rmi" to riff, "b.rmid" to riff)) {
            val lyric = parseLyricFile(data, file)
            assertEquals(listOf("Sky", "Sea"), lyric.lines.map { it.text })
            assertEquals(500L, lyric.lines.last().timeMs)
        }
    }
}
