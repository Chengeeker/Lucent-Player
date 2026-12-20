package com.lucent.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.chengeeker.lucent.review.ReviewAlertDialog
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalMusicProfile = compositionLocalOf { MusicProfile() }
internal val LocalMusicProfileEditor = staticCompositionLocalOf<() -> Unit> { {} }

internal class MusicProfilePicker : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, arrayOf("image/*")).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

// Keep one undo point, grouping consecutive keystrokes into a single nickname edit.
internal class MusicProfileDraft(private val initial: MusicProfile) {
    var value by mutableStateOf(initial)
        private set
    private var previous by mutableStateOf<MusicProfile?>(null)
    private var typing = false
    val canUndo get() = previous != null
    val result get() = value.copy(nickname = value.nickname.trim())
    val changed get() = result != initial

    private fun update(next: MusicProfile, nameEdit: Boolean = false) {
        if (next == value) return
        if (!nameEdit || !typing) previous = value
        value = next
        typing = nameEdit
    }

    fun rename(input: String) = update(value.copy(nickname = profileNickname(input)), nameEdit = true)
    fun photo(slot: ProfilePhotoSlot, photo: MusicProfilePhoto?) = update(value.withPhoto(slot, photo))
    fun restore() = update(MusicProfile())
    fun undo() {
        value = previous ?: return
        previous = null
        typing = false
    }
}

// The Activity owns this model. Neither a selected bitmap nor its URI enters the saved-state Bundle.
private class MusicProfileModel(private val storage: MusicProfileStorage) : ViewModel() {
    var profile by mutableStateOf(MusicProfile())
        private set
    var draft by mutableStateOf<MusicProfileDraft?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var saving by mutableStateOf(false)
        private set
    private var requesting by mutableStateOf<ProfilePhotoSlot?>(null)
    private var importing by mutableStateOf(false)
    private var loaded = false
    private var openAfterLoad = false
    private var loadJob: Job? = null
    private var importJob: Job? = null
    val busy get() = saving || importing || requesting != null
    val ready get() = loaded && !busy

    fun load() {
        if (loaded || draft != null || loadJob?.isActive == true) return
        error = null
        loadJob = viewModelScope.launch {
            try {
                profile = withContext(Dispatchers.IO) { storage.read() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: OutOfMemoryError) {
                error = "内存不足，无法加载个人资料。请关闭后重试。"
                if (openAfterLoad) draft = MusicProfileDraft(profile)
                openAfterLoad = false
                return@launch
            } catch (_: Exception) {
                error = "无法读取已保存的资料。可重新选择图片并保存。"
            }
            loaded = true
            if (openAfterLoad) open()
        }
    }

    fun open() {
        if (!loaded) { openAfterLoad = true; load(); return }
        openAfterLoad = false
        if (draft == null) draft = MusicProfileDraft(profile)
    }

    fun releaseUnusedPhotos() {
        if (draft != null || saving) return
        loadJob?.cancel()
        openAfterLoad = false
        loaded = false
        profile = MusicProfile()
    }

    fun dismiss() {
        if (saving) return
        importJob?.cancel()
        importing = false
        requesting = null
        error = null
        draft = null
    }

    fun choose(slot: ProfilePhotoSlot, launch: () -> Unit) {
        if (!ready || draft == null) return
        requesting = slot
        error = null
        try {
            launch()
        } catch (_: Exception) {
            requesting = null
            error = "无法打开本地文件选择器，请稍后重试。"
        }
    }

    fun selected(uri: Uri?) {
        val slot = requesting ?: return
        requesting = null
        val edit = draft ?: return
        if (uri == null) return
        importing = true
        importJob = viewModelScope.launch {
            try {
                val photo = withContext(Dispatchers.IO) { storage.preparePhoto(uri, slot) }
                if (draft === edit) edit.photo(slot, photo)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: OutOfMemoryError) {
                if (draft === edit) error = "内存不足，已保留原图。请选择尺寸更小的图片。"
            } catch (_: Exception) {
                if (draft === edit) error = "图片过大或无法读取，请选择 16 MB 以内的本地图片。"
            } finally {
                if (draft === edit) importing = false
            }
        }
    }

    fun save() {
        val edit = draft ?: return
        if (!ready || !edit.changed) return
        val next = edit.result
        saving = true
        error = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { storage.save(next) }
                profile = next
                draft = null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                error = "保存失败，请检查可用空间后重试。"
            } finally {
                saving = false
            }
        }
    }
}

@Composable
internal fun MusicProfileHost(app: AlbumApplication, locked: Boolean, content: @Composable () -> Unit) {
    val model = viewModel<MusicProfileModel> { MusicProfileModel(MusicProfileStorage(app)) }
    val enabled = app.preferences.pureMusic
    LaunchedEffect(enabled, locked) {
        if (!enabled) model.releaseUnusedPhotos() else if (!locked) model.load()
    }
    // Launching the system picker can lock the app. Keep its result callback registered,
    // but never show a dialog window above the lock screen.
    val picker = rememberLauncherForActivityResult(remember { MusicProfilePicker() }, model::selected)
    val open: () -> Unit = remember(model, locked, enabled) { { if (enabled && !locked) model.open() } }
    CompositionLocalProvider(
        LocalMusicProfile provides if (locked) MusicProfile() else model.profile,
        LocalMusicProfileEditor provides open,
    ) { content() }
    if (enabled && !locked) model.draft?.let { draft ->
        MusicProfileDialog(model, draft) { slot ->
            model.choose(slot) { picker.launch(arrayOf("image/*")) }
        }
    }
}

@Composable
private fun MusicProfileDialog(
    model: MusicProfileModel, draft: MusicProfileDraft, pick: (ProfilePhotoSlot) -> Unit,
) {
    val profile = draft.value
    val ready = model.ready
    val colors = MaterialTheme.colorScheme
    var confirmDiscard by remember(draft) { mutableStateOf(false) }
    ReviewAlertDialog(
        onDismissRequest = {
            if (!model.saving) {
                if (draft.changed) confirmDiscard = true else model.dismiss()
            }
        },
        fitKeyboard = true,
        title = { Text("编辑个人封面") },
        text = {
            val focus = LocalFocusManager.current
            val nickname = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            val editName: () -> Unit = {
                if (ready) {
                    nickname.requestFocus()
                    // A second tap should reopen the IME even if Back left the cursor in this field.
                    keyboard?.show()
                }
            }
            val config = LocalConfiguration.current
            val fields: @Composable (Boolean, Boolean) -> Unit = { nameOnly, showHint ->
                OutlinedTextField(
                    value = profile.nickname, onValueChange = draft::rename, enabled = ready,
                    modifier = Modifier.fillMaxWidth().focusRequester(nickname),
                    singleLine = true, label = { Text("昵称") },
                    placeholder = { Text(MusicProfile().displayName) },
                    supportingText = if (showHint) {
                        { Text("最多 $MUSIC_PROFILE_NAME_LIMIT 个字，仅保存在本机") }
                    } else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                )
                if (!nameOnly) for (slot in ProfilePhotoSlot.entries) {
                    val avatar = slot == ProfilePhotoSlot.AVATAR
                    val label = if (avatar) "头像" else "背景"
                    val custom = if (avatar) profile.avatar != null else profile.banner != null
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = hapticClick { focus.clearFocus(); pick(slot) },
                            enabled = ready, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                            Icon(if (avatar) Icons.Outlined.Person else Icons.Outlined.Image, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (custom) "更换$label" else "选择$label")
                        }
                        if (custom) IconButton(enabled = ready,
                            onClick = hapticClick { draft.photo(slot, null) }) {
                            Icon(Icons.Outlined.Restore, "恢复默认$label")
                        }
                    }
                }
                if (model.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                model.error?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
                }
            }
            val editActions: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = hapticClick(draft::restore), enabled = ready && profile != MusicProfile()) {
                        Text("恢复默认")
                    }
                    TextButton(onClick = hapticClick(draft::undo), enabled = ready && draft.canUndo) {
                        Text("撤销")
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                val nameOnly = typing && maxHeight < 228.dp
                val showHint = !nameOnly || maxHeight >= 104.dp
                val wide = !nameOnly && maxWidth >= 440.dp && config.screenWidthDp > config.screenHeightDp
                val showPreview = !typing || maxHeight >= 374.dp
                val spacing = if (wide || maxHeight < 450.dp) 6.dp else 10.dp
                val preview: @Composable () -> Unit = {
                    MusicProfilePreview(profile, Modifier.fillMaxWidth(), onEditName = editName.takeIf { ready })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    if (wide) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        preview()
                        editActions()
                    }
                    // Keep the input in the same parent on rotation. Removing and reinserting
                    // a focused field ends the IME session, even when the draft survives.
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(spacing)) {
                        if (!wide && showPreview) preview()
                        fields(nameOnly, showHint)
                        if (!wide && !nameOnly) editActions()
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = hapticClick(model::dismiss), enabled = !model.saving) { Text("取消") }
        },
        confirmButton = {
            Button(onClick = hapticClick(model::save), enabled = ready && draft.changed) {
                Text(if (model.saving) "保存中" else "保存")
            }
        },
    )
    if (confirmDiscard) DiscardEditorDialog(
        keepEditing = { confirmDiscard = false }, discard = model::dismiss,
    )
}
