package com.lucent.player

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class MusicProfileTest {
    @get:Rule val files = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private val source = Uri.parse("content://test.local/document/cover.jpg")

    @Test fun emptyNicknameHasAFallbackAndTheLimitDoesNotSplitSurrogatePairs() {
        assertEquals("音乐爱好者", MusicProfile("   ").displayName)
        assertEquals("小鹿", profileNickname("小\n鹿\u0000"))
        val full = "鸣".repeat(MUSIC_PROFILE_NAME_LIMIT - 1) + "🎧"
        assertEquals(full, profileNickname(full + "尾"))
    }

    @Test fun undoAndRestoreAffectOnlyTheDraftUntilSave() {
        val storage = MusicProfileStorage(app)
        val original = MusicProfile("晴日")
        storage.save(original)
        val draft = MusicProfileDraft(storage.read())
        draft.rename("山")
        draft.rename("山谷")
        assertTrue(draft.changed)
        draft.undo()
        assertEquals(original, draft.value)
        assertFalse(draft.changed)
        draft.rename("夜色")
        draft.restore()
        assertEquals(MusicProfile(), draft.value)
        draft.undo()
        assertEquals("夜色", draft.value.nickname)
        assertEquals(original, storage.read())
        draft.restore()
        storage.save(draft.result)
        assertEquals(MusicProfile(), MusicProfileStorage(app).read())
    }

    @Test fun photoPickerUsesLocalImagesWithoutRequestingWritePermission() {
        val intent = MusicProfilePicker().createIntent(app, arrayOf("image/*"))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertArrayEquals(arrayOf("image/*"), intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    @Test fun photoSamplingIsBoundedBeforeDecode() {
        assertEquals(1, profileSampleSize(400, 512, ProfilePhotoSlot.AVATAR))
        assertEquals(8, profileSampleSize(4096, 3072, ProfilePhotoSlot.AVATAR))
        assertEquals(4, profileSampleSize(4096, 3072, ProfilePhotoSlot.BANNER))
        for ((width, height) in listOf(0 to 500, -1 to 900, 32769 to 1, 30000 to 30000)) {
            assertThrows(IllegalArgumentException::class.java) {
                profileSampleSize(width, height, ProfilePhotoSlot.BANNER)
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun invalidSelectionsNeverChangeTheCommittedProfile() = runBlocking {
        val storage = MusicProfileStorage(app)
        storage.save(MusicProfile("海边"))
        shadowOf(app.contentResolver).registerInputStreamSupplier(source) { "invalid".byteInputStream() }
        for (uri in listOf(source, Uri.parse("file:///sample.jpg"), Uri.parse("https://example.invalid/photo"))) {
            for (slot in ProfilePhotoSlot.entries) {
                assertTrue("Accepted invalid $slot from $uri", runCatching { storage.preparePhoto(uri, slot) }.isFailure)
                assertEquals(MusicProfile("海边"), MusicProfileStorage(app).read())
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rotationAndPrivateCopiesSurviveSourceLossWithoutModifyingTheOriginal() = runBlocking {
        val jpeg = files.newFile("cover.jpg")
        val original = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888)
        jpeg.outputStream().use { assertTrue(original.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        original.recycle()
        ExifInterface(jpeg).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_MAKE, "Private device")
            saveAttributes()
        }
        val before = jpeg.readBytes()
        shadowOf(app.contentResolver).registerInputStreamSupplier(source) { jpeg.inputStream() }
        val store = MusicProfileStorage(app)
        val draft = MusicProfileDraft(MusicProfile())
        draft.rename("  飞鸟  ")
        draft.photo(ProfilePhotoSlot.AVATAR, store.preparePhoto(source, ProfilePhotoSlot.AVATAR))
        draft.photo(ProfilePhotoSlot.BANNER, store.preparePhoto(source, ProfilePhotoSlot.BANNER))
        assertEquals(256, draft.value.avatar?.width)
        assertEquals(512, draft.value.avatar?.height)
        assertEquals(512, draft.value.banner?.width)
        assertEquals(1024, draft.value.banner?.height)
        draft.photo(ProfilePhotoSlot.BANNER, null)
        assertNull(draft.value.banner)
        draft.undo()
        assertNotNull(draft.value.banner)
        store.save(draft.result)
        assertArrayEquals(before, jpeg.readBytes())
        shadowOf(app.contentResolver).registerInputStreamSupplier(source) { error("Original is unavailable") }
        val restored = MusicProfileStorage(app).read()
        assertEquals("飞鸟", restored.nickname)
        assertEquals(512, restored.avatar?.height)
        assertEquals(1024, restored.banner?.height)
        val savedBanner = requireNotNull(restored.bannerPhoto).bytes
        assertArrayEquals(draft.result.bannerPhoto!!.bytes, savedBanner)
        assertNull(ExifInterface(savedBanner.inputStream()).getAttribute(ExifInterface.TAG_MAKE))
        assertTrue(app.contentResolver.persistedUriPermissions.none { it.uri == source })
        val oversized = MusicProfilePhoto(ByteArray(ProfilePhotoSlot.AVATAR.byteLimit + 1), restored.avatar!!)
        assertTrue(runCatching { store.save(MusicProfile("无效", oversized)) }.isFailure)
        assertEquals("飞鸟", store.read().nickname)
    }
}
