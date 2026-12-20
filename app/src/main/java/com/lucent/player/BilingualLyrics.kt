package com.lucent.player

import java.lang.Character.UnicodeScript

/** [originalStart], [originalEnd] delimit the original in the unmodified UTF-16 input. */
internal data class BilingualLyric(
    val original: String,
    val translation: String,
    val originalStart: Int,
    val originalEnd: Int,
)

private val boundary = Regex("""[/／|｜\r\n\t—–－→]+| - |[:：]""")
private val brackets = mapOf('(' to ')', '（' to '）', '[' to ']', '［' to '］', '【' to '】', '「' to '」')
private val lyricWord = Regex("""\p{L}[\p{L}\p{M}'’-]*""")
private val shortPhrases = setOf("hello", "goodbye", "bye", "thanks", "sorry", "farewell", "goodnight",
    "bonjour", "merci", "hola", "gracias", "ciao", "привет")
private val backingWords = setOf("oh", "ooh", "ah", "uh", "hey", "yeah", "baby", "la", "na", "woo", "ha")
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
    val opening = words.first().lowercase()
    if (words.size == 1) return opening in shortPhrases
    // A pair of title-cased words may be a name, including before a speaker colon.
    val looksLikeName = words.size == 2 && words.all { it.first().isUpperCase() && it.any(Char::isLowerCase) }
    return marked || !looksLikeName || opening in shortPhrases || opening == "good"
}

/** Prefer explicit boundaries. With only a change of script, require a foreign phrase first. */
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
        return BilingualLyric(first, second, start, start + first.length)
    if (!marked || !isChineseLine(first)) return null
    // Parenthesized kana or tone-marked pinyin after Han is often a reading.
    if (bracketed && second.any { it in "āǎēěīǐōǒūǔǖǘǚǜ" }) return null
    if (!isForeignLine(second, marked = !bracketed)) return null
    return BilingualLyric(second, first, start + secondStart, start + secondStart + second.length)
}
