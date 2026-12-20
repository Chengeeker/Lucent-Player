package com.lucent.player

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.review.ReviewAlertDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class PhotoAction(val label: String) {
    MOVE("移动到图集"), COPY("复制到图集"), RENAME("重命名"), PDF("转为 PDF"), WALLPAPER("设为壁纸"),
}

private data class PhotoEdit(val action: PhotoAction, val item: LocalMedia,
    val target: PhotoAlbumTarget? = null, val name: String? = null) {
    val transfersSource get() = action == PhotoAction.MOVE && target?.needsTransfer(Uri.parse(item.url)) == true
}

@Composable
internal fun rememberPhotoActions(
    albums: List<MediaAlbum>,
    visible: Boolean,
    onChanged: (PhotoAction) -> Unit,
    onMessage: (String) -> Unit,
): (PhotoAction, LocalMedia) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var prompt by remember { mutableStateOf<PhotoEdit?>(null) }
    var creatingAlbum by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PhotoEdit?>(null) }
    var ready by remember { mutableStateOf(false) }
    var retried by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var choosingAlbum by remember { mutableStateOf<PhotoEdit?>(null) }
    var pdfSource by rememberSaveable { mutableStateOf<String?>(null) }

    fun finish(message: String) {
        pending = null
        ready = false
        retried = false
        busy = false
        onMessage(message)
    }

    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        val source = pdfSource
        pdfSource = null
        if (target != null && source != null) {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { exportPhotoPdf(context, Uri.parse(source), target) }
                    onMessage("PDF 已保存。")
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { onMessage("无法生成或保存 PDF，请检查照片和目标存储。") }
                finally { busy = false }
            }
        }
    }
    val writeConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK && pending != null) {
            retried = true
            ready = true
        } else finish("已取消修改，原照片仍在。")
    }
    val legacyConsent = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it && pending != null) ready = true else finish("未获得存储写入权限。")
    }
    val originalConsent = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it && pending != null) ready = true else finish("未获得读取原始照片的权限，已取消移动。")
    }

    fun submit(edit: PhotoEdit) {
        if (busy) return
        prompt = null
        creatingAlbum = false
        busy = true
        pending = edit
        try {
            when {
                Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED -> legacyConsent.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                Build.VERSION.SDK_INT >= 29 && edit.transfersSource && context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION)
                    != PackageManager.PERMISSION_GRANTED -> originalConsent.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
                else -> ready = true
            }
        } catch (_: Exception) { finish("无法发起照片操作，请重试。") }
    }

    val folderPicker = rememberLauncherForActivityResult(LocalFolderPicker()) { tree ->
        val edit = choosingAlbum
        choosingAlbum = null
        if (edit != null && tree != null) {
            val folder = if (tree.authority == STORAGE_DOCUMENTS_AUTHORITY) blockedFolderFromPicker(tree) else null
            if (folder != null && folder.substringAfter(':').isNotBlank())
                submit(edit.copy(target = PhotoAlbumTarget(folder, tree = tree)))
            else onMessage("请选择手机存储或存储卡中的本地图集目录。")
        } else if (edit != null) prompt = edit
    }

    fun chooseFolder(edit: PhotoEdit, initial: PhotoAlbumTarget? = null) {
        val initialDocument = initial?.let {
            val volume = if (it.volume == MediaStore.VOLUME_EXTERNAL_PRIMARY) "primary" else it.volume.uppercase(java.util.Locale.ROOT)
            DocumentsContract.buildDocumentUri(STORAGE_DOCUMENTS_AUTHORITY, "$volume:" + it.path.trimEnd('/'))
        }
        prompt = null
        choosingAlbum = edit
        try { folderPicker.launch(initialDocument) }
        catch (_: Exception) {
            choosingAlbum = null
            onMessage("无法打开系统目录选择器。")
        }
    }

    LaunchedEffect(ready, pending) {
        val edit = pending ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        try {
            val complete = withContext(Dispatchers.IO) {
                // Obtain write access before a transfer can leave a duplicate in the destination.
                if (Build.VERSION.SDK_INT >= 29 && edit.transfersSource && !retried) {
                    val uri = Uri.parse(edit.item.url)
                    context.contentResolver.openFileDescriptor(uri, "rw")?.close()
                        ?: throw PhotoOperationError("找不到要移动的照片。")
                }
                editPhotoFile(context, edit.item, edit.name, edit.target, edit.action == PhotoAction.MOVE)
            }
            onChanged(if (complete) edit.action else PhotoAction.COPY)
            finish(if (!complete) "目标照片已保存，原文件未删除。"
            else when (edit.action) {
                PhotoAction.MOVE -> "照片已移动到目标图集。"
                PhotoAction.COPY -> "照片已复制到目标图集。"
                else -> "已重命名。"
            })
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (denied: SecurityException) {
            if (retried || edit.action == PhotoAction.COPY) finish("无法访问照片或图集，请检查权限。")
            else {
                try {
                    val request = when {
                        Build.VERSION.SDK_INT >= 30 -> MediaStore.createWriteRequest(context.contentResolver,
                            listOf(Uri.parse(edit.item.url)))
                        Build.VERSION.SDK_INT == 29 && denied is RecoverableSecurityException ->
                            denied.userAction.actionIntent
                        else -> null
                    }
                    if (request == null) finish("系统未授予此照片的写入权限。")
                    else {
                        ready = false
                        writeConsent.launch(IntentSenderRequest.Builder(request.intentSender).build())
                    }
                } catch (_: Exception) { finish("无法请求系统写入授权。") }
            }
        } catch (error: PhotoOperationError) { finish(error.message.orEmpty()) }
        catch (_: Exception) { finish("操作失败，请检查文件、目标图集和可用存储空间。") }
    }

    prompt?.let { edit ->
        // Hide the dialog while locked, retaining this edit only until it is dismissed.
        val draft = remember(edit, creatingAlbum) {
            mutableStateOf(if (edit.action == PhotoAction.RENAME) edit.item.name.substringBeforeLast('.') else "")
        }
        val autofocus = remember(edit, creatingAlbum) { mutableStateOf(true) }
        if (!visible) return@let
        fun dismiss() { prompt = null; creatingAlbum = false }
        when (edit.action) {
            PhotoAction.MOVE, PhotoAction.COPY -> {
                if (creatingAlbum) PhotoNameDialog("新建图集", draft, autofocus, "", ::dismiss,
                    { it.trim().takeIf(::photoNamePart) }) { name ->
                    val volume = if (Build.VERSION.SDK_INT >= 29) MediaStore.VOLUME_EXTERNAL_PRIMARY else "external"
                    submit(edit.copy(target = PhotoAlbumTarget(mediaFolderKey(volume, "Pictures/$name"))))
                }
                else {
                    val sortedAlbums = remember(albums) { albums.sortedBy { it.name } }
                    AlertDialog(onDismissRequest = ::dismiss, title = { Text(edit.action.label) },
                        text = {
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                                item {
                                    TextButton(onClick = { creatingAlbum = true }) { Text("新建图集") }
                                    if (Build.VERSION.SDK_INT >= 29)
                                        TextButton(onClick = { chooseFolder(edit) }) { Text("选择其他文件夹") }
                                }
                                items(sortedAlbums, key = { it.folder }) { album ->
                                    TextButton(onClick = {
                                        val target = PhotoAlbumTarget(album.folder, album.cover.url)
                                        if (Build.VERSION.SDK_INT >= 29 && !isPhotoAlbumPath(target.path))
                                            chooseFolder(edit, target)
                                        else submit(edit.copy(target = target))
                                    }, modifier = Modifier.fillMaxWidth()) {
                                        Column(Modifier.fillMaxWidth()) {
                                            Text(album.name, style = MaterialTheme.typography.bodyLarge)
                                            Text(album.folder.substringAfter(':').trimEnd('/'),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }, confirmButton = { TextButton(onClick = ::dismiss) { Text("取消") } })
                }
            }
            PhotoAction.RENAME -> {
                val file = edit.item.name
                val suffix = file.substringAfterLast('.', "").takeIf(String::isNotEmpty)?.let { ".$it" }.orEmpty()
                PhotoNameDialog("重命名", draft, autofocus, suffix, ::dismiss,
                    { photoRenamedTo(file, it) }) { name -> submit(edit.copy(name = name)) }
            }
            PhotoAction.WALLPAPER -> {
                AlertDialog(onDismissRequest = ::dismiss, title = { Text("设为主屏幕壁纸") },
                    text = { Text("此设备未提供可用的系统裁切界面。要使用整张照片设置主屏幕壁纸吗？") },
                    dismissButton = { TextButton(onClick = ::dismiss) { Text("取消") } },
                    confirmButton = { TextButton(onClick = {
                        dismiss()
                        busy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val wallpaper = WallpaperManager.getInstance(context)
                                    check(wallpaper.isWallpaperSupported && wallpaper.isSetWallpaperAllowed)
                                    val bitmap = decodePhotoForExport(context, Uri.parse(edit.item.url))
                                    check(wallpaper.setBitmap(bitmap, null, true, WallpaperManager.FLAG_SYSTEM) > 0)
                                }
                                onMessage("已设置主屏幕壁纸。")
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { onMessage("无法设置壁纸，设备可能限制了此操作。") }
                            finally { busy = false }
                        }
                    }) { Text("设置") } })
            }
            PhotoAction.PDF -> Unit
        }
    }

    return { action, item ->
        if (busy || pdfSource != null || choosingAlbum != null) onMessage("请等待当前操作完成。")
        else when (action) {
            PhotoAction.PDF -> {
                pdfSource = item.url
                try { pdfPicker.launch(item.name.substringBeforeLast('.') + ".pdf") }
                catch (_: Exception) {
                    pdfSource = null
                    onMessage("无法打开系统文件保存器。")
                }
            }
            PhotoAction.WALLPAPER -> {
                val uri = Uri.parse(item.url)
                if (!launchWallpaperEditor(context, uri)) prompt = PhotoEdit(action, item)
            }
            else -> prompt = PhotoEdit(action, item)
        }
    }
}

private fun launchWallpaperEditor(context: Context, uri: Uri): Boolean = runCatching {
    require(isMediaItem(uri, "images"))
    val manager = WallpaperManager.getInstance(context)
    val intent = manager.getCropAndSetWallpaperIntent(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(intent)
}.isSuccess

@Composable
private fun PhotoNameDialog(
    title: String, draft: MutableState<String>, autofocus: MutableState<Boolean>, suffix: String, dismiss: () -> Unit,
    validate: (String) -> String?, confirm: (String) -> Unit,
) {
    var value by draft
    val name = validate(value)
    ReviewAlertDialog(onDismissRequest = dismiss, fitKeyboard = true, title = { Text(title) },
        text = {
            val focus = rememberEditorFocus(autofocus.value) { autofocus.value = false }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text("名称") },
                    suffix = if (suffix.isEmpty()) null else { { Text(suffix) } },
                    isError = value.isNotBlank() && name == null,
                    supportingText = if (value.isNotBlank() && name == null) { { Text("请输入有效的名称。") } } else null,
                    singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { name?.let(confirm) }))
            }
        }, dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
        confirmButton = { TextButton(enabled = name != null, onClick = { name?.let(confirm) }) { Text("确定") } })
}
