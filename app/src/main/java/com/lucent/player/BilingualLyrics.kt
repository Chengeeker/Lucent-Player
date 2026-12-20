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

private const val narrowSpaces = "\u2009\u200A\u202F\u200B"
private val boundary = Regex("""[/／|｜\r\n\t→]+|[$narrowSpaces]+|[—–－]+| - |[:：]""")
private val extraSeparator = Regex("""[/／|｜\r\n\t→]""")
private val directAddresses = setOf("宝贝", "寶貝", "亲爱的", "親愛的", "朋友", "朋友们", "朋友們")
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

private fun Char.isLyricSpace() = isWhitespace() || this == '\u200B'

// Look between scripts, not at the first colon or dash in a sentence.
// Kana can precede kanji within a Japanese original, so keep its marked form.
private fun languageBoundary(value: String, han: Int): MatchResult? {
    var end = han
    while (end > 0) {
        val cp = Character.codePointBefore(value, end)
        if (Character.isLetter(cp)) {
            val script = UnicodeScript.of(cp)
            if (script == UnicodeScript.HIRAGANA || script == UnicodeScript.KATAKANA) return boundary.find(value)
            break
        }
        end -= Character.charCount(cp)
    }
    if (end == 0) return boundary.find(value)
    return boundary.findAll(value, end).takeWhile { it.range.first < han }.maxByOrNull {
        when (value[it.range.first]) {
            in "/／|｜\r\n\t→" -> 3
            in narrowSpaces -> 2
            else -> 1
        }
    }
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
    return count >= 2 && hasWords && value.substringBefore('：').substringBefore(':').trim() !in captions
}

private fun isForeignLine(value: String, marked: Boolean, guardPhrase: Boolean = !marked): Boolean {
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
    if (guardPhrase && words.last().lowercase() in unfinishedPhrase) return false
    val opening = words.first().lowercase()
    if (words.size == 1) return opening in shortPhrases
    // A pair of title-cased words may be a name, including before a speaker colon.
    val looksLikeName = words.size == 2 && words.all { it.first().isUpperCase() && it.any(Char::isLowerCase) }
    return !guardPhrase || !looksLikeName || opening in shortPhrases || opening == "good"
}

/**
 * Only propose a split. A script change alone never proves that a passage is a
 * translation. The caller also checks the timing and the rest of the song.
 */
internal fun splitBilingualLyric(text: String): BilingualLyric? {
    val start = text.indexOfFirst { !it.isLyricSpace() }
    if (start < 0) return null
    val value = text.substring(start).trimEnd { it.isLyricSpace() }
    val han = firstHan(value)
    if (han < 0) return null

    val marker = languageBoundary(value, han)
    val bracket = value.indexOfLast { brackets[it] == value.last() }
    val cut = when {
        marker != null -> marker.range.first
        bracket > 0 -> bracket
        han > 0 && value[han - 1] in "“‘《〈『" -> han - 1
        else -> han
    }
    if (cut <= 0) return null
    val first = value.substring(0, cut).trimEnd { it.isLyricSpace() }
    var secondStart = if (marker == null) cut else marker.range.last + 1
    while (secondStart < value.length && value[secondStart].isLyricSpace()) secondStart++
    if (first.isEmpty() || secondStart == value.length) return null
    var end = value.length
    val bracketed = brackets[value[secondStart]] == value.last()
    if (bracketed && value[secondStart] != '「') {
        secondStart++
        end--
        while (secondStart < end && value[secondStart].isLyricSpace()) secondStart++
    }
    val second = value.substring(secondStart, end).trimEnd { it.isLyricSpace() }
    if (second.isEmpty() || extraSeparator.containsMatchIn(second)) return null
    if (first.last() in brackets) return null
    if (second.last() in brackets.values && second.none { brackets[it] == second.last() }) return null
    val marked = if (marker != null) value[cut] !in ":：" else bracket > 0
    val narrow = marker != null && value[cut] in narrowSpaces
    // A comma plus a normal space is only a candidate for a repeated layout.
    if (!marked && first.last() in ",，、" &&
        (first.length == cut || second.trimEnd { !it.isLetter() } in directAddresses)) return null
    if (isChineseLine(second) && isForeignLine(first, marked, guardPhrase = !marked || narrow))
        return BilingualLyric(first, second, start, start + first.length, marker != null || bracketed)
    if (!marked || !isChineseLine(first)) return null
    // Parenthesized kana or tone-marked pinyin after Han is often a reading.
    if (bracketed && second.any { it in "āǎēěīǐōǒūǔǖǘǚǜ" }) return null
    if (!isForeignLine(second, marked = !bracketed, guardPhrase = bracketed || narrow)) return null
    return BilingualLyric(second, first, start + secondStart, start + secondStart + second.length, true)
}

private val lyricCredit = Regex("""(?i)^(?:作词|作詞|作曲|编曲|編曲|填词|填詞|词|詞|曲|演唱|制作人|製作人|作词人|作曲人|歌词翻译|歌詞翻譯|lyrics by|composed by|arranged by)\s*[:：]\s*\S""")

internal fun isLyricCredit(text: String) = lyricCredit.containsMatchIn(text)

/** Ignore punctuation-only variants when deciding whether a second row is a translation. */
internal fun sameLyricWords(first: String, second: String): Boolean {
    val left = first.filter(Char::isLetterOrDigit)
    return left.isNotEmpty() && left.equals(second.filter(Char::isLetterOrDigit), ignoreCase = true)
}

/** A single code switch, even in a repeated chorus, is not a bilingual layout. */
internal class BilingualPattern {
    private var total = 0
    private var paired = 0
    private var first: String? = null
    private var varied = false
    private val confirmed = mutableSetOf<Pair<String, String>>()
    private val run = ArrayDeque<Pair<String, String>>(3)

    fun observe(original: String?, translation: String?, explicit: Boolean = true) {
        total++
        if (original == null || translation == null) {
            run.clear()
            return
        }
        paired++
        val pair = original to translation
        if (explicit) confirmed += pair
        val phrase = original.filter(Char::isLetterOrDigit)
        if (first == null) first = phrase
        else if (!phrase.equals(first, ignoreCase = true)) varied = true

        // Some files only translate one verse. Three different consecutive
        // pairs establish that local layout without relabeling the rest of the song.
        if (run.size == 3) run.removeFirst()
        run.addLast(pair)
        if (run.size == 3 && run.distinctBy { it.first.filter(Char::isLetterOrDigit).lowercase() }.size == 3)
            confirmed.addAll(run)
    }

    fun observeCandidate(pair: BilingualLyric?) {
        observe(pair?.original, pair?.translation, pair?.explicit == true)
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
