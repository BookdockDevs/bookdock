package app.bookdock.android.reader

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.util.Consumer
import app.bookdock.android.MainActivity
import app.bookdock.android.R
import java.util.UUID
import kotlin.math.roundToInt

/** The reader owns the clock. System controls can address only this live presentation. */
internal class ReadingTimerNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var timerId: String? = null
    private var token = ""
    private var dismissed = false
    private var posted = false
    private var lastPost = 0L
    private val channelId = if (Build.VERSION.SDK_INT >= 36) "reading_timer_card" else "reading_timer"

    private fun allowed(): Boolean = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(channelId)?.importance != NotificationManager.IMPORTANCE_NONE

    fun canContinue(): Boolean = posted && allowed()

    fun listen(
        activity: ComponentActivity?,
        onPauseChange: (Boolean) -> Unit,
        onEnd: () -> Unit,
        onDismiss: () -> Unit,
    ): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!posted) return
                if (intent.getStringExtra(TOKEN) != token) return
                when (intent.action) {
                    PAUSE -> onPauseChange(true)
                    RESUME -> onPauseChange(false)
                    DISMISS -> {
                        dismissed = true
                        posted = false
                        onDismiss()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(PAUSE)
            addAction(RESUME)
            addAction(DISMISS)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        val listener = Consumer<Intent> { intent ->
            if (posted && intent.action == END && intent.getStringExtra(TOKEN) == token) onEnd()
        }
        activity?.addOnNewIntentListener(listener)
        return {
            activity?.removeOnNewIntentListener(listener)
            context.unregisterReceiver(receiver)
            hide()
        }
    }

    fun hide() {
        if (posted) manager.cancel(ID)
        posted = false
    }

    // Use the same 38-point badge geometry as the lock-screen widget. The host chooses its bounds.
    private fun progressBadge(icon: Int, accent: Int, paused: Boolean, percent: Int?): Bitmap {
        val size = (48 * context.resources.displayMetrics.density).roundToInt()
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        canvas.scale(size / 38f, size / 38f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            alpha = 36
        }
        canvas.drawCircle(19f, 19f, 19f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0x29FFFFFF
        canvas.drawCircle(19f, 19f, 17.75f, paint)
        if (percent != null && percent > 0) {
            paint.color = accent
            canvas.drawArc(1.25f, 1.25f, 36.75f, 36.75f, -90f, percent.coerceAtLeast(2) * 3.6f, false, paint)
        }
        val mark = requireNotNull(AppCompatResources.getDrawable(context, icon)).mutate()
        mark.setTint(if (paused) 0xFFFCDC9E.toInt() else 0xFFB3F0DB.toInt())
        val inset = if (paused) 9 else 10
        mark.setBounds(inset, inset, 38 - inset, 38 - inset)
        mark.draw(canvas)
        return bitmap
    }

    fun coverThumbnail(source: Bitmap): Bitmap {
        val density = context.resources.displayMetrics.density
        val width = (44 * density).roundToInt()
        val height = (64 * density).roundToInt()
        val scale = maxOf(width.toFloat() / source.width, height.toFloat() / source.height)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((width - source.width * scale) / 2, (height - source.height * scale) / 2)
                })
            }
        }
        // Notification hosts may center-crop large icons to a square. Keep the portrait inside it.
        val bitmap = createBitmap(height, height)
        val canvas = Canvas(bitmap)
        canvas.translate((height - width) / 2f, 0f)
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 4 * density, 4 * density, paint)
        return bitmap
    }

    fun show(timer: ManualReadingTimerState, title: String, percent: Int?, cover: Bitmap?) {
        if (timerId != timer.id) {
            timerId = timer.id
            dismissed = false
        }
        if (dismissed || !allowed() ||
            (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
        ) {
            hide()
            return
        }
        val label = context.getString(R.string.reader_timer_channel)
        if (!posted) {
            token = UUID.randomUUID().toString()
            // Android preserves the importance of an existing channel across app upgrades.
            val importance = if (Build.VERSION.SDK_INT >= 36) NotificationManager.IMPORTANCE_HIGH
                else NotificationManager.IMPORTANCE_LOW
            manager.createNotificationChannel(NotificationChannel(channelId, label, importance).apply {
                setSound(null, null)
                enableVibration(false)
            })
        }
        val paused = timer.isPaused
        val now = SystemClock.elapsedRealtime()
        val status = if (paused) context.getString(R.string.reader_auto_reading_paused) else label
        // Some live cards replace the subtitle with the chronometer.
        val headline = listOfNotNull(title.ifBlank { label }, percent?.let { "$it%" }).joinToString(" · ")
        val subtitle = if (paused) "$status · ${formatTimerClock(timer.accumulatedSeconds)}" else status
        val icon = if (paused) R.drawable.ic_timer_pause else R.drawable.ic_reading_timer
        val accent = if (paused) 0xFFEDB866.toInt() else 0xFF70C7AD.toInt()
        val badge = cover ?: progressBadge(icon, accent, paused, percent)
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(icon)
            .setColor(accent)
            .setContentTitle(headline)
            .setContentText(subtitle)
            .setContentIntent(openReader(Intent.ACTION_MAIN))
            .setDeleteIntent(command(DISMISS))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setWhen(System.currentTimeMillis() - timer.elapsedMs(now))
        if (Build.VERSION.SDK_INT >= 36) {
            builder.setLargeIcon(badge)
                .setStyle(NotificationCompat.BigTextStyle().bigText(subtitle))
                .setShowWhen(!paused)
                .setUsesChronometer(!paused)
                .addAction(
                    if (paused) android.R.drawable.ic_media_play else R.drawable.ic_timer_pause,
                    context.getString(if (paused) R.string.reader_auto_reading_resume else R.string.reader_auto_reading_pause),
                    command(if (paused) RESUME else PAUSE),
                )
                .addAction(R.drawable.ic_timer_stop, context.getString(R.string.reader_timer_end), openReader(END))
            builder.setRequestPromotedOngoing(true)
            // Static chip text must stay accurate even if the host freezes the reader process.
            if (paused) builder.setShortCriticalText(formatTimerClock(timer.accumulatedSeconds))
            else if (percent != null) builder.setShortCriticalText("$percent%")
        } else {
            // Live Updates require system templates. Older devices can use a single custom row.
            val row = RemoteViews(context.packageName, R.layout.notification_reading_timer).apply {
                setImageViewBitmap(R.id.timer_artwork, badge)
                setTextViewText(R.id.timer_title, title.ifBlank { label })
                setTextViewText(R.id.timer_status, listOfNotNull(status, percent?.let { "$it%" }).joinToString(" · "))
                setViewVisibility(R.id.timer_clock, if (paused) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.timer_frozen, if (paused) View.VISIBLE else View.GONE)
                setChronometer(R.id.timer_clock, now - timer.elapsedMs(now), null, !paused)
                if (paused) setTextViewText(R.id.timer_frozen, formatTimerClock(timer.accumulatedSeconds))
                setImageViewResource(R.id.timer_toggle, if (paused) R.drawable.timer_button_play else R.drawable.timer_button_pause)
                setContentDescription(R.id.timer_toggle, context.getString(if (paused) R.string.reader_timer_resume else R.string.reader_timer_pause))
                setOnClickPendingIntent(R.id.timer_toggle, command(if (paused) RESUME else PAUSE))
                setOnClickPendingIntent(R.id.timer_end, openReader(END))
            }
            builder.setShowWhen(false)
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(row)
                .setCustomBigContentView(row)
        }
        // Bound the lifetime of a ticking notification if the reader process is reclaimed.
        if (!paused) builder.setTimeoutAfter(5 * 60_000L)
        try {
            manager.notify(ID, builder.build())
            posted = true
            lastPost = now
        } catch (_: SecurityException) {
            hide()
        }
    }

    fun needsRenewal(): Boolean = posted && SystemClock.elapsedRealtime() - lastPost >= 2 * 60_000L

    private fun command(action: String) = PendingIntent.getBroadcast(
        context, token.hashCode(), Intent(action).setPackage(context.packageName).putExtra(TOKEN, token), FLAGS,
    )

    private fun openReader(action: String) = PendingIntent.getActivity(
        context, token.hashCode(), Intent(context, MainActivity::class.java).setAction(action).putExtra(TOKEN, token), FLAGS,
    )

    companion object {
        private const val ID = 4103
        private const val TOKEN = "timerToken"
        private const val PAUSE = "app.bookdock.android.timer.PAUSE"
        private const val RESUME = "app.bookdock.android.timer.RESUME"
        private const val DISMISS = "app.bookdock.android.timer.DISMISS"
        private const val END = "app.bookdock.android.timer.END"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE

        fun clearOrphan(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(ID)
        }
    }
}
