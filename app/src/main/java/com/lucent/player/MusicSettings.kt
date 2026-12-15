package com.lucent.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*

@Composable
internal fun MusicSettingsPage(prefs: AlbumPreferences, miniVisible: Boolean, onBack: () -> Unit) {
    BackdropHost(overlay = { LucentHeader("音乐播放设置", onBack) }) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 72.dp, bottom = 28.dp + selectionBarClearance(miniVisible)),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            LucentSection("播放与交互") {
                LucentToggle("显示迷你播放器", prefs.musicMiniPlayer, prefs::updateMusicMiniPlayer,
                    "显示封面、歌曲信息和歌词，可横滑切歌",
                    icon = Icons.Outlined.Smartphone)
                LucentToggle("点歌时展开播放页", !prefs.musicMiniPlayer || prefs.musicOpenPlayer, prefs::updateMusicOpenPlayer,
                    if (prefs.musicMiniPlayer) "从列表点歌时直接打开完整播放器" else "关闭迷你播放器时始终展开，收起后可从顶栏重新打开",
                    enabled = prefs.musicMiniPlayer, icon = Icons.Outlined.OpenInFull)
                LucentToggle("允许后台继续播放", prefs.musicKeepBackground, prefs::updateMusicKeepBackground,
                    "关闭后，切到其他应用或锁屏时暂停播放",
                    icon = Icons.Outlined.Headphones)
                LucentToggle("划掉应用时停止播放", prefs.musicStopOnTaskRemoved, prefs::updateMusicStopOnTaskRemoved,
                    "从最近任务中划掉应用时，暂停音乐并取消睡眠定时",
                    icon = Icons.Outlined.StopCircle)
                LucentToggle("跳过静音", prefs.musicSkipSilence, prefs::updateMusicSkipSilence,
                    "缩短音频中较长的安静片段，可能改变音乐的停顿节奏",
                    icon = Icons.Outlined.VolumeOff)
                LucentToggle("播放时保持亮屏", prefs.musicKeepScreenOn, prefs::updateMusicKeepScreenOn,
                    "仅在完整播放页生效，暂停或收起后恢复系统设置",
                    icon = Icons.Outlined.LightMode)
                LucentChoiceRow(
                    title = "收起后重新显示迷你播放器",
                    value = prefs.musicMiniRecovery,
                    icon = Icons.Outlined.MusicNote,
                    enabled = prefs.musicMiniPlayer,
                    options = MiniPlayerRecovery.entries.map { mode ->
                        LucentChoice(mode, mode.label, mode.description)
                    },
                    onSelect = prefs::updateMusicMiniRecovery,
                    supportingText = "顶栏音乐按钮始终可以手动恢复",
                )
            }
            LucentSection("列表与外观") {
                LucentToggle("列表显示文件名", prefs.musicListFilename, prefs::updateMusicListFilename,
                    "用包含扩展名的文件名代替歌曲标题", icon = Icons.Outlined.Description)
                LucentToggle("在列表中显示下一首播放", prefs.musicShowPlayNext, prefs::updateMusicShowPlayNext,
                    "有播放队列时，点歌曲右侧的按钮将它排在当前歌曲之后",
                    icon = Icons.AutoMirrored.Outlined.PlaylistPlay)
                LucentChoiceRow(
                    title = "播放页封面",
                    value = prefs.musicRoundCover,
                    icon = Icons.Outlined.Album,
                    options = listOf(LucentChoice(false, "圆角方形（默认）"), LucentChoice(true, "圆形")),
                    onSelect = prefs::updateMusicRoundCover,
                )
                LucentChoiceRow(
                    title = "播放进度条样式",
                    value = prefs.musicProgressWavy,
                    icon = Icons.Outlined.Tune,
                    options = listOf(
                        LucentChoice(false, "直线（默认）", "原有线性轨道及拖动体验"),
                        LucentChoice(true, "波浪线", "已播放部分为波浪，未播放部分为直线"),
                    ),
                    onSelect = prefs::updateMusicProgressWavy,
                )
            }
            MusicLyricSettings(prefs)
            Text("在播放页右上角可设置睡眠定时，底部可调整速度、音调和歌词。默认优先读取同目录可访问的 LRC 文件，也支持 ID3 和 FLAC 内嵌歌词。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun MusicLyricSettings(prefs: AlbumPreferences) {
    LucentSection("歌词界面") {
        LucentToggle("封面下方显示歌词", prefs.musicCoverLyrics, prefs::updateMusicCoverLyrics,
            "关闭后仍可点按封面查看完整歌词", icon = Icons.Outlined.Subtitles)
        LucentToggle("显示歌词翻译", prefs.musicShowTranslation, prefs::updateMusicShowTranslation,
            "歌词含有译文时，在原文下方显示", icon = Icons.Outlined.Translate)
        LucentToggle("居中显示歌词", prefs.musicLyricsCenter, prefs::updateMusicLyricsCenter,
            icon = Icons.Outlined.FormatAlignCenter)
        LucentToggle("非当前行降低对比度", prefs.musicLyricsBlur, prefs::updateMusicLyricsBlur,
            "突出当前播放的歌词",
            icon = Icons.Outlined.BlurOn)
        LucentToggle("歌词滚动动画", prefs.musicLyricsStagger, prefs::updateMusicLyricsStagger,
            "跟随播放进度平滑切换歌词行",
            icon = Icons.Outlined.AutoAwesome)
        LucentChoiceRow(
            title = "歌词字体大小",
            value = prefs.musicLyricsFontSize,
            icon = Icons.Outlined.TextFields,
            options = listOf(16, 18, 20, 24, 28, 32, 36, 40)
                .map { LucentChoice(it, "$it sp") },
            onSelect = prefs::updateMusicLyricsFontSize,
        )
        LucentChoiceRow(
            title = "歌词文字粗细",
            value = prefs.musicLyricsWeight,
            icon = Icons.Outlined.FormatBold,
            options = (100..900 step 100)
                .map { LucentChoice(it, "$it") },
            onSelect = prefs::updateMusicLyricsWeight,
        )

        LucentChoiceRow(
            title = "卡拉 OK 逐字歌词",
            value = prefs.musicLyricKaraoke,
            icon = Icons.Outlined.Lyrics,
            options = MusicKaraokeMode.entries.map { mode ->
                LucentChoice(mode, mode.label, mode.description)
            },
            onSelect = prefs::updateMusicLyricKaraoke,
            supportingText = "优先使用真实逐字时间；估算动画不代表实际演唱时间",
        )
    }
    LyricOffsetSetting(prefs)
}
