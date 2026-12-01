package com.lucent.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*

@Composable
internal fun MusicSettingsPage(prefs: AlbumPreferences, onBack: () -> Unit) {
    BackdropHost(overlay = { LucentHeader("音乐播放设置", onBack) }) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 72.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            LucentSection("播放与交互") {
                LucentToggle("显示迷你播放器", prefs.musicMiniPlayer, prefs::updateMusicMiniPlayer,
                    "显示封面、歌曲信息和歌词，可横滑切歌",
                    icon = Icons.Outlined.Smartphone)
                LucentToggle("允许后台继续播放", prefs.musicKeepBackground, prefs::updateMusicKeepBackground,
                    "使用媒体播放服务；关闭时应用进入后台会暂停",
                    icon = Icons.Outlined.Headphones)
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
            LucentSection("歌词界面") {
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
            Text("默认使用音频文件内的歌曲信息与歌词；系统可访问同目录 LRC 时优先读取，也支持 ID3 / FLAC 内嵌歌词。音频格式支持最终取决于设备解码器。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
