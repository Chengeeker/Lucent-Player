package com.lucent.player

import java.lang.Character.UnicodeScript

/** [originalStart], [originalEnd] delimit the original in the unmodified UTF-16 input. */
internal data class BilingualLyric(
    val original: String,
    val translation: String,
    val originalStart: Int,
    val originalEnd: Int,
    val explicit: Boolean,
)

private val boundary = Regex("""[/／|｜\r\n\t—–－→]+| - |[:：]""")
private val brackets = mapOf('(' to ')', '（' to '）', '[' to ']', '［' to '］', '【' to '】', '「' to '」')
private val lyricWord = Regex("""\p{L}[\p{L}\p{M}'’-]*""")
private val shortPhrases = setOf("hello", "goodbye", "bye", "thanks", "sorry", "farewell", "goodnight",
    "bonjour", "merci", "hola", "gracias", "ciao", "привет")
private val backingWords = setOf("oh", "ooh", "ah", "uh", "hey", "yeah", "baby", "la", "na", "woo", "ha")
// These endings normally introduce what follows. A script change there can be
// a sung object or a name ("You are my 唯一"), even in a mostly translated song.
private val unfinishedPhrase = setOf(
    "a", "an", "the", "my", "your", "his", "her", "its", "our", "their", "to", "of", "with",
    "from", "for", "at", "into", "and", "or", "but", "is", "are", "am", "was", "were",
)
private val captions = setOf("主歌", "副歌", "前奏", "间奏", "尾奏", "独白", "合唱", "和声", "伴唱", "男声",
    "女声", "旁白", "哼唱", "和音", "伴奏", "音乐", "鼓掌", "掌声", "作词", "作曲", "编曲", "演唱", "翻译", "译文", "注音")

private fun firstHan(text: String): Int {
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        if (cp >= 0x2E80 && UnicodeScript.of(cp) == UnicodeScript.HAN) return i
        i += Character.charCount(cp)
    }
    return -1
}

private fun isChineseLine(value: String): Boolean {
    var count = 0
    var hasWords = false
    var i = 0
    while (i < value.length) {
        val cp = value.codePointAt(i)
        i += Character.charCount(cp)
        if (!Character.isLetter(cp)) continue
        if (UnicodeScript.of(cp) != UnicodeScript.HAN) return false
        if (cp > Char.MAX_VALUE.code || cp.toChar() !in "哦啊噢喔啦咿呀嘿哈哎哼嗯哇呜嗨嘟耶哟") hasWords = true
        count++
    }
    return count >= 2 && hasWords && value !in captions
}

private fun isForeignLine(value: String, marked: Boolean): Boolean {
    var script: UnicodeScript? = null
    var letters = 0
    var hasHan = false
    var i = 0
    while (i < value.length) {
        val cp = value.codePointAt(i)
        i += Character.charCount(cp)
        if (!Character.isLetter(cp)) continue
        val next = when (val s = UnicodeScript.of(cp)) {
            UnicodeScript.HAN -> { hasHan = true; continue }
            UnicodeScript.KATAKANA -> UnicodeScript.HIRAGANA
            UnicodeScript.COMMON, UnicodeScript.INHERITED -> continue
            else -> s
        }
        if (script != null && script != next) return false
        script = next
        letters++
    }
    // A switch between kana and kanji is common within a single Japanese word.
    if (script == UnicodeScript.HIRAGANA) return marked && (letters >= 2 || hasHan)
    if (hasHan || letters < 2) return false
    if (script == UnicodeScript.HANGUL || script == UnicodeScript.THAI) return true
    if (letters < 3) return false

    val words = lyricWord.findAll(value).map { it.value }.toList()
    if (words.all { it.lowercase() in backingWords }) return false
    if (!marked && words.last().lowercase() in unfinishedPhrase) return false
    val opening = words.first().lowercase()
    if (words.size == 1) return opening in shortPhrases
    // A pair of title-cased words may be a name, including before a speaker colon.
    val looksLikeName = words.size == 2 && words.all { it.first().isUpperCase() && it.any(Char::isLowerCase) }
    return marked || !looksLikeName || opening in shortPhrases || opening == "good"
}

/**
 * Only propose a split. A script change alone never proves that a passage is a
 * translation. The caller also checks the timing and the rest of the song.
 */
internal fun splitBilingualLyric(text: String): BilingualLyric? {
    val start = text.indexOfFirst { !it.isWhitespace() }
    if (start < 0) return null
    val value = text.substring(start).trimEnd()
    val han = firstHan(value)
    if (han < 0) return null

    val marker = boundary.find(value)
    val bracket = value.indexOfLast { brackets[it] == value.last() }
    val cut = when {
        marker != null -> marker.range.first
        bracket > 0 -> bracket
        else -> han
    }
    if (cut <= 0) return null
    val first = value.substring(0, cut).trimEnd()
    var secondStart = if (marker == null) cut else marker.range.last + 1
    while (secondStart < value.length && value[secondStart].isWhitespace()) secondStart++
    if (first.isEmpty() || secondStart == value.length) return null
    var end = value.length
    val bracketed = brackets[value[secondStart]] == value.last()
    if (bracketed) {
        secondStart++
        end--
        while (secondStart < end && value[secondStart].isWhitespace()) secondStart++
    }
    val second = value.substring(secondStart, end).trimEnd()
    if (second.isEmpty() || boundary.containsMatchIn(second)) return null
    if (first.last() in brackets || second.last() in brackets.values) return null
    val marked = if (marker != null) value[cut] !in ":：" else bracket > 0
    if (!marked && first.last() in ",，、") return null
    if (isChineseLine(second) && isForeignLine(first, marked))
        return BilingualLyric(first, second, start, start + first.length, marker != null || bracketed)
    if (!marked || !isChineseLine(first)) return null
    // Parenthesized kana or tone-marked pinyin after Han is often a reading.
    if (bracketed && second.any { it in "āǎēěīǐōǒūǔǖǘǚǜ" }) return null
    if (!isForeignLine(second, marked = !bracketed)) return null
    return BilingualLyric(second, first, start + secondStart, start + secondStart + second.length, true)
}

/** A single code switch, even in a repeated chorus, is not a bilingual layout. */
internal class BilingualPattern {
    private var total = 0
    private var paired = 0
    private var first: String? = null
    private var varied = false
    private val confirmed = mutableSetOf<Pair<String, String>>()

    fun observe(original: String?, translation: String? = null) {
        total++
        if (original == null) return
        paired++
        if (translation != null) confirmed += original to translation
        if (!varied) {
            val phrase = original.filter(Char::isLetterOrDigit)
            if (first == null) first = phrase
            else if (!phrase.equals(first, ignoreCase = true)) varied = true
        }
    }

    fun observeCandidate(pair: BilingualLyric?) {
        observe(pair?.original, pair?.takeIf { it.explicit }?.translation)
    }

    // A subtitle can alternate between two rows and one joined row for the
    // same chorus. Reuse the author's exact pair, never a match on just one side.
    fun accepts(pair: BilingualLyric): Boolean = pair.explicit ||
        (varied && paired * 3 >= total * 2) || (pair.original to pair.translation) in confirmed
}

internal fun isAuthoredBilingualPair(original: String, translation: String): Boolean =
    isChineseLine(translation) && isForeignLine(original, marked = true)

/** Preserve a change of language with its own beats, even in a translated song. */
internal fun MusicLyricLine.hasSungChinese(pair: BilingualLyric): Boolean {
    if (words.size < 2) return false
    var cursor = 0
    var firstTime: Long? = null
    for (word in words) {
        val start = cursor
        cursor += word.text.length
        if (start >= pair.originalStart && cursor <= pair.originalEnd) continue
        if (firstHan(word.text) < 0 || word.endMs == word.timeMs) continue
        if (firstTime == null) firstTime = word.timeMs
        else if (word.timeMs > firstTime) return true
    }
    return false
}
