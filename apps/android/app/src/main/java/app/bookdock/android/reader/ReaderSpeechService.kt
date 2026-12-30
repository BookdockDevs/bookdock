package app.bookdock.android.reader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import app.bookdock.android.MainActivity
import app.bookdock.android.R
import java.lang.ref.WeakReference

/**
 * Lightweight foreground Service hosting a platform [MediaSession] and
 * [Notification.MediaStyle] notification while TTS is active so playback
 * survives screen lock / backgrounding and exposes lock-screen controls
 * matching iOS `MPRemoteCommandCenter` + `MPNowPlayingInfoCenter`.
 */
class ReaderSpeechService : Service() {
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val session = MediaSession(this, "BookdockSpeech").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() {
                        controllerRef?.get()?.resume()
                    }

                    override fun onPause() {
                        controllerRef?.get()?.pause()
                    }

                    override fun onSkipToNext() {
                        controllerRef?.get()?.skipNextChapter()
                    }

                    override fun onSkipToPrevious() {
                        controllerRef?.get()?.skipPreviousChapter()
                    }

                    override fun onStop() {
                        controllerRef?.get()?.stop()
                    }
                },
            )
            isActive = true
        }
        mediaSession = session
        activeInstance = WeakReference(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> controllerRef?.get()?.resume()
            ACTION_PAUSE -> controllerRef?.get()?.pause()
            ACTION_PREV -> controllerRef?.get()?.skipPreviousChapter()
            ACTION_NEXT -> controllerRef?.get()?.skipNextChapter()
            ACTION_STOP -> {
                controllerRef?.get()?.stop()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        activeInstance = WeakReference(this)
        val state = currentSnapshot
        if (state != null) {
            updateNotification(state, foreground = true)
        } else {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun updateNotification(snapshot: NotificationSnapshot, foreground: Boolean) {
        val session = mediaSession ?: return
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_STOP
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (snapshot.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    if (snapshot.playing) 1.0f else 0.0f,
                )
                .build(),
        )
        val metaBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, snapshot.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, snapshot.artist)
        if (!snapshot.snippet.isNullOrBlank()) {
            metaBuilder.putString(MediaMetadata.METADATA_KEY_ALBUM, snapshot.snippet)
        }
        snapshot.artwork?.let { bmp ->
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, bmp)
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ART, bmp)
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, bmp)
        }
        session.setMetadata(metaBuilder.build())

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val style = Notification.MediaStyle()
            .setMediaSession(session.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(snapshot.title)
            .setContentText(snapshot.snippet ?: snapshot.artist)
            .setSubText(snapshot.artist)
            .setContentIntent(contentPending)
            .setOngoing(snapshot.playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(style)
            .addAction(action(android.R.drawable.ic_media_previous, getString(R.string.speech_prev_chapter), ACTION_PREV, 1))
            .addAction(
                if (snapshot.playing) {
                    action(android.R.drawable.ic_media_pause, getString(R.string.speech_pause), ACTION_PAUSE, 2)
                } else {
                    action(android.R.drawable.ic_media_play, getString(R.string.speech_resume), ACTION_PLAY, 2)
                },
            )
            .addAction(action(android.R.drawable.ic_media_next, getString(R.string.speech_next_chapter), ACTION_NEXT, 3))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.speech_stop), ACTION_STOP, 4))

        snapshot.artwork?.let(builder::setLargeIcon)
        val notification = builder.build()
        if (foreground) {
            startForeground(NOTIFICATION_ID, notification)
        } else {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr?.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun action(icon: Int, label: String, actionName: String, requestCode: Int): Notification.Action {
        val intent = Intent(this, ReaderSpeechService::class.java).setAction(actionName)
        val pending = PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(icon, label, pending).build()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.speech_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        if (activeInstance?.get() === this) activeInstance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    data class NotificationSnapshot(
        val title: String,
        val artist: String,
        val snippet: String?,
        val artwork: Bitmap?,
        val playing: Boolean,
    )

    companion object {
        private const val CHANNEL_ID = "bookdock_tts_playback"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_PLAY = "app.bookdock.android.speech.PLAY"
        private const val ACTION_PAUSE = "app.bookdock.android.speech.PAUSE"
        private const val ACTION_PREV = "app.bookdock.android.speech.PREV"
        private const val ACTION_NEXT = "app.bookdock.android.speech.NEXT"
        private const val ACTION_STOP = "app.bookdock.android.speech.STOP"

        @Volatile
        private var controllerRef: WeakReference<ReaderSpeechController>? = null

        @Volatile
        private var activeInstance: WeakReference<ReaderSpeechService>? = null

        @Volatile
        private var currentSnapshot: NotificationSnapshot? = null

        fun attachAndPublish(context: Context, controller: ReaderSpeechController, snapshot: NotificationSnapshot) {
            controllerRef = WeakReference(controller)
            currentSnapshot = snapshot
            val running = activeInstance?.get()
            if (running != null) {
                running.updateNotification(snapshot, foreground = false)
            } else {
                val intent = Intent(context.applicationContext, ReaderSpeechService::class.java)
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        ContextCompat.startForegroundService(context.applicationContext, intent)
                    } else {
                        context.applicationContext.startService(intent)
                    }
                }
            }
        }

        fun detachAndStop(context: Context) {
            currentSnapshot = null
            controllerRef = null
            val running = activeInstance?.get()
            if (running != null) {
                activeInstance = null
                runCatching { running.stopForeground(STOP_FOREGROUND_REMOVE) }
                runCatching { running.stopSelf() }
            } else {
                runCatching {
                    context.applicationContext.stopService(Intent(context.applicationContext, ReaderSpeechService::class.java))
                }
            }
        }
    }
}
