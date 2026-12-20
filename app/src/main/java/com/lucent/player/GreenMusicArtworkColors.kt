package com.lucent.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.QuantizerCelebi
import com.google.android.material.color.utilities.SchemeTonalSpot
import com.google.android.material.color.utilities.Score
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Limit decoded dimensions as well as compressed bytes, including for palette extraction. */
internal fun decodeMusicBitmap(bytes: ByteArray?, edge: Int, byteLimit: Int = 768 * 1024): Bitmap? {
    if (bytes == null || bytes.size !in 64..byteLimit || edge < 1) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..32768 || bounds.outHeight !in 1..32768) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > edge) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}

/**
 * Adapted from GreenMusic ArtworkColors: Flutter-equivalent tonal-spot artwork palette.
 * Color roles follow Material Color Utilities rather than averaging the cover pixels.
 */
internal suspend fun greenMusicArtworkSeed(bytes: ByteArray): Int? = withContext(Dispatchers.Default) {
    val bitmap = decodeMusicBitmap(bytes, edge = 224) ?: return@withContext null
    try {
        val ratio = minOf(1f, 112f / maxOf(bitmap.width, bitmap.height))
        val scaled = Bitmap.createScaledBitmap(bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1), false)
        try {
            val pixels = IntArray(scaled.width * scaled.height)
            scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
            chooseMusicSeed(QuantizerCelebi.quantize(pixels, 128))
        } finally { if (scaled !== bitmap) scaled.recycle() }
    } finally { bitmap.recycle() }
}

// Score falls back to a fixed blue by default. Zero is transparent and cannot be a
// quantized opaque color, so a monochrome cover can keep the application theme instead.
internal fun chooseMusicSeed(population: Map<Int, Int>): Int? =
    Score.score(population, 1, 0).firstOrNull()?.takeIf { it != 0 }

internal fun greenMusicArtworkScheme(seed: Int, dark: Boolean): ColorScheme {
    val s = SchemeTonalSpot(Hct.fromInt(seed), dark, 0.0)
    return lightColorScheme(
        primary = Color(s.primary), onPrimary = Color(s.onPrimary),
        primaryContainer = Color(s.primaryContainer), onPrimaryContainer = Color(s.onPrimaryContainer),
        secondary = Color(s.secondary), onSecondary = Color(s.onSecondary),
        secondaryContainer = Color(s.secondaryContainer), onSecondaryContainer = Color(s.onSecondaryContainer),
        tertiary = Color(s.tertiary), onTertiary = Color(s.onTertiary),
        tertiaryContainer = Color(s.tertiaryContainer), onTertiaryContainer = Color(s.onTertiaryContainer),
        background = Color(s.background), onBackground = Color(s.onBackground),
        surface = Color(s.surface), onSurface = Color(s.onSurface),
        surfaceVariant = Color(s.surfaceVariant), onSurfaceVariant = Color(s.onSurfaceVariant),
        surfaceContainer = Color(s.surfaceContainer), surfaceContainerLow = Color(s.surfaceContainerLow),
        surfaceContainerLowest = Color(s.surfaceContainerLowest), surfaceContainerHigh = Color(s.surfaceContainerHigh),
        surfaceContainerHighest = Color(s.surfaceContainerHighest),
        surfaceDim = Color(s.surfaceDim), surfaceBright = Color(s.surfaceBright),
        surfaceTint = Color(s.surfaceTint), outline = Color(s.outline), outlineVariant = Color(s.outlineVariant),
        inverseSurface = Color(s.inverseSurface), inverseOnSurface = Color(s.inverseOnSurface),
        inversePrimary = Color(s.inversePrimary), error = Color(s.error), onError = Color(s.onError),
        errorContainer = Color(s.errorContainer), onErrorContainer = Color(s.onErrorContainer),
        scrim = Color(s.scrim)
    )
}

/** The mini player warms the same palette that will be used throughout the full player.
 * A change of song, artwork or theme must drop the old value immediately, even when
 * the new track has no artwork. Changing pages is deliberately not an input.
 */
@Composable
internal fun rememberPlayerScheme(track: MusicTrack?): ColorScheme {
    val base = MaterialTheme.colorScheme
    val dark = base.background.luminance() < .5f
    val id = track?.scopeId ?: return base
    val bytes = track.artwork ?: return base
    var palette by remember(id, bytes, dark) {
        mutableStateOf(MusicArtworkPaletteCache.cached(id, bytes, dark))
    }
    LaunchedEffect(id, bytes, dark) {
        if (palette == null) palette = MusicArtworkPaletteCache.getOrPrepare(id, bytes, dark)
    }
    return palette ?: base
}

internal val ColorScheme.playerGradientTop: Color
    get() = primaryContainer.copy(alpha = .46f).compositeOver(surface)

internal object MusicArtworkPaletteCache {
    private data class Entry(
        val bytes: ByteArray,
        val light: ColorScheme,
        val dark: ColorScheme,
    )
    private val palettes = object : LinkedHashMap<String, Entry>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > 6
    }

    @Synchronized
    fun cached(id: String, bytes: ByteArray, dark: Boolean): ColorScheme? {
        val entry = palettes[id] ?: return null
        if (entry.bytes !== bytes && !entry.bytes.contentEquals(bytes)) return null
        return if (dark) entry.dark else entry.light
    }

    suspend fun getOrPrepare(id: String, bytes: ByteArray, dark: Boolean): ColorScheme? {
        cached(id, bytes, dark)?.let { return it }
        val seed = greenMusicArtworkSeed(bytes) ?: return null
        val prepared = withContext(Dispatchers.Default) {
            val lightScheme = greenMusicArtworkScheme(seed, false)
            val darkScheme = greenMusicArtworkScheme(seed, true)
            lightScheme to darkScheme
        }
        synchronized(this) {
            // Do not overwrite an unrelated more recent track with stale
            // work when an old request finishes out of order.
            palettes[id] = Entry(bytes, prepared.first, prepared.second)
        }
        return if (dark) prepared.second else prepared.first
    }
}
