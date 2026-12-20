package com.lucent.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal const val MUSIC_PROFILE_NAME_LIMIT = 24
private const val SOURCE_LIMIT = 16 * 1024 * 1024
private const val PROFILE_V1 = 0x4c505001

internal fun profileNickname(input: String): String {
    val name = input.filterNot { it.isISOControl() || it == '\u2028' || it == '\u2029' }
    if (name.codePointCount(0, name.length) <= MUSIC_PROFILE_NAME_LIMIT) return name
    return name.substring(0, name.offsetByCodePoints(0, MUSIC_PROFILE_NAME_LIMIT))
}

internal enum class ProfilePhotoSlot(val edge: Int, val byteLimit: Int) {
    AVATAR(512, 512 * 1024), BANNER(1536, 2 * 1024 * 1024),
}

// Retain the normalized file bytes so changing a nickname never recompresses either image.
internal class MusicProfilePhoto(val bytes: ByteArray, val bitmap: ImageBitmap)

internal data class MusicProfile(
    val nickname: String = "",
    val avatarPhoto: MusicProfilePhoto? = null,
    val bannerPhoto: MusicProfilePhoto? = null,
) {
    val displayName: String get() = nickname.trim().ifBlank { "音乐爱好者" }
    val avatar: ImageBitmap? get() = avatarPhoto?.bitmap
    val banner: ImageBitmap? get() = bannerPhoto?.bitmap

    fun withPhoto(slot: ProfilePhotoSlot, photo: MusicProfilePhoto?): MusicProfile =
        if (slot == ProfilePhotoSlot.AVATAR) copy(avatarPhoto = photo) else copy(bannerPhoto = photo)
}

internal fun profileSampleSize(width: Int, height: Int, slot: ProfilePhotoSlot): Int {
    require(width in 1..32768 && height in 1..32768 && width.toLong() * height <= 120_000_000)
    var sample = 1
    while (maxOf(width, height) > slot.edge * sample) sample *= 2
    return sample
}

private fun decodeProfileBitmap(bytes: ByteArray, length: Int, slot: ProfilePhotoSlot): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, length, options)
    require(options.outMimeType?.startsWith("image/") == true) { "Unrecognized profile image" }
    options.inSampleSize = profileSampleSize(options.outWidth, options.outHeight, slot)
    options.inJustDecodeBounds = false
    options.inScaled = false
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, length, options))
    if (bitmap.width > slot.edge || bitmap.height > slot.edge) {
        bitmap.recycle()
        throw IllegalArgumentException("Invalid sampled dimensions")
    }
    return bitmap
}

// Keep only a bounded in-memory copy of the source. No private staging files, URI grants
// or EXIF metadata are needed after the editor has received its preview.
private class PhotoInput : ByteArrayOutputStream(64 * 1024) {
    suspend fun read(context: Context, uri: Uri) {
        require(uri.scheme == "content")
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            val buffer = ByteArray(16384)
            while (true) {
                coroutineContext.ensureActive()
                val size = input.read(buffer)
                if (size < 0) break
                require(size > 0 && size <= SOURCE_LIMIT - count)
                write(buffer, 0, size)
            }
        }
    }

    private fun orientation(): Matrix {
        val exif = try { ExifInterface(ByteArrayInputStream(buf, 0, count)) } catch (_: IOException) { null }
        return Matrix().apply {
            if (exif?.isFlipped == true) setScale(-1f, 1f)
            postRotate((exif?.rotationDegrees ?: 0).toFloat())
        }
    }

    @Suppress("DEPRECATION")
    fun normalize(slot: ProfilePhotoSlot): MusicProfilePhoto {
        val output = ByteArrayOutputStream()
        var working = decodeProfileBitmap(buf, count, slot)
        try {
            val transform = orientation()
            // Drop the large input before allocating a rotated copy and the encoded preview.
            reset()
            buf = ByteArray(0)
            if (!transform.isIdentity) {
                val upright = Bitmap.createBitmap(working, 0, 0, working.width, working.height, transform, true)
                if (upright !== working) working.recycle()
                working = upright
            }
            check(working.compress(Bitmap.CompressFormat.WEBP, 90, output))
            require(output.size() in 1..slot.byteLimit)
        } finally {
            working.recycle()
        }
        val bytes = output.toByteArray()
        return MusicProfilePhoto(bytes, decodeProfileBitmap(bytes, bytes.size, slot).asImageBitmap())
    }
}

internal class MusicProfileStorage(context: Context) {
    private val app = context.applicationContext
    private val file get() = AtomicFile(app.noBackupFilesDir.resolve("music-profile"))
    private companion object { val lock = Any() }

    suspend fun preparePhoto(uri: Uri, slot: ProfilePhotoSlot): MusicProfilePhoto {
        val input = PhotoInput()
        input.read(app, uri)
        coroutineContext.ensureActive()
        return input.normalize(slot)
    }

    private fun DataInputStream.photo(slot: ProfilePhotoSlot): MusicProfilePhoto? {
        val length = readInt()
        if (length == 0) return null
        require(length in 1..slot.byteLimit)
        val bytes = ByteArray(length)
        readFully(bytes)
        return MusicProfilePhoto(bytes, decodeProfileBitmap(bytes, bytes.size, slot).asImageBitmap())
    }

    fun read(): MusicProfile = synchronized(lock) {
        val stream = try { file.openRead() } catch (_: FileNotFoundException) { return@synchronized MusicProfile() }
        DataInputStream(stream.buffered()).use { input ->
            require(input.readInt() == PROFILE_V1)
            val name = profileNickname(input.readUTF()).trim()
            MusicProfile(name, input.photo(ProfilePhotoSlot.AVATAR), input.photo(ProfilePhotoSlot.BANNER))
        }
    }

    private fun DataOutputStream.photo(photo: MusicProfilePhoto?, slot: ProfilePhotoSlot) {
        if (photo == null) { writeInt(0); return }
        require(photo.bytes.size in 1..slot.byteLimit)
        writeInt(photo.bytes.size)
        write(photo.bytes)
    }

    // Commit all three fields together. Until this succeeds, the existing profile stays intact.
    fun save(profile: MusicProfile) = synchronized(lock) {
        val record = file
        val stream = record.startWrite()
        try {
            val data = DataOutputStream(stream.buffered())
            data.writeInt(PROFILE_V1)
            data.writeUTF(profileNickname(profile.nickname).trim())
            data.photo(profile.avatarPhoto, ProfilePhotoSlot.AVATAR)
            data.photo(profile.bannerPhoto, ProfilePhotoSlot.BANNER)
            data.flush()
            record.finishWrite(stream)
        } catch (failure: Exception) {
            record.failWrite(stream)
            throw failure
        }
    }
}
