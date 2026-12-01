package com.lucent.player

import android.os.Build
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
            LucentRow("个性化", icon = Icons.Outlined.Palette, onClick = { open("appearance") })
            LucentRow("音乐播放器", icon = Icons.Outlined.LibraryMusic, onClick = { open("musicSettings") })
        }
        LucentSection("存储") {
            LucentRow("媒体库", if (access.full) "权限与已屏蔽的文件夹" else "管理媒体读取权限和文件夹屏蔽",
                Icons.Outlined.Collections, onClick = { open("library") })
            LucentRow("存储设置", icon = Icons.Outlined.Download, onClick = { open("storage") })
            LucentRow("缓存管理", icon = Icons.Outlined.CleaningServices, onClick = { open("cache") })
            LucentRow("本地备份与迁移", icon = Icons.Outlined.Save, onClick = { open("backup") })
        }
        LucentSection("隐私与安全") {
            LucentRow("应用锁", if (remember(revision) { lock.enabled }) "已开启" else "未开启", Icons.Outlined.Lock, onClick = { open("lock") })
            LucentToggle("截图保护", prefs.privacy, prefs::updatePrivacy, "禁止截图及最近任务预览")
        }
        LucentSection("关于与支持") { LucentRow("关于 Lucent Player", icon = Icons.Outlined.Info, onClick = { open("about") }) }
    }
}

@Composable
internal fun LibrarySettingsPage(
    prefs: AlbumPreferences,
    access: MediaAccess,
    folders: List<String>,
    onBack: () -> Unit,
    authorize: () -> Unit,
    systemSettings: () -> Unit,
    report: (String) -> Unit,
) {
    val blocked = prefs.blockedFolders
    val candidates = remember(folders, blocked) { folders.filterNot { isFolderBlocked(it, blocked) } }
    fun toggle(folder: String, hide: Boolean) {
        runCatching { prefs.setMediaFolderBlocked(folder, hide) }
            .onFailure { report("无法保存文件夹屏蔽设置，请重试。") }
    }
    BackdropHost(overlay = { LucentHeader("媒体库", onBack) }) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 72.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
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
            }
            item {
                Text("被屏蔽的文件夹及其子文件夹会从相册和音乐库隐藏。", Modifier.padding(horizontal = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (blocked.isNotEmpty()) {
                item { Text("已屏蔽", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleSmall) }
                items(blocked.sorted(), key = { "blocked:$it" }) { folder ->
                    LucentCard {
                        LucentRow(mediaFolderTitle(folder), "${mediaStorageTitle(folder)} · 取消屏蔽",
                            Icons.Outlined.VisibilityOff, onClick = { toggle(folder, false) })
                    }
                }
            }
            item { Text("可屏蔽的文件夹", Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleSmall) }
            if (candidates.isEmpty()) item {
                Text("没有可屏蔽的文件夹", Modifier.padding(horizontal = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(candidates, key = { "available:$it" }) { folder ->
                LucentCard {
                    LucentRow(mediaFolderTitle(folder), mediaStorageTitle(folder),
                        Icons.Outlined.FolderOpen, onClick = { toggle(folder, true) })
                }
            }
        }
    }
}

private fun mediaStorageTitle(folder: String): String =
    when (val volume = folder.substringBefore(':')) {
        "external_primary", "external" -> "内部共享存储"
        else -> "存储卷 $volume"
    }

@Composable
fun StorageSettingsPage(prefs: AlbumPreferences, onBack: () -> Unit, report: (String) -> Unit) {
    val context = LocalContext.current
    var choosing by remember { mutableStateOf<MediaSaveKind?>(null) }
    val resolver = context.contentResolver
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    val choose = rememberLauncherForActivityResult(LocalFolderPicker()) { uri ->
        val kind = choosing
        choosing = null
        if (uri != null && kind != null) runCatching {
            resolver.takePersistableUriPermission(uri, flags)
            val before = prefs.treeFor(kind)
            prefs.updateMediaDownloadTree(kind, uri.toString())
            // One SAF grant may be shared by several categories. Do not
            // revoke it until *none* of them still reference that URI.
            if (before.isNotBlank() && before != uri.toString() &&
                !prefs.isTreeStillUsed(before)) {
                runCatching { resolver.releasePersistableUriPermission(Uri.parse(before), flags) }
            }
        }.onFailure { report("未获得" + kind.label + "目录的写入权限，请重新选择。") }
    }
    SettingsScaffold("存储设置", onBack) {
        LucentSection("保存位置") {
            MediaSaveKind.entries.forEach { kind ->
                val saved = prefs.treeFor(kind)
                LucentRow(
                    kind.label + "保存目录",
                    if (saved.isBlank()) "未选择，单个文件保存时可以手动选择"
                    else Uri.parse(saved).lastPathSegment ?: "已选择系统授权目录",
                    Icons.Outlined.FolderOpen,
                    onClick = { choosing = kind; choose.launch(null) },
                )
                if (saved.isNotBlank()) {
                    LucentRow("清除" + kind.label + "目录", icon = Icons.Outlined.Close,
                        onClick = {
                            prefs.updateMediaDownloadTree(kind, "")
                            if (!prefs.isTreeStillUsed(saved)) {
                                runCatching { resolver.releasePersistableUriPermission(Uri.parse(saved), flags) }
                            }
                        })
                }
            }
        }
        Text("批量保存需为相应媒体类型设置目录；图片、视频和音乐分别保存。目录授权不会随设置备份迁移。",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SettingsBackupPage(prefs: AlbumPreferences, locked: Boolean, onBack: () -> Unit, report: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val contents = prefs.exportSettings()
            scope.launch {
                val result = runCatching { withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(contents.toByteArray(Charsets.UTF_8)) } ?: error("无法写入文件")
                } }
                report(result.fold({ "设置已导出" }, { "导出失败，请重试" }))
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(4096)
                    while (true) {
                        val count = input.read(buffer); if (count < 0) break
                        require(out.size() + count <= 64 * 1024) { "设置文件过大" }; out.write(buffer, 0, count)
                    }
                    out.toString("UTF-8").also { org.json.JSONObject(it) }
                } ?: error("无法读取文件")
            } }
            result.onSuccess { pending = it }.onFailure { report("无法读取设置文件，请检查文件格式。") }
        }
    }
    SettingsScaffold("本地备份与迁移", onBack) {
        LucentSection("安全设置备份") {
            LucentRow("导出设置", "保存外观、布局和缓存偏好", Icons.Outlined.Upload, onClick = { export.launch("LucentPlayer-settings.json") })
            LucentRow("恢复设置", "从本地文件恢复偏好", Icons.Outlined.Download, onClick = { import.launch(arrayOf("application/json", "text/plain")) })
        }
        LucentCard { Text("备份包含外观和播放偏好。文件夹屏蔽、系统授权、应用锁和桌面图标记录在当前设备。", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    pending?.takeIf { !locked }?.let { text ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("恢复设置？") },
            text = { Text("将覆盖当前的外观、布局和缓存偏好；连接和应用锁保持不变。") },
            confirmButton = { TextButton(onClick = hapticClick {
                val result = runCatching { prefs.importSettings(text) }; pending = null
                report(result.fold({ "设置已恢复" }, { "设置文件无效，原有设置未更改。" }))
            }) { Text("恢复") } }, dismissButton = { TextButton(onClick = hapticClick { pending = null }) { Text("取消") } })
    }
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

@OptIn(coil.annotation.ExperimentalCoilApi::class)
@Composable
fun CacheSettingsPage(prefs: AlbumPreferences, locked: Boolean, onBack: () -> Unit, onClear: ((Boolean) -> Unit) -> Unit) {
    val context = LocalContext.current
    var bytes by remember { mutableLongStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    var threshold by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { bytes = withContext(Dispatchers.IO) {
        val coilBytes = coil.Coil.imageLoader(context).diskCache?.size ?: 0L
        val originals = context.cacheDir.resolve("gallery-originals").listFiles()
            ?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
        coilBytes + originals
    } }
    SettingsScaffold("缓存管理", onBack) {
        LucentSection("图片缓存") {
            LucentRow("当前占用", "${bytes / 1024 / 1024} MiB，含原图缓存", Icons.Outlined.FolderOpen)
            LucentRow("清理图片缓存", "不删除服务器文件和已下载的图片", Icons.Outlined.DeleteSweep, onClick = { confirm = true })
            LucentRow("启动时自动清理阈值", if (prefs.cacheThreshold == 0) "关闭" else "${prefs.cacheThreshold} MiB", onClick = { threshold = true })
        }
    }
    if (threshold && !locked) AlertDialog(onDismissRequest = { threshold = false }, title = { Text("启动时自动清理阈值") }, text = {
        Column { listOf(0, 16, 64, 256, 512, 1024).forEach { value ->
            LucentOptionRow(if (value == 0) "关闭" else "$value MiB",
                selected = prefs.cacheThreshold == value,
            ) { prefs.updateCacheThreshold(value); threshold = false }
        } }
    }, confirmButton = { TextButton(onClick = hapticClick { threshold = false }) { Text("取消") } })
    if (confirm && !locked) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清理图片缓存？") },
        text = { Text("仅清理应用临时文件。") },
        confirmButton = { TextButton(onClick = hapticClick { confirm = false; onClear { success -> if (success) bytes = 0 } }) { Text("清理") } },
        dismissButton = { TextButton(onClick = hapticClick { confirm = false }) { Text("取消") } })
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
        LucentCard { Text("启用生物识别后，也可以使用设备锁屏验证。应用锁保护访问界面，不加密缓存和已下载的图片。", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (setup && !locked) PinSetupDialog(lock, { setup = false }, { setup = false; report("PIN 码已保存") })
    if (pending != null && !locked) AuthenticationDialog(lock, activity, onDismiss = { pending = null }, onVerified = {
        val action = pending; pending = null; action?.invoke()
    })
}
