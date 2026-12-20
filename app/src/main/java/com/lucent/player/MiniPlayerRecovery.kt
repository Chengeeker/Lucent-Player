package com.lucent.player

/**
 * A UI visibility preference, not an audio-playback policy:
 * dismissing the mini-player never pauses or tears down MediaSession.
 */
enum class MiniPlayerRecovery(val key: String, val label: String, val description: String) {
    MANUAL("manual", "手动恢复", "点顶栏的音乐按钮，或重新点歌"),
    TRACK("track", "切歌时恢复", "切到另一首歌时重新显示，包括自动切歌"),
    RESUME("resume", "切歌或续播时恢复", "暂停后继续播放也会重新显示");

    companion object {
        fun from(key: String?): MiniPlayerRecovery =
            entries.firstOrNull { it.key == key } ?: MANUAL
    }
}

internal fun shouldRestoreMini(
    setting: MiniPlayerRecovery, isDismissed: Boolean,
    changedTrack: Boolean, resumedPlayback: Boolean,
): Boolean = isDismissed && when (setting) {
    MiniPlayerRecovery.MANUAL -> false
    MiniPlayerRecovery.TRACK -> changedTrack
    MiniPlayerRecovery.RESUME -> changedTrack || resumedPlayback
}
