package com.lucent.player

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal fun MediaAccess.hasPartialVisualAccess(enabled: Set<MediaKind>): Boolean =
    selectedVisual && enabled.any { it != MediaKind.AUDIO && !hasFullAccess(it) }

internal suspend fun mediaIndexStamp(context: Context, access: MediaAccess, enabled: Set<MediaKind>): String? =
    withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 30 || access.hasPartialVisualAccess(enabled)) return@withContext null
        val kinds = MediaKind.entries.filter { it in enabled && access.hasFullAccess(it) }
        if (kinds.isEmpty()) return@withContext null
        try {
            val volumes = MediaStore.getExternalVolumeNames(context).sorted()
            if (volumes.isEmpty()) return@withContext null
            buildString {
                append(kinds.joinToString(",") { it.key })
                for (volume in volumes) {
                    append('|').append(volume).append(':').append(MediaStore.getVersion(context, volume))
                    append(':').append(MediaStore.getGeneration(context, volume))
                }
            }
        } catch (_: RuntimeException) {
            null
        }
    }

internal class MediaIndexCache(context: Context) {
    private val file = AtomicFile(context.cacheDir.resolve("media-index-v1"))

    private companion object {
        const val FORMAT = "v4|"
        val lock = Mutex()
    }

    suspend fun read(stamp: String): List<IndexedMedia>? = withContext(Dispatchers.IO) {
        lock.withLock {
            if (file.baseFile.length() !in 1L..(24L * 1024 * 1024)) return@withContext null
            try {
                DataInputStream(file.openRead().buffered()).use { input ->
                    val header = input.readUTF()
                    // Only audio rows changed. Keep visual-only snapshots and rescan older audio metadata.
                    val legacy = header == "v3|" + stamp
                    if (!legacy && header != FORMAT + stamp) return@withContext null
                    val count = input.readInt()
                    if (count !in 0..100_000) return@withContext null
                    List(count) {
                        coroutineContext.ensureActive()
                        val folder = input.readUTF()
                        val bucket = input.readUTF().ifEmpty { null }
                        val item = LocalMedia(input.readUTF(), input.readUTF(), false, input.readUTF(),
                            mimeType = input.readUTF(), takenAt = input.readLong().takeIf { it > 0 },
                            musicTitle = input.readUTF(), musicArtist = input.readUTF(), musicAlbum = input.readUTF(),
                            musicAlbumArtUri = input.readUTF().ifEmpty { null })
                        if (legacy && item.audio) return@withContext null
                        if (item.audio) IndexedMedia(item, folder, bucket,
                            trackNumber = input.readInt().takeIf { it > 0 },
                            genre = input.readUTF(), year = input.readInt().takeIf { it in 1000..9999 },
                            albumArtist = input.readUTF(), addedAtSeconds = input.readLong().takeIf { it > 0L })
                        else IndexedMedia(item, folder, bucket)
                    }
                }
            } catch (_: IOException) {
                null
            }
        }
    }

    suspend fun write(stamp: String, entries: List<IndexedMedia>) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (entries.size > 100_000) return@withContext
            try {
                val stream = file.startWrite()
                var complete = false
                try {
                    val output = DataOutputStream(stream.buffered())
                    output.writeUTF(FORMAT + stamp)
                    output.writeInt(entries.size)
                    for (entry in entries) {
                        val (item, folder, bucket, trackNumber) = entry
                        coroutineContext.ensureActive()
                        output.writeUTF(folder)
                        output.writeUTF(bucket.orEmpty())
                        output.writeUTF(item.url)
                        output.writeUTF(item.name)
                        output.writeUTF(item.version)
                        output.writeUTF(item.mimeType)
                        output.writeLong(item.takenAt ?: 0L)
                        output.writeUTF(item.musicTitle)
                        output.writeUTF(item.musicArtist)
                        output.writeUTF(item.musicAlbum)
                        output.writeUTF(item.musicAlbumArtUri.orEmpty())
                        if (item.audio) {
                            output.writeInt(trackNumber ?: 0)
                            output.writeUTF(entry.genre)
                            output.writeInt(entry.year ?: 0)
                            output.writeUTF(entry.albumArtist)
                            output.writeLong(entry.addedAtSeconds ?: 0L)
                        }
                        if (output.size() > 24 * 1024 * 1024) return@withContext
                    }
                    output.flush()
                    complete = true
                } finally {
                    if (complete) file.finishWrite(stream) else file.failWrite(stream)
                }
            } catch (_: IOException) {
                // The MediaStore index remains usable when storage is full.
            }
        }
    }
}
