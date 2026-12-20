package com.lucent.player

internal data class LyricDisplayFeatures(
    val hasTranslation: Boolean = false,
    val hasPronunciation: Boolean = false,
    val hasHarmony: Boolean = false,
    val hasAnnotations: Boolean = false,
    val hasInterlude: Boolean = false,
    val hasAccent: Boolean = false,
) {
    fun needsToolbar(compact: Boolean, style: LyricStyle, hasPicture: Boolean): Boolean =
        !compact || style != LyricStyle.CLASSIC || hasPicture || hasTranslation || hasInterlude
}

internal val MusicLyrics.isPictureOnly: Boolean get() = picture != null && !hasText

/** A standalone sheet is the song's only lyric content. Never persist its presentation as a preference. */
internal fun MusicLyrics.lyricPageStyle(preferred: LyricStyle): LyricStyle =
    if (isPictureOnly) LyricStyle.PICTURE else preferred

internal fun MusicLyrics.lyricSourceLabel(empty: String): String = when {
    isPictureOnly -> "图片歌词"
    source.isNotBlank() -> source
    isTimed -> "同步歌词"
    plain.isNotBlank() -> "纯文本歌词"
    else -> empty
}

/** Inspect the original song, before forDisplay hides any optional lines. Plain text stays verbatim. */
internal fun MusicLyrics.displayFeatures(): LyricDisplayFeatures {
    var translation = false
    var pronunciation = false
    var harmony = false
    var annotations = false
    var interlude = false
    var accent = false
    for (index in lines.indices) {
        val line = lines[index]
        val marks = line.marks
        translation = translation || line.translation.isNotBlank()
        pronunciation = pronunciation || marks.pronunciation.isNotBlank()
        harmony = harmony || marks.harmony.isNotBlank()
        annotations = annotations || marks.section.isNotBlank() || marks.singer.isNotBlank() ||
            marks.chords.isNotBlank() || marks.melody.isNotBlank()
        interlude = interlude || lines.interludeStartBefore(index) != null
        accent = accent || marks.hasAccent
        if (translation && pronunciation && harmony && annotations && interlude && accent) break
    }
    return LyricDisplayFeatures(translation, pronunciation, harmony, annotations, interlude, accent)
}

/** No guessed gap for an open-ended line, and no progress bar after the final line. */
internal fun List<MusicLyricLine>.interludeStartBefore(index: Int): Long? {
    val next = getOrNull(index)?.timeMs ?: return null
    if (next !in 0L..MAX_LYRIC_SPAN) return null
    val start = if (index == 0) 0L else {
        val previous = this[index - 1]
        if (previous.timeMs < 0 || previous.timeMs >= next) return null
        val end = previous.endMs ?: previous.words.lastOrNull()?.let { word ->
            word.endMs?.takeIf { word.timeMs in previous.timeMs..it }
        } ?: return null
        if (end <= previous.timeMs || end > next) return null
        end
    }
    return start.takeIf { next - it >= 4_000L }
}
