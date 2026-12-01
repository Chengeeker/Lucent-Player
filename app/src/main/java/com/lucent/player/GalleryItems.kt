package com.lucent.player

import dev.chengeeker.lucent.review.GalleryMedia

internal class GalleryItems(private val items: List<LocalMedia>) : AbstractList<GalleryMedia>() {
    private val cached = arrayOfNulls<GalleryMedia>(items.size)
    override val size: Int get() = items.size
    override fun get(index: Int): GalleryMedia = cached[index] ?: items[index].let { item ->
        GalleryMedia(item.imageUrl, preview = item.thumbnailUrl.takeUnless { it == item.imageUrl }.orEmpty(),
            video = if (item.video) item.url else "", gif = item.mimeType.equals("image/gif", true) || item.name.endsWith(".gif", true), description = item.name, sourceVersion = item.version)
            .also { cached[index] = it }
    }
}
