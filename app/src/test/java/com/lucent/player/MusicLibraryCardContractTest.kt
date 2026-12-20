package com.lucent.player

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The header records the scrolling list. Recording a card into its own source would recurse. */
class MusicLibraryCardContractTest {
    private fun source(name: String): String {
        val path = "src/main/java/com/lucent/player/$name.kt"
        return listOf(File(path), File("app/$path"), File("../app/$path")).first { it.isFile }.readText()
    }

    @Test fun staticPageColorIsRecordedOnceOnlyWhenGlassCardsAreVisible() {
        val source = source("MusicLibraryCard")
        val host = source.substringBefore("internal fun MusicLibraryCard(")
        assertTrue(host.substringBefore("rememberGraphicsLayer()").contains("!hasCards || !LocalLucentStyle.current.glass"))
        assertTrue(host.contains("recordBackdrop(backdrop).background(MaterialTheme.colorScheme.background)"))
        val card = source.substringAfter("internal fun MusicLibraryCard(")
        assertFalse(card.contains("recordBackdrop("))
        assertFalse(card.contains("LocalBackdrop.current"))
        assertTrue(card.contains("LocalBackdrop provides backdrop"))
        assertTrue(card.contains(".galleryGlassSurface("))
        assertTrue(card.contains("currentGlass()"))
        assertTrue(card.substringAfter("if (backdrop == null)").substringBefore("return").contains("LucentCard("))
    }

    @Test fun mixedAndDedicatedMusicListsUseTheSameCardAndAnIndependentLayer() {
        for (name in listOf("MainActivity", "MusicCollectionGrid", "MusicHome")) {
            val page = source(name)
            assertTrue(name, page.contains("musicCardBackdrop("))
            assertTrue(name, page.contains("MusicLibraryCard("))
            assertFalse(name, page.contains("MusicLibraryCard(LocalBackdrop.current"))
        }
        val grid = source("MusicCollectionGrid")
        assertTrue(grid.substringBefore("LazyVerticalGrid(").contains("musicCardBackdrop("))
        val songs = grid.substringAfter("itemsIndexed(tracks").substringBefore("MusicSongRow(")
        assertTrue(songs.contains("MusicLibraryCard("))
    }
}
