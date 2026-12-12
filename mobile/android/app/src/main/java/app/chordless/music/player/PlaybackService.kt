package app.chordless.music.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import app.chordless.music.MainActivity
import app.chordless.music.R
import app.chordless.music.data.Track

/**
 * Foreground playback service with a platform [MediaSession].
 *
 * The session drives lockscreen/Bluetooth transport controls and the rich
 * media notification (artwork, seek state); the notification actions talk to
 * this service, which forwards everything to [PlayerManager].
 *
 * Uses the platform session APIs instead of androidx.media's MediaSessionCompat:
 * media 1.7.0 (an accidentally-stable alpha) ships the compat classes under
 * legacy android.support.v4 names that Kotlin cannot resolve.
 */
class PlaybackService : Service() {

    private var mediaSession: MediaSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "Now playing", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
        mediaSession = MediaSession(this, "ChordlessPlayback").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    if (!PlayerManager.isPlaying.value) PlayerManager.toggle()
                    refreshNotification()
                }

                override fun onPause() {
                    if (PlayerManager.isPlaying.value) PlayerManager.toggle()
                    refreshNotification()
                }

                override fun onSkipToNext() {
                    PlayerManager.next(true)
                    refreshNotification()
                }

                override fun onSkipToPrevious() {
                    PlayerManager.prev()
                    refreshNotification()
                }

                override fun onStop() {
                    PlayerManager.safePause()
                    refreshNotification()
                }
            })
            setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS,
            )
            isActive = true
        }
    }

    override fun onDestroy() {
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> PlayerManager.toggle()
            ACTION_NEXT -> PlayerManager.next(true)
            ACTION_PREV -> PlayerManager.prev()
            ACTION_STOP -> {
                PlayerManager.safePause()
                mediaSession?.isActive = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        refreshNotification()
        return START_NOT_STICKY
    }

    private fun refreshNotification() {
        val track = PlayerManager.current.value
        val playing = PlayerManager.isPlaying.value
        updateSession(track, playing)
        val notification = buildNotification(track, playing)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateSession(track: Track?, playing: Boolean) {
        val session = mediaSession ?: return
        val duration = PlayerManager.durationMs().coerceAtLeast(0L)
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, track?.title.orEmpty())
            .putString(MediaMetadata.METADATA_KEY_ARTIST, track?.artist.orEmpty())
            .putString(MediaMetadata.METADATA_KEY_ALBUM, track?.album.orEmpty())
            .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
            .apply {
                runCatching {
                    BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)?.let {
                        putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, it)
                    }
                }
            }
            .build()
        session.setMetadata(metadata)
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(
            PlaybackState.Builder()
                .setState(state, PlayerManager.positionNow().coerceAtLeast(0L), PlayerManager.speed.value.toDouble())
                .setActions(
                    PlaybackState.ACTION_PLAY or
                        PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_SEEK_TO,
                )
                .build(),
        )
        session.isActive = true
    }

    private fun buildNotification(track: Track?, isPlaying: Boolean): Notification {
        val pending = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(icon: Int, title: String, actionName: String): Notification.Action {
            val pi = PendingIntent.getService(
                this, actionName.hashCode(),
                Intent(this, PlaybackService::class.java).setAction(actionName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return Notification.Action.Builder(Icon.createWithResource(this, icon), title, pi).build()
        }
        val builder = Notification.Builder(this, CHANNEL)
            .setContentTitle(track?.title ?: "Chordless")
            .setContentText(track?.artist ?: "")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pending)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_previous, "Previous", ACTION_PREV))
            .addAction(
                action(
                    if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (isPlaying) "Pause" else "Play",
                    ACTION_TOGGLE,
                )
            )
            .addAction(action(android.R.drawable.ic_media_next, "Next", ACTION_NEXT))
        mediaSession?.sessionToken?.let { token ->
            builder.setStyle(Notification.MediaStyle().setMediaSession(token).setShowActionsInCompactView(0, 1, 2))
        }
        return builder.build()
    }

    companion object {
        const val CHANNEL = "now_playing"
        const val NOTIF_ID = 1001
        const val ACTION_TOGGLE = "chordless.action.TOGGLE"
        const val ACTION_NEXT = "chordless.action.NEXT"
        const val ACTION_PREV = "chordless.action.PREV"
        const val ACTION_STOP = "chordless.action.STOP"

        fun start(ctx: Context) {
            val intent = Intent(ctx, PlaybackService::class.java)
            try {
                ContextCompat.startForegroundService(ctx, intent)
            } catch (e: Exception) {
                runCatching { ctx.startService(intent) }
            }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, PlaybackService::class.java))
        }
    }
}
