package com.lucent.player

import org.junit.Assert.*
import org.junit.Test

class BilingualLyricsTest {
    private fun checkSplit(source: String, original: String, translation: String, explicit: Boolean? = null) {
        val result = requireNotNull(splitBilingualLyric(source)) { source }
        assertEquals(source, original, result.original)
        assertEquals(source, translation, result.translation)
        assertEquals(source, source.indexOf(original), result.originalStart)
        assertEquals(source, original, source.substring(result.originalStart, result.originalEnd))
        if (explicit != null) assertEquals(source, explicit, result.explicit)
    }

    @Test fun narrowSeparatorsPreservePunctuationAndTheOriginalUtf16Range() {
        val original = "🎶 I whisper: “It’s late—let’s go,”"
        val translation = "我低声说：“天晚了——走吧。”"
        for (space in listOf("\u2009", "\u200A", "\u202F", "\u200B", " \u200B\u2009 ")) {
            checkSplit("  $original$space$translation  ", original, translation, explicit = true)
            checkSplit("We sailed on,${space}“继续航行，”", "We sailed on,", "“继续航行，”", explicit = true)
            checkSplit("The sign read:${space}路牌上写着：", "The sign read:", "路牌上写着：", explicit = true)
        }
        checkSplit("  远处的钟声\u200BThe distant bells  ", "The distant bells", "远处的钟声", explicit = true)
        checkSplit("Keep going,\u2009「继续前行。」", "Keep going,", "「继续前行。」", explicit = true)
        checkSplit("The bell rang,\u200B钟响了（两次）", "The bell rang,", "钟响了（两次）", explicit = true)
        checkSplit("The\u2009tide returns 潮水回来了", "The\u2009tide returns", "潮水回来了", explicit = false)
    }

    @Test fun ordinaryCommasNeedContextAndPunctuationInsideAClauseIsNotASeparator() {
        checkSplit("The lamps glow, 灯火明亮，", "The lamps glow,", "灯火明亮，", explicit = false)
        checkSplit("I said: come closer, “靠近点。”", "I said: come closer,", "“靠近点。”", explicit = false)
        checkSplit("Look—here we go 你看——出发了", "Look—here we go", "你看——出发了", explicit = false)
        checkSplit("Listen: the rain / 听啊：下雨了", "Listen: the rain", "听啊：下雨了", explicit = true)
        for (source in listOf("Hold me, 亲爱的！", "Wait for me，朋友", "Look here,宝贝")) {
            assertNull(source, splitBilingualLyric(source))
        }
    }

    @Test fun narrowSpacesDoNotOverrideNamesUnfinishedPhrasesOrCredits() {
        for (source in listOf(
            "Taylor Swift\u2009的歌", "London\u200A伦敦", "You are my\u202F唯一", "Welcome to\u200B北京",
            "作词：\u2009The quiet lake", "编曲\u200BThe quiet lake", "I miss you\u2009和声：想你",
        )) assertNull(source, splitBilingualLyric(source))
    }

    @Test fun englishPhraseBeforeChineseKeepsWordsAndPunctuationIntact() {
        for (join in listOf("", " ", "　", "\t", " / ", "//", "／", " | ", "｜", "—", " - ", "\r\n")) {
            checkSplit("  I’m still here!${join}我还在这里！  ", "I’m still here!", "我还在这里！")
        }
        checkSplit("Hello你好", "Hello", "你好")
        checkSplit("Hello / 你好", "Hello", "你好")
        checkSplit("Hello World 你好世界", "Hello World", "你好世界")
        checkSplit("Good morning 早上好", "Good morning", "早上好")
        checkSplit("I love you我爱你", "I love you", "我爱你")
        checkSplit("I LOVE YOU我爱你", "I LOVE YOU", "我爱你")
        checkSplit("Goodbye（再见）", "Goodbye", "再见")
        checkSplit("Follow the river：沿着河流", "Follow the river", "沿着河流")
        checkSplit("How are you? 你好吗？", "How are you?", "你好吗？")
    }

    @Test fun bracketsAndReverseOrderKeepUtf16PositionsInTheOriginalInput() {
        checkSplit(" 🎵 Don't stop（不要停）", "🎵 Don't stop", "不要停")
        checkSplit("Stay with me [ 陪着我 ]", "Stay with me", "陪着我")
        checkSplit("  𠮷野的夜晚【  A night in Yoshino  】 ", "A night in Yoshino", "𠮷野的夜晚")
        checkSplit("\t我在这里 / I'm here!  ", "I'm here!", "我在这里")
        checkSplit("再见了\nAu revoir", "Au revoir", "再见了")
    }

    @Test fun otherLanguagesAndCombiningMarksSurviveWithoutNormalization() {
        checkSplit("Tu es la\u0300你在那里", "Tu es la\u0300", "你在那里")
        checkSplit("Я люблю тебя 我爱你", "Я люблю тебя", "我爱你")
        checkSplit("أحبك كثيرا / 我很爱你", "أحبك كثيرا", "我很爱你")
        checkSplit("사랑해我爱你", "사랑해", "我爱你")
        checkSplit("君が好き / 我喜欢你", "君が好き", "我喜欢你")
        checkSplit("さよなら（再见）", "さよなら", "再见")
    }

    @Test fun codeSwitchingNamesAnnotationsAndBackingVocalsAreNotTranslations() {
        for (source in listOf(
            "", "只有中文", "Blue sky", "Love", "I miss you / ", "I miss you / 我想你 / 还想你",
            "今晚 I love you", "你说I love you", "I love 你的 smile", "我的 Baby 你在哪里",
            "Taylor 你在哪里", "Taylor Swift 的歌", "周杰伦 Jay", "London（伦敦）", "DJ 播一首歌",
            "Apple 伴我一路", "Taylor Swift：我会回来", "男：我爱你", "A：你好世界",
            "今夜 (oh yeah)", "Oh baby 我还记得", "I miss you（和声）", "I miss you（啦啦啦）",
            "I miss you（哼唱）", "東京（とうきょう）", "你好（nǐ hǎo）",
            "I miss you（和声：我想你）", "[Chorus] 我爱你", "作词：John Smith", "Verse 2 / 主歌",
            "さよなら世界", "君の名は", "あなたの 笑顔", "君が好きだから", "雨の日 / 風の歌",
            "I love you, 宝贝", "I miss you（我想你", "We walk\ninto the light",
        )) assertNull(source, splitBilingualLyric(source))
    }
}
