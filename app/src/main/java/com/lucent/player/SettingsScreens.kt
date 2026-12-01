package com.lucent.player

import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*
import dev.chengeeker.lucent.review.AppearanceModes
import dev.chengeeker.lucent.review.AppearancePalette
import dev.chengeeker.lucent.review.FontSizeSetting
import dev.chengeeker.lucent.review.FontWeightSetting
import dev.chengeeker.lucent.review.NavigationGlassChoice
import dev.chengeeker.lucent.review.SettingsTile
import dev.chengeeker.lucent.review.hapticClick
import kotlin.math.roundToInt

@Composable
private fun SettingsScaffold(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackdropHost(overlay = { LucentHeader(title, onBack) }) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 72.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun SettingsHome(prefs: AlbumPreferences, access: MediaAccess, lock: AppLock, onBack: () -> Unit, open: (String) -> Unit) {
    val revision = lock.revision
    SettingsScaffold("设置", onBack) {
        // Personalisation and music belong to one concise action group.
        LucentSection("偏好与功能") {
            LucentRow("默认打开位置", prefs.defaultTab.label, Icons.Outlined.Home, onClick = { open("defaultTab") })
            LucentRow("个性化", icon = Icons.Outlined.Palette, onClick = { open("appearance") })
            LucentRow("音乐播放器", icon = Icons.Outlined.LibraryMusic, onClick = { open("musicSettings") })
            LucentRow("媒体库", if (access.full) "媒体权限和文件夹规则" else "管理授权和文件夹规则",
                Icons.Outlined.Collections, onClick = { open("library") })
        }
        LucentSection("隐私与安全") {
            LucentRow("应用锁", if (remember(revision) { lock.enabled }) "已开启" else "未开启", Icons.Outlined.Lock, onClick = { open("lock") })
            LucentToggle("截图保护", prefs.privacy, prefs::updatePrivacy, "禁止截图及最近任务预览")
        }
        LucentSection("关于与支持") { LucentRow("关于 Lucent Player", icon = Icons.Outlined.Info, onClick = { open("about") }) }
    }
}

@Composable
internal fun DefaultTabSettingsPage(prefs: AlbumPreferences, onBack: () -> Unit) {
    SettingsScaffold("默认打开位置", onBack) {
        LucentSection("启动时显示") {
            LibraryTab.entries.forEach { tab ->
                LucentOptionRow(tab.label, selected = prefs.defaultTab == tab) {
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
    onRules: (MediaKind) -> Unit,
) {
    SettingsScaffold("媒体库", onBack) {
        LucentSection("系统权限") {
            val photos = when {
                access.images && access.videos -> "照片和视频已授权"
                access.selectedVisual -> "部分照片或视频已授权"
                access.images -> "仅照片已授权"
                access.videos -> "仅视频已授权"
                else -> "照片和视频未授权"
            }
            LucentRow("媒体读取权限", photos + if (access.audio) " · 音频已授权" else " · 音频未授权",
                Icons.Outlined.PermMedia)
            if (!access.full) LucentRow("更改媒体授权", icon = Icons.Outlined.LockOpen, onClick = authorize)
            LucentRow("系统权限设置", icon = Icons.Outlined.Settings, onClick = systemSettings)
        }
        LucentSection("文件夹规则") {
            MediaKind.entries.forEach { kind ->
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
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 72.dp, bottom = 32.dp),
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
        LucentSection("图库布局") {
            LucentRow("文件夹每行显示数量", "${prefs.folderColumns} 列", Icons.Outlined.Folder, onClick = { open("folderColumns") })
            LucentRow("图片与视频每行显示数量", "${prefs.columns} 列", Icons.Outlined.GridView, onClick = { open("columns") })
            LucentToggle("显示文件名称", prefs.showMediaNames, prefs::updateShowMediaNames,
                "图片和视频使用封面 + 文件名卡片；1～3 列生效，4～5 列自动隐藏名称")
            if (prefs.showMediaNames) {
                LucentToggle("精简文件名称", prefs.compactMediaNames, prefs::updateCompactMediaNames,
                    "隐藏常见截图及微信图片前缀和媒体扩展名，仅改变显示内容")
            }
        }
        LucentSection("显示效果") {
            LucentToggle("使用液态玻璃效果", style.glass, { prefs.updateStyle(style.copy(glass = it)) }, "应用于图片查看器和悬浮操作栏")
            if (style.glass && !locked) NavigationGlassChoice(style.translucent, hapticsEnabled = style.haptics) { prefs.updateStyle(style.copy(translucent = it)) }
        }
        LucentSection("应用图标") { LucentRow("应用图标", icon = Icons.Outlined.AppShortcut, onClick = { open("icons") }) }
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
            (1..5).forEach { value ->
                LucentOptionRow("$value 列",
                    selected = (if (folder) prefs.folderColumns else prefs.columns) == value,
                ) {
                    if (folder) prefs.updateFolderColumns(value) else prefs.updateColumns(value)
                }
            }
        }
    }
}

@Composable
fun IconSettingsPage(prefs: AlbumPreferences, onBack: () -> Unit, report: (String) -> Unit) {
    SettingsScaffold("应用图标", onBack) {
        LucentSection("当前图标") {
            // All historical launcher aliases share this single brand mark.
            SettingsTile(
                headlineContent = { Text("Lucent Player", style = MaterialTheme.typography.titleMedium) },
                leadingContent = {
                    Image(
                        painter = painterResource(R.drawable.lucent_player_icon),
                        contentDescription = "Lucent Player 当前应用图标",
                        modifier = Modifier.size(56.dp),
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    )
                },
            )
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
