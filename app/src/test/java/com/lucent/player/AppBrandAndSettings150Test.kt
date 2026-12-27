package com.lucent.player

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Regression guards for the 1.5.0 brand icon and the compact settings home. */
class AppBrandAndSettings150Test {
    private fun appFile(path: String): File {
        val candidates = listOf(File(path), File("app/$path"), File("../app/$path"))
        return candidates.firstOrNull { it.isFile }
            ?: error("Missing source: $path")
    }

    @Test fun appUsesTheSuppliedIconAndOneLauncher() {
        val xml = appFile("src/main/AndroidManifest.xml").readText()
        assertEquals(1, Regex("android:icon=\"@drawable/lucent_player_icon\"").findAll(xml).count())
        assertTrue(xml.contains("<category android:name=\"android.intent.category.LAUNCHER\"/>"))
        assertFalse(xml.contains("<activity-alias"))
        assertFalse(xml.contains("@drawable/ic_album"))
        val icon = appFile("src/main/res/drawable-nodpi/lucent_player_icon.png").readBytes()
        assertTrue("PNG resource should be nonempty", icon.size > 1000)
        assertEquals("PNG", String(icon.copyOfRange(1, 4), Charsets.US_ASCII))
    }

    @Test fun aboutKeepsTheSelectedBrandWithFitNotCrop() {
        val about = appFile("src/main/java/com/lucent/player/AboutLucentPlayerPage.kt").readText()
        val settings = appFile("src/main/java/com/lucent/player/SettingsScreens.kt").readText()
        assertTrue(about.contains("painterResource(R.drawable.lucent_player_icon)"))
        assertTrue(about.contains("ContentScale.Fit"))
        assertFalse(settings.contains("IconSettingsPage"))
        assertFalse(settings.contains("open(\"icons\")"))
        assertFalse(about.contains("R.drawable.ic_album"))
        assertFalse(settings.contains("R.drawable.ic_album"))
    }

    @Test fun aboutShowsOnlyTheVersionNameAndKeepsItsLicenseAndUiCredits() {
        val about = appFile("src/main/java/com/lucent/player/AboutLucentPlayerPage.kt").readText()
        assertTrue(about.contains("Text(BuildConfig.VERSION_NAME,"))
        assertFalse(about.contains("VERSION_CODE"))
        assertFalse(about.contains("WebAlbum", ignoreCase = true))
        assertTrue(about.contains("R.raw.lucent_player_license"))
        assertTrue(appFile("src/main/res/raw/lucent_player_license.txt").readText().startsWith("MIT + NO CLAUDE License (MITNC-1.0)"))
        assertTrue(about.contains("LucentSection(\"界面与技术\")"))
    }

    @Test fun compactSettingsMergesMusicAndPersonalizationAndOmitsNoise() {
        val settings = appFile("src/main/java/com/lucent/player/SettingsScreens.kt").readText()
        val home = settings.substringAfter("fun SettingsHome(")
            .substringBefore("fun LibrarySettingsPage(")
        val group = home.substringAfter("LucentSection(\"偏好与功能\")")
            .substringBefore("LucentSection(\"隐私与安全\")")
        assertTrue(group.contains("LucentRow(\"个性化\""))
        assertTrue(group.contains("LucentRow(\"音乐播放器\""))
        assertTrue(group.contains("LucentRow(\"媒体库\""))
        for (title in listOf("存储设置", "缓存管理", "本地备份与迁移")) assertFalse(settings.contains(title))
        val activity = appFile("src/main/java/com/lucent/player/MainActivity.kt").readText()
        assertTrue(activity.contains("names = listOf(\"属性\", \"删除\")"))
        assertFalse(activity.contains("onSave ="))
        assertFalse(activity.contains("POST_NOTIFICATIONS"))
        assertFalse(group.contains("LucentSection(\"音乐播放\")"))
        assertFalse(home.contains("主题、字体与图库布局"))
        assertFalse(home.contains("GreenMusic 风格播放器"))
        assertTrue(settings.contains("verticalArrangement = Arrangement.spacedBy(12.dp)"))
        val primitive = listOf(
            File("src/main/java/dev/chengeeker/lucent/review/SettingsPrimitives.kt"),
            File("lucent-ui/src/main/java/dev/chengeeker/lucent/review/SettingsPrimitives.kt"),
            File("../lucent-ui/src/main/java/dev/chengeeker/lucent/review/SettingsPrimitives.kt"),
        ).first { it.isFile }.readText()
        assertTrue(primitive.contains("bottom = 6.dp"))
        assertTrue(primitive.contains("Spacer(Modifier.height(8.dp))"))
    }

    @Test fun tabLayoutIsConfiguredAlongsideMediaTypes() {
        val settings = appFile("src/main/java/com/lucent/player/SettingsScreens.kt").readText()
        val mediaTypes = settings.substringAfter("fun MediaTypesPage(").substringBefore("fun FolderRulesPage(")
        assertTrue(mediaTypes.contains("prefs.setMediaEnabled"))
        assertTrue(mediaTypes.contains("title = \"底栏布局\""))
        assertTrue(mediaTypes.contains("prefs.updateTabLayout"))
        assertTrue(mediaTypes.contains("FlowRow("))
        assertTrue(mediaTypes.contains("softWrap = false"))
        assertFalse(mediaTypes.contains("当前："))
        assertEquals(1, Regex("prefs\\.updateTabLayout").findAll(settings).count())
    }

    @Test fun releaseVersionMatchesCurrentSource() {
        val path = listOf(File("build.gradle.kts"), File("app/build.gradle.kts")).first {
            it.isFile && it.readText().contains("applicationId = \"com.lucent.player\"")
        }
        val build = path.readText()
        assertTrue(build.contains("versionCode = ${BuildConfig.VERSION_CODE}; versionName = \"${BuildConfig.VERSION_NAME}\""))
        val screen = appFile("src/main/java/com/lucent/player/SettingsScreens.kt").readText()
        val entries = listOf("检查更新", "开放源代码许可", "隐私政策", "关于应用")
        val positions = entries.map { screen.indexOf("\"$it\"") }
        assertTrue(positions.first() >= 0 && positions.zipWithNext().all { (a, b) -> a < b })
    }
}
