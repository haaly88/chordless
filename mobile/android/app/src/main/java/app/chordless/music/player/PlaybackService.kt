package app.chordless.music.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaSessionCompat
import androidx.media.session.PlaybackStateCompat
import androidx.core.content.ContextCompat
import app.chordless.music.MainActivity
import app.chordless.music.R
import app.chordless.music.data.Track

/**
 * Foreground playback service with a real [MediaSession].
 *
 * The session drives lockscreen/Bluetooth transport controls and the rich
 * media notification (artwork, seek state); the notification actions talk to
 * this service, which forwards everything to [PlayerManager].
 */
class PlaybackService : Service() {

    private var mediaSession: MediaSessionCompat? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "Now playing", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
        mediaSession = MediaSessionCompat(this, "ChordlessPlayback").apply {
            setCallback(object : MediaSessionCompat.Callback() {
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
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS,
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
        val metadata = MediaSessionCompat.MediaMetadataCompat.Builder()
            .putString(MediaSessionCompat.MediaMetadataCompat.METADATA_KEY_TITLE, track?.title.orEmpty())
            .putString(MediaSessionCompat.MediaMetadataCompat.METADATA_KEY_ARTIST, track?.artist.orEmpty())
            .putString(MediaSessionCompat.MediaMetadataCompat.METADATA_KEY_ALBUM, track?.album.orEmpty())
            .putLong(MediaSessionCompat.MediaMetadataCompat.METADATA_KEY_DURATION, duration)
            .apply {
                runCatching {
                    BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)?.let {
                        putBitmap(MediaSessionCompat.MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, it)
                    }
                }
            }
            .build()
        session.setMetadata(metadata)
        val state = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setState(state, PlayerManager.positionNow().coerceAtLeast(0L), PlayerManager.speed.value)
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackStateCompat.ACTION_STOP or
                        PlaybackStateCompat.ACTION_SEEK_TO,
                )
                .build(),
        )
        session.isActive = true
    }

    private fun buildNotification(track: Track?, isPlaying: Boolean): android.app.Notification {
        val pending = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(icon: Int, title: String, actionName: String): NotificationCompat.Action {
            val pi = PendingIntent.getService(
                this, actionName.hashCode(),
                Intent(this, PlaybackService::class.java).setAction(actionName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Action.Builder(icon, title, pi).build()
        }
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(track?.title ?: "Chordless")
            .setContentText(track?.artist ?: "")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pending)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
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
            builder.setStyle(MediaStyle().setMediaSession(token).setShowActionsInCompactView(0, 1, 2))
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
