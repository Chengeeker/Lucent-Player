package com.lucent.player

import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*
import dev.chengeeker.lucent.review.AppearanceModes
import dev.chengeeker.lucent.review.AppearancePalette
import dev.chengeeker.lucent.review.FontSizeSetting
import dev.chengeeker.lucent.review.FontWeightSetting
import dev.chengeeker.lucent.review.NavigationGlassChoice
import dev.chengeeker.lucent.review.ReviewRoute
import dev.chengeeker.lucent.review.hapticClick
import kotlin.math.roundToInt

internal val AlbumPreferences.canChooseStartPage: Boolean
    get() = if (pureMusic) MusicDestination.entries.size > 1 else visibleTabs.size > 1

internal val AlbumPreferences.canChooseTabLayout: Boolean
    get() = enabledMedia.containsAll(LibraryTab.MIXED.kinds)

internal val AlbumPreferences.canManageMusic: Boolean
    get() = MediaKind.AUDIO in enabledMedia || lyricOptions.tree != null

internal val LocalSettingsMiniVisible = compositionLocalOf { false }

// A font or display-scale change can recreate the activity while the user is in settings.
// PageStack uses these keys to restore scroll and expanded rows. Never save an in-flight back gesture.
internal val settingsStackSaver = listSaver<SnapshotStateList<ReviewRoute>, Any>(
    save = { routes -> routes.flatMap { listOf(it.key, it.name) } },
    restore = { entries ->
        entries.chunked(2) { (key, name) -> ReviewRoute(key as Long, name as String) }.toMutableStateList()
    },
)

internal fun mediaPermissionSummary(enabled: Set<MediaKind>, access: MediaAccess): String =
    MediaKind.entries.filter { it in enabled || access.canRead(it) }.joinToString(" · ") { kind ->
        val status = when {
            access.hasFullAccess(kind) -> "已授权"
            access.canRead(kind) -> "部分授权"
            else -> "未授权"
        }
        kind.label + status + if (kind in enabled) "" else "（未显示）"
    }

@Composable
private fun SettingsScaffold(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackdropHost(overlay = { LucentHeader(title, onBack) }) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 72.dp, bottom = musicSettingsBottomPadding(LocalSettingsMiniVisible.current)),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun SettingsHome(
    prefs: AlbumPreferences, lock: AppLock, onBack: () -> Unit, open: (String) -> Unit,
    visibleMusic: List<LocalMedia>,
) {
    val revision = lock.revision
    val appInfo = dev.chengeeker.appinfo.rememberAppInfo(dev.chengeeker.lucent.review.reviewPulse())
    SettingsScaffold("设置", onBack) {
        // Personalisation and music belong to one concise action group.
        LucentSection("偏好与功能") {
            if (prefs.canChooseStartPage) {
                LucentRow("默认打开位置", if (prefs.pureMusic) prefs.musicStart.label(prefs.musicShortcut) else prefs.effectiveDefaultTab.label,
                    Icons.Outlined.Home, onClick = { open("defaultTab") })
            }
            LucentRow("个性化", icon = Icons.Outlined.Palette, onClick = { open("appearance") })
            if (prefs.canManageMusic) {
                if (MediaKind.AUDIO in prefs.enabledMedia) {
                    LucentRow("音乐播放器", icon = Icons.Outlined.LibraryMusic, onClick = { open("musicSettings") })
                } else {
                    StopUsingLyricDirectory(prefs)
                }
            }
            LucentRow("媒体库", "显示内容、文件夹规则和权限",
                Icons.Outlined.Collections, onClick = { open("library") })
        }
        LucentSection("隐私与安全") {
            LucentRow("应用锁", if (remember(revision) { lock.enabled }) "已开启" else "未开启", Icons.Outlined.Lock, onClick = { open("lock") })
            LucentToggle("截图保护", prefs.privacy, prefs::updatePrivacy, "禁止截图及最近任务预览")
            UnavailableMusicHistory(prefs, visibleMusic)
        }
        LucentSection("关于与支持") {
            LucentRow("检查更新", icon = Icons.Outlined.SystemUpdate, onClick = appInfo.check)
            LucentRow("开放源代码许可", icon = Icons.Outlined.Description, onClick = appInfo.licenses)
            LucentRow("隐私政策", icon = Icons.Outlined.PrivacyTip, onClick = appInfo.privacy)
            LucentRow("关于应用", icon = Icons.Outlined.Info, onClick = { open("about") })
        }
    }
}

// Normally these actions live on the two lists. Keep them reachable if a list
// is inaccessible, without disclosing a hidden song or adding a new preference.
@Composable
private fun UnavailableMusicHistory(prefs: AlbumPreferences, visibleMusic: List<LocalMedia>) {
    val recent = prefs.recentSongs
    val counts = prefs.playCounts
    val recentHidden = remember(recent, visibleMusic) {
        val urls = recent.toHashSet()
        urls.isNotEmpty() && visibleMusic.none { it.url in urls }
    }
    val countsHidden = remember(counts, visibleMusic) {
        counts.isNotEmpty() && visibleMusic.none { it.url in counts }
    }
    if (!recentHidden && !countsHidden) return
    var clearCounts by remember { mutableStateOf<Boolean?>(null) }
    MusicDisclosure("本机听歌记录", "管理当前曲库中看不到的记录") {
        if (recentHidden) LucentRow("清空最近播放", onClick = { clearCounts = false })
        if (countsHidden) LucentRow("清空播放次数", onClick = { clearCounts = true })
    }
    clearCounts?.let { top -> ClearMusicHistoryDialog(prefs, top) { clearCounts = null } }
}

@Composable
internal fun DefaultTabSettingsPage(prefs: AlbumPreferences, onBack: () -> Unit) {
    SettingsScaffold("默认打开位置", onBack) {
        LucentSection("启动时显示") {
            if (prefs.pureMusic) MusicDestination.entries.forEach { destination ->
                LucentOptionRow(destination.label(prefs.musicShortcut), selected = prefs.musicStart == destination) {
                    prefs.updateMusicStart(destination)
                }
            } else prefs.visibleTabs.forEach { tab ->
                LucentOptionRow(tab.label, selected = prefs.effectiveDefaultTab == tab) {
                    prefs.updateDefaultTab(tab)
                }
            }
        }
    }
}

@Composable
internal fun LibrarySettingsPage(
    prefs: AlbumPreferences,
    access: MediaAccess,
    onBack: () -> Unit,
    authorize: () -> Unit,
    systemSettings: () -> Unit,
    onMediaTypes: () -> Unit,
    onRules: (MediaKind) -> Unit,
) {
    SettingsScaffold("媒体库", onBack) {
        val enabledKinds = MediaKind.entries.filter { it in prefs.enabledMedia }
        LucentCard {
            val types = enabledKinds.joinToString("、") { it.label }
            val summary = when {
                prefs.pureMusic -> "音乐专属模式"
                prefs.musicOnly -> "音乐 · 歌曲列表"
                prefs.canChooseTabLayout -> "$types · ${prefs.tabLayout.label}"
                else -> types
            }
            LucentRow("显示内容", summary, Icons.Outlined.PermMedia, onClick = onMediaTypes)
        }
        LucentSection("文件夹规则") {
            enabledKinds.forEach { kind ->
                val rules = prefs.mediaFolderRules.getValue(kind)
                val icon = when (kind) {
                    MediaKind.IMAGE -> Icons.Outlined.Photo
                    MediaKind.VIDEO -> Icons.Outlined.VideoLibrary
                    MediaKind.AUDIO -> Icons.Outlined.LibraryMusic
                }
                LucentRow(kind.label, "${rules.mode.label} · ${rules.activeFolders.size} 个目录", icon,
                    onClick = { onRules(kind) })
            }
        }
        LucentSection("系统权限") {
            val summary = mediaPermissionSummary(prefs.enabledMedia, access)
            LucentRow("媒体读取权限", summary, Icons.Outlined.PermMedia)
            if (prefs.enabledMedia.any { !access.hasFullAccess(it) })
                LucentRow("更改媒体授权", icon = Icons.Outlined.LockOpen, onClick = authorize)
            LucentRow("系统权限设置", icon = Icons.Outlined.Settings, onClick = systemSettings)
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun MediaTypesPage(prefs: AlbumPreferences, onBack: () -> Unit, report: (String) -> Unit) {
    SettingsScaffold("显示内容", onBack) {
        LucentSection("媒体类型") {
            MediaKind.entries.forEach { kind ->
                val enabled = kind in prefs.enabledMedia
                val last = enabled && prefs.enabledMedia.size == 1
                LucentToggle(kind.label, enabled, onChange = { show ->
                    runCatching { prefs.setMediaEnabled(kind, show) }
                        .onFailure { report("无法保存显示内容，请重试。") }
                }, subtitle = if (last) "至少保留一种媒体类型" else null, enabled = !last)
            }
        }
        Text(if (prefs.musicOnly) "重新开启图片或视频会返回普通媒体库。"
            else "只保留音乐可开启音乐专属模式。关闭的类型会保留文件夹规则和原有授权。",
            Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
        if (prefs.musicOnly) {
            LucentSection("音乐体验") {
                LucentToggle("音乐专属模式", prefs.pureMusic, onChange = { enabled ->
                    runCatching { prefs.updatePureMusic(enabled) }
                        .onFailure { report("无法保存音乐专属模式设置，请重试。") }
                }, subtitle = "启用音乐首页、曲库和自选底栏入口。听歌记录只存本机。",
                    icon = Icons.Outlined.Headphones)
                if (prefs.pureMusic && !LocalLyricsLocked.current) {
                    LucentChoiceRow(
                        title = "悬浮底栏第三项",
                        value = prefs.musicShortcut,
                        icon = Icons.Outlined.ViewWeek,
                        options = musicShortcutOptions.map { LucentChoice(it, it.label) },
                        onSelect = { section ->
                            runCatching { prefs.updateMusicShortcut(section) }
                                .onFailure { report("无法保存底栏入口，请重试。") }
                        },
                    )
                }
            }
        } else if (prefs.canChooseTabLayout && !LocalLyricsLocked.current) LucentSection("底栏入口") {
            LucentChoiceRow(
                title = "底栏布局",
                value = prefs.tabLayout,
                icon = Icons.Outlined.ViewWeek,
                options = LibraryTabLayout.entries.map { LucentChoice(it, it.label) },
                onSelect = { layout ->
                    runCatching { prefs.updateTabLayout(layout) }
                        .onFailure { report("无法保存底栏布局，请重试。") }
                },
                optionContent = { layout ->
                    val tabs = libraryTabs(prefs.enabledMedia, layout)
                    if (tabs.size == 1) {
                        Text("直接进入${tabs.single().label}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        tabs.forEach { tab ->
                            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                                Text(tab.label, Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelMedium, softWrap = false, maxLines = 1,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                },
            )
        }
    }
}

@Composable
internal fun FolderRulesPage(prefs: AlbumPreferences, kind: MediaKind, locked: Boolean, onBack: () -> Unit,
    report: (String) -> Unit) {
    val rules = prefs.mediaFolderRules.getValue(kind)
    val mode = rules.mode
    var pendingFolder by rememberSaveable { mutableStateOf<String?>(null) }
    val chooseFolder = rememberLauncherForActivityResult(LocalFolderPicker()) { uri ->
        if (uri != null) {
            val folder = blockedFolderFromPicker(uri)
            when {
                folder == null -> report("请选择内部存储或 SD 卡中的文件夹。")
                isFolderListed(folder, rules.activeFolders) -> report("此文件夹已在当前${mode.label}范围内。")
                else -> pendingFolder = folder
            }
        }
    }
    fun update(folder: String, included: Boolean) {
        runCatching { prefs.setListedFolder(kind, mode, folder, included) }
            .onFailure { report("无法保存文件夹规则，请重试。") }
    }
    BackdropHost(overlay = { LucentHeader("${kind.label}文件夹规则", onBack) }) {
        LazyColumn(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 72.dp,
                bottom = musicSettingsBottomPadding(LocalSettingsMiniVisible.current)),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                LucentSection("显示模式") {
                    FolderListMode.entries.forEach { option ->
                        val title = when (option) {
                            FolderListMode.BLACKLIST -> "黑名单 · 隐藏所选目录"
                            FolderListMode.WHITELIST -> "白名单 · 只显示所选目录"
                        }
                        LucentOptionRow(title, selected = mode == option) {
                            runCatching { prefs.changeFolderListMode(kind, option) }
                                .onFailure { report("无法切换显示模式，请重试。") }
                        }
                    }
                }
            }
            item {
                LucentSection(mode.label) {
                    LucentRow("添加文件夹", "规则同时适用于子文件夹", Icons.Outlined.FolderOpen, onClick = {
                        val start = DocumentsContract.buildDocumentUri(STORAGE_DOCUMENTS_AUTHORITY, "primary:")
                        runCatching { chooseFolder.launch(start) }
                            .onFailure { report("无法打开系统文件管理器。") }
                    })
                    if (rules.activeFolders.isEmpty() && mode == FolderListMode.WHITELIST) {
                        Text("白名单为空，暂不显示任何${kind.label}。",
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            items(rules.activeFolders.sorted(), key = { it }) { folder ->
                LucentCard {
                    LucentRow(mediaFolderTitle(folder), "${mediaStorageTitle(folder)} · 从${mode.label}移除",
                        Icons.Outlined.Close, onClick = { update(folder, false) })
                }
            }
        }
    }
    pendingFolder?.takeUnless { locked }?.let { folder ->
        AlertDialog(
            onDismissRequest = { pendingFolder = null },
            title = { Text("将「${mediaFolderTitle(folder)}」加入${mode.label}") },
            confirmButton = { TextButton(onClick = hapticClick {
                update(folder, true)
                pendingFolder = null
            }) { Text("保存") } },
            dismissButton = {
                TextButton(onClick = hapticClick { pendingFolder = null }) { Text("取消") }
            },
        )
    }
}

private fun mediaStorageTitle(folder: String): String =
    when (val volume = folder.substringBefore(':')) {
        "external_primary", "external" -> "内部共享存储"
        else -> "存储卷 $volume"
    }

@Composable
fun AppearancePage(prefs: AlbumPreferences, locked: Boolean, onBack: () -> Unit, open: (String) -> Unit) {
    val style = prefs.style
    val modes = listOf("system", "light", "dark")
    SettingsScaffold("个性化", onBack) {
        AppearanceModes(modes.indexOf(style.mode).coerceAtLeast(0), { prefs.updateStyle(style.copy(mode = modes[it])) }, style.black, { prefs.updateStyle(style.copy(black = it)) })
        AppearancePalette(style.dynamic, { prefs.updateStyle(style.copy(dynamic = it)) }, style.seed, { prefs.updateStyle(style.copy(seed = it)) })
        FontWeightSetting(style.customWeight, style.weight * 100, "Lucent Player", hapticsEnabled = style.haptics,
            onReset = { prefs.updateStyle(style.copy(customWeight = false)) }, onCommit = { prefs.updateStyle(style.copy(weight = it / 100, customWeight = true)) })
        FontSizeSetting(style.font, onCommit = { prefs.updateStyle(style.copy(font = it)) })
        if (!prefs.musicOnly) LucentSection("图库布局") {
            LucentRow("文件夹每行显示数量", columnChoiceLabel(prefs.folderColumns), Icons.Outlined.Folder, onClick = { open("folderColumns") })
            LucentRow("图片与视频每行显示数量", columnChoiceLabel(prefs.columns), Icons.Outlined.GridView, onClick = { open("columns") })
            LucentToggle("显示文件名称", prefs.showMediaNames, prefs::updateShowMediaNames,
                "图片和视频使用封面 + 文件名卡片；1～3 列生效，4～5 列自动隐藏名称")
            if (prefs.showMediaNames) {
                LucentToggle("精简文件名称", prefs.compactMediaNames, prefs::updateCompactMediaNames,
                    "隐藏常见截图及微信图片前缀和媒体扩展名，仅改变显示内容")
            }
        }
        LucentSection("显示效果") {
            LucentToggle("使用液态玻璃效果", style.glass, { prefs.updateStyle(style.copy(glass = it)) },
                if (prefs.musicOnly) "用于顶栏、菜单、歌曲卡片和悬浮底栏" else "用于顶栏、菜单、图片查看器和悬浮底栏")
            if (style.glass && !locked) NavigationGlassChoice(style.translucent, hapticsEnabled = style.haptics) { prefs.updateStyle(style.copy(translucent = it)) }
        }
        LucentSection("屏幕显示") { LucentRow("屏幕帧率设置", if (prefs.refresh == 0) "系统默认" else "${prefs.refresh} Hz", Icons.Outlined.Speed, onClick = { open("refresh") }) }
        LucentSection("手势与动效") {
            LucentToggle("界面动画", style.motion, { prefs.updateStyle(style.copy(motion = it)) }, "跟随系统动画设置")
            if (Build.VERSION.SDK_INT >= 34) LucentToggle("可预测性返回", prefs.predictive, prefs::updatePredictive, "返回手势预览上一页")
        }
        LucentSection("触感与震动") { LucentToggle("触感与震动反馈", style.haptics, { prefs.updateStyle(style.copy(haptics = it)) }, "点击和指定手势时提供反馈") }
    }
}

@Composable
fun ColumnsPage(prefs: AlbumPreferences, folder: Boolean, onBack: () -> Unit) {
    SettingsScaffold(if (folder) "文件夹每行显示数量" else "图片与视频每行显示数量", onBack) {
        LucentSection(if (folder) "文件夹列数" else "媒体列数") {
            (0..5).forEach { value ->
                LucentOptionRow(columnChoiceLabel(value),
                    selected = (if (folder) prefs.folderColumns else prefs.columns) == value,
                ) {
                    if (folder) prefs.updateFolderColumns(value) else prefs.updateColumns(value)
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
fun RefreshSettingsPage(prefs: AlbumPreferences, activity: MainActivity, onBack: () -> Unit) {
    val rates = remember { activity.windowManager.defaultDisplay.supportedModes.map { it.refreshRate.roundToInt() }.filter { it > 0 }.distinct().sorted() }
    SettingsScaffold("屏幕帧率设置", onBack) {
        LucentSection("屏幕帧率") {
            (listOf(0) + rates).forEach { rate ->
                LucentOptionRow(if (rate == 0) "系统默认" else "$rate Hz",
                    selected = prefs.refresh == rate,
                ) { prefs.updateRefresh(rate) }
            }
        }
        Text("系统会根据设备状态决定实际刷新率。", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun AppLockSettingsPage(lock: AppLock, activity: MainActivity, locked: Boolean, onBack: () -> Unit, report: (String) -> Unit) {
    val revision = lock.revision
    val pinEnabled = remember(revision) { lock.pinEnabled }
    val bioEnabled = remember(revision) { lock.biometricEnabled }
    var setup by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun requireAuth(action: () -> Unit) { if (lock.enabled) pending = action else action() }
    SettingsScaffold("应用锁", onBack) {
        LucentSection("解锁方式") {
            LucentToggle("PIN 码解锁", pinEnabled, {
                requireAuth { if (pinEnabled) lock.disablePin() else setup = true }
            }, "使用 4–12 位数字解锁")
            if (pinEnabled) LucentRow("修改 PIN 码", onClick = { requireAuth { setup = true } })
            LucentToggle("生物识别解锁", bioEnabled, {
                requireAuth {
                    if (bioEnabled) lock.setBiometric(false)
                    else if (!activity.deviceCredentialAvailable()) report("请先在系统设置中启用设备锁屏。")
                    else activity.authenticateBiometric { success, error ->
                        if (success) lock.setBiometric(true) else if (error != null) report(error)
                    }
                }
            }, "使用设备支持的指纹或面容")
        }
        LucentCard { Text("启用生物识别后，也可以使用设备锁屏验证。应用锁仅保护应用内的访问界面。", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (setup && !locked) PinSetupDialog(lock, { setup = false }, { setup = false; report("PIN 码已保存") })
    if (pending != null && !locked) AuthenticationDialog(lock, activity, onDismiss = { pending = null }, onVerified = {
        val action = pending; pending = null; action?.invoke()
    })
}
