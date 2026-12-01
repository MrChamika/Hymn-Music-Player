package com.example.musicplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.view.KeyEvent

interface MusicServiceListener {
    /** direction: 1 = next track, -1 = previous track, 0 = same track. */
    fun onStateChanged(index: Int, playing: Boolean, direction: Int)
}

class MusicService : Service() {
    private val binder = LocalBinder()
    private var player: MediaPlayer? = null
    private lateinit var session: MediaSession
    private val tracks = mutableListOf<Track>()
    private var index = 0
    private var playing = false
    private var volume = 1f
    private var listener: MusicServiceListener? = null

    private val audioManager by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }

    inner class LocalBinder : Binder() {
        fun service(): MusicService = this@MusicService
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        session = MediaSession(this, "HymnMediaSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    if (!playing) togglePlayback()
                }

                override fun onPause() {
                    if (playing) togglePlayback()
                }

                override fun onSkipToNext() = move(1)
                override fun onSkipToPrevious() = move(-1)
                override fun onSeekTo(pos: Long) = seekTo((pos / 1000).toInt())
                override fun onStop() {
                    if (playing) togglePlayback()
                }

                @Suppress("DEPRECATION")
                override fun onMediaButtonEvent(event: Intent): Boolean {
                    val key = event.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                    if (key?.action == KeyEvent.ACTION_DOWN) {
                        when (key.keyCode) {
                            KeyEvent.KEYCODE_MEDIA_PLAY,
                            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                                togglePlayback()
                                return true
                            }
                            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                                if (playing) togglePlayback()
                                return true
                            }
                            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                                move(1)
                                return true
                            }
                            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                                move(-1)
                                return true
                            }
                        }
                    }
                    return super.onMediaButtonEvent(event)
                }
            })
            setSessionActivity(
                PendingIntent.getActivity(
                    this@MusicService,
                    0,
                    Intent(this@MusicService, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> if (!playing) togglePlayback()
            ACTION_PAUSE -> if (playing) togglePlayback()
            ACTION_NEXT -> move(1)
            ACTION_PREV -> move(-1)
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    fun setListener(listener: MusicServiceListener?) {
        this.listener = listener
    }

    fun setTracks(list: List<Track>) {
        tracks.clear()
        tracks.addAll(list)
        if (index >= tracks.size) index = 0
        publishState(0)
    }

    val currentIndex: Int get() = index
    val isPlaying: Boolean get() = playing
    val positionSeconds: Int get() = player?.currentPosition?.div(1000) ?: 0

    fun togglePlayback() {
        if (tracks.isEmpty()) return
        when {
            player == null -> startCurrent(autoPlay = true)
            playing -> {
                player?.pause()
                playing = false
                publishState(0)
            }
            else -> {
                player?.start()
                playing = true
                publishState(0)
            }
        }
    }

    fun stopPlayback() {
        player?.release()
        player = null
        playing = false
        publishState(0)
    }

    private fun startCurrent(direction: Int = 0, autoPlay: Boolean = true) {
        val uri = tracks.getOrNull(index)?.uri ?: return
        player?.release()
        playing = false
        player = MediaPlayer().apply {
            setDataSource(this@MusicService, uri)
            setVolume(volume, volume)
            setOnPreparedListener {
                if (autoPlay) {
                    it.start()
                    playing = true
                } else {
                    playing = false
                }
                publishState(direction)
            }
            setOnCompletionListener { move(1) }
            setOnErrorListener { _, _, _ ->
                playing = false
                publishState(0)
                true
            }
            prepareAsync()
        }
    }

    fun move(delta: Int) {
        if (tracks.isEmpty()) return
        val wasPlaying = playing
        index = (index + delta + tracks.size) % tracks.size
        player?.release()
        player = null
        playing = false
        startCurrent(direction = delta, autoPlay = wasPlaying)
    }

    fun selectTrack(trackIndex: Int) {
        if (trackIndex !in tracks.indices) return
        val difference = trackIndex - index
        val direction = if (kotlin.math.abs(difference) == 1) difference else 0
        val wasPlaying = playing
        index = trackIndex
        player?.release()
        player = null
        playing = false
        startCurrent(direction = direction, autoPlay = wasPlaying)
    }

    fun seekTo(seconds: Int) {
        player?.seekTo(seconds * 1000)
    }

    fun adjustVolume(delta: Int) {
        val direction = if (delta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
        volume = 1f
        player?.setVolume(1f, 1f)
    }

    fun setVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        player?.setVolume(volume, volume)
    }

    private fun publishState(direction: Int) {
        listener?.onStateChanged(index, playing, direction)
        updateSession()
    }

    private fun updateSession() {
        val track = tracks.getOrNull(index)
        val artwork: Bitmap = track?.cachedBitmap
            ?: track?.artwork?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            ?: BitmapFactory.decodeResource(resources, R.drawable.app_icon)
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, track?.title ?: "Hymn")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, track?.artist ?: "Your music, your way")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, (track?.durationSeconds?.toLong() ?: 0) * 1000)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, artwork)
                .build()
        )
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO
        session.setPlaybackState(
            PlaybackState.Builder()
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    (positionSeconds * 1000).toLong(),
                    1f
                )
                .setActions(actions)
                .build()
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(artwork))
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(artwork: Bitmap? = null): Notification {
        val track = tracks.getOrNull(index)
        val openIntent = session.controller.sessionActivity
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        builder.setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(track?.title ?: "Hymn")
            .setContentText(track?.artist ?: "Your music, your way")
            .setLargeIcon(artwork)
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(
                android.R.drawable.ic_media_previous,
                "Previous",
                actionPendingIntent(ACTION_PREV)
            )
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pause" else "Play",
                actionPendingIntent(if (playing) ACTION_PAUSE else ACTION_PLAY)
            )
            .addAction(
                android.R.drawable.ic_media_next,
                "Next",
                actionPendingIntent(ACTION_NEXT)
            )
        val style = Notification.MediaStyle()
            .setMediaSession(session.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)
        return builder.setStyle(style).build()
    }

    private fun actionPendingIntent(action: String): PendingIntent {
        val intent = Intent(this, MusicService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(this, action.hashCode(), intent, flags)
        } else {
            @Suppress("DEPRECATION")
            PendingIntent.getService(this, action.hashCode(), intent, flags)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Music playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Playback controls and now playing" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        player?.release()
        player = null
        session.isActive = false
        session.release()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "hymn_music_playback"
        const val NOTIFICATION_ID = 1001
        const val ACTION_PLAY = "com.example.musicplayer.PLAY"
        const val ACTION_PAUSE = "com.example.musicplayer.PAUSE"
        const val ACTION_NEXT = "com.example.musicplayer.NEXT"
        const val ACTION_PREV = "com.example.musicplayer.PREV"

        fun start(context: Context) {
            val intent = Intent(context, MusicService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                @Suppress("DEPRECATION")
                context.startService(intent)
            }
        }
    }
}