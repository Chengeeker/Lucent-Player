package com.lucent.player

import android.app.PendingIntent
import android.content.Intent
import android.content.SharedPreferences
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures

/**
 * Adapted from GreenMusic's PlaybackService: MediaSessionService provides the
 * media notification, lock-screen / Bluetooth controls and foreground lifecycle.
 */
@UnstableApi
class LucentPlayerMusicService : MediaSessionService() {
    private var musicSession: MediaSession? = null
    private var playCounter: MusicPlayCounter? = null
    private val music get() = (application as AlbumApplication).music
    private val playbackTools get() = (application as AlbumApplication).playbackTools
    private val preferences by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == null || key == "musicSkipSilence") {
            (musicSession?.player as? ExoPlayer)?.setSkipSilenceEnabled(
                prefs.getBoolean("musicSkipSilence", false)
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build().apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true,
                )
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_LOCAL)
                setSkipSilenceEnabled(preferences.getBoolean("musicSkipSilence", false))
            }
        val activity = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        musicSession = MediaSession.Builder(this, player).setSessionActivity(activity)
            .setCallback(object : MediaSession.Callback {
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: List<MediaItem>,
                ) = if (controller.uid == applicationInfo.uid)
                    super.onAddMediaItems(mediaSession, controller, mediaItems)
                else Futures.immediateFuture(emptyList())
            }).build()
        music.timer.attach(player)
        playbackTools.attach(player) { music.sleepTimer }
        playCounter = MusicPlayCounter(player, (application as AlbumApplication).preferences)
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (!player.isPlaying || !events.containsAny(
                        Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                    )) return
                val uri = player.currentMediaItem?.localConfiguration?.uri ?: return
                if (isMediaItem(uri, "audio")) (application as AlbumApplication).preferences.songPlayed(uri.toString())
            }
        })
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId("com.lucent.player.music")
                .setChannelName(R.string.music_playback_channel)
                .build().apply { setSmallIcon(R.drawable.ic_stat_music) }
        )
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        musicSession?.takeIf { controllerInfo.uid == applicationInfo.uid || controllerInfo.isTrusted }
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (preferences.getBoolean("musicStopOnTaskRemoved", false)) {
            music.cancelSleepTimer()
            pauseAllPlayersAndStopSelf()
            return
        }
        val player = musicSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE
        ) stopSelf()
    }
    override fun onDestroy() {
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        playCounter?.detach()
        playCounter = null
        musicSession?.let {
            playbackTools.detach(it.player)
            music.timer.detach(it.player)
            it.player.release()
            it.release()
        }
        musicSession = null
        super.onDestroy()
    }
}
