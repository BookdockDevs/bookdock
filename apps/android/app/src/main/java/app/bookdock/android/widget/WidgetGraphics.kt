package app.bookdock.android.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shared palette and offscreen Canvas renderers matching iOS `BookDockWidgets`.
 */
object WidgetGraphics {
    fun isDarkTheme(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun accentColor(isDark: Boolean): Int =
        if (isDark) Color.rgb(97, 179, 156) else Color.rgb(48, 122, 105)

    fun amberColor(isDark: Boolean): Int =
        if (isDark) Color.rgb(227, 171, 92) else Color.rgb(194, 125, 41)

    fun surfaceBackground(isDark: Boolean): Int =
        if (isDark) Color.rgb(28, 31, 31) else Color.rgb(246, 246, 244)

    fun statsSurfaceBackground(isDark: Boolean): Int =
        if (isDark) Color.rgb(26, 38, 36) else Color.rgb(232, 245, 240)

    fun primaryText(isDark: Boolean): Int =
        if (isDark) Color.rgb(242, 244, 243) else Color.rgb(24, 28, 27)

    fun secondaryText(isDark: Boolean): Int =
        if (isDark) Color.argb(175, 224, 230, 228) else Color.argb(160, 28, 34, 32)

    fun dividerColor(isDark: Boolean): Int =
        if (isDark) Color.argb(36, 255, 255, 255) else Color.argb(24, 0, 0, 0)

    /** Muted ambient backdrop derived from a cover's dominant color so white foregrounds stay legible. */
    fun ambientBackgroundColor(rgba: WidgetColorRGBA?, isDark: Boolean): Int {
        if (rgba == null) {
            return if (isDark) Color.rgb(41, 43, 41) else Color.rgb(99, 107, 99)
        }
        val source = Color.rgb(
            (rgba.r.coerceIn(0.0, 1.0) * 255).roundToInt(),
            (rgba.g.coerceIn(0.0, 1.0) * 255).roundToInt(),
            (rgba.b.coerceIn(0.0, 1.0) * 255).roundToInt(),
        )
        val hsv = FloatArray(3)
        Color.colorToHSV(source, hsv)
        val mutedSat = (hsv[1] * 0.42f).coerceIn(0.08f, 0.30f)
        val targetVal = if (isDark) 0.24f else 0.42f
        return Color.HSVToColor(floatArrayOf(hsv[0], mutedSat, targetVal))
    }

    fun extractDominantColor(bitmap: Bitmap): WidgetColorRGBA? {
        val sample = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        var wSum = 0.0
        val hsv = FloatArray(3)
        for (y in 0 until sample.height) {
            for (x in 0 until sample.width) {
                val pixel = sample.getPixel(x, y)
                if (Color.alpha(pixel) < 180) continue
                Color.colorToHSV(pixel, hsv)
                val sat = hsv[1]
                val v = hsv[2]
                // Skip near-white/near-black extremes while weighting saturated mid-tones higher.
                if (v < 0.08f || (v > 0.94f && sat < 0.12f)) continue
                val weight = 0.25 + sat.toDouble() * 1.5 + (1.0 - kotlin.math.abs(v - 0.5)) * 0.5
                rSum += Color.red(pixel) * weight
                gSum += Color.green(pixel) * weight
                bSum += Color.blue(pixel) * weight
                wSum += weight
            }
        }
        if (sample !== bitmap) sample.recycle()
        if (wSum <= 0.0) return null
        return WidgetColorRGBA(
            r = (rSum / wSum / 255.0).coerceIn(0.0, 1.0),
            g = (gSum / wSum / 255.0).coerceIn(0.0, 1.0),
            b = (bSum / wSum / 255.0).coerceIn(0.0, 1.0),
            a = 1.0,
        )
    }

    /** Scales down raw cover bytes to a widget-friendly JPEG thumbnail and extracts dominant color. */
    fun prepareCoverThumbnail(rawBytes: ByteArray, maxPixelSize: Int = 260): Pair<ByteArray, WidgetColorRGBA?>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null
        var sampleSize = 1
        while (longest / (sampleSize * 2) >= maxPixelSize) {
            sampleSize *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            rawBytes,
            0,
            rawBytes.size,
            BitmapFactory.Options().apply { inSampleSize = sampleSize },
        ) ?: return null
        val scale = min(1f, maxPixelSize.toFloat() / max(decoded.width, decoded.height).toFloat())
        val scaled = if (scale < 0.99f) {
            Bitmap.createScaledBitmap(
                decoded,
                max(1, (decoded.width * scale).roundToInt()),
                max(1, (decoded.height * scale).roundToInt()),
                true,
            )
        } else {
            decoded
        }
        val dominant = extractDominantColor(scaled)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        return out.toByteArray() to dominant
    }

    fun loadCoverBitmap(context: Context, fileName: String?): Bitmap? {
        val file = WidgetSnapshotStore.coverFile(context, fileName) ?: return null
        if (!file.exists()) return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    /** Exact 32x32 viewBox Bookdock sail & open-book mark matching iOS `BookDockBrandMarkShape`. */
    fun renderBrandMarkBitmap(color: Int, sizePx: Int = 64): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val s = sizePx / 32f
        val path = Path().apply {
            // Main right sail
            moveTo(15.2f * s, 3.2f * s)
            cubicTo(15.2f * s, 2.4f * s, 16.1f * s, 2.0f * s, 16.8f * s, 2.5f * s)
            cubicTo(22.4f * s, 6.6f * s, 25.6f * s, 12.2f * s, 25.3f * s, 18.8f * s)
            cubicTo(25.3f * s, 19.5f * s, 24.6f * s, 20.0f * s, 23.9f * s, 19.9f * s)
            cubicTo(20.8f * s, 19.3f * s, 17.8f * s, 19.4f * s, 15.2f * s, 20.0f * s)
            lineTo(15.2f * s, 3.2f * s)
            close()

            // Secondary left sail
            moveTo(13.2f * s, 8.2f * s)
            cubicTo(13.2f * s, 7.5f * s, 12.3f * s, 7.2f * s, 11.8f * s, 7.7f * s)
            cubicTo(8.4f * s, 10.9f * s, 6.6f * s, 14.7f * s, 6.8f * s, 18.9f * s)
            cubicTo(6.8f * s, 19.5f * s, 7.4f * s, 20.0f * s, 8.1f * s, 19.9f * s)
            cubicTo(9.9f * s, 19.5f * s, 11.6f * s, 19.4f * s, 13.2f * s, 19.8f * s)
            lineTo(13.2f * s, 8.2f * s)
            close()

            // Open-book hull
            moveTo(2.6f * s, 22.8f * s)
            cubicTo(7.2f * s, 21.4f * s, 11.7f * s, 21.4f * s, 15.6f * s, 22.9f * s)
            cubicTo(15.9f * s, 23.0f * s, 16.1f * s, 23.0f * s, 16.4f * s, 22.9f * s)
            cubicTo(20.3f * s, 21.4f * s, 24.8f * s, 21.4f * s, 29.4f * s, 22.8f * s)
            cubicTo(30.1f * s, 23.0f * s, 30.3f * s, 23.8f * s, 29.8f * s, 24.3f * s)
            cubicTo(27.2f * s, 26.8f * s, 22.2f * s, 27.6f * s, 16.8f * s, 28.6f * s)
            cubicTo(16.3f * s, 28.7f * s, 15.7f * s, 28.7f * s, 15.2f * s, 28.6f * s)
            cubicTo(9.8f * s, 27.6f * s, 4.8f * s, 26.8f * s, 2.2f * s, 24.3f * s)
            cubicTo(1.7f * s, 23.8f * s, 1.9f * s, 23.0f * s, 2.6f * s, 22.8f * s)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        canvas.drawPath(path, paint)
        return bitmap
    }

    /** Draws a subtle circular goal ring for the Continue Reading footer strip. */
    fun renderMiniGoalRingBitmap(ratio: Double, completed: Boolean, sizePx: Int = 44): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stroke = sizePx * 0.14f
        val inset = stroke / 2f + 1f
        val rect = RectF(inset, inset, sizePx - inset, sizePx - inset)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(82, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = stroke
        }
        canvas.drawOval(rect, trackPaint)

        val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
        }
        val sweep = (ratio.coerceIn(0.02, 1.0) * 360.0).toFloat()
        canvas.drawArc(rect, -90f, sweep, false, progressPaint)

        if (completed) {
            val check = Path().apply {
                moveTo(sizePx * 0.30f, sizePx * 0.52f)
                lineTo(sizePx * 0.45f, sizePx * 0.67f)
                lineTo(sizePx * 0.72f, sizePx * 0.36f)
            }
            val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = stroke * 0.85f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            canvas.drawPath(check, checkPaint)
        }
        return bitmap
    }

    /** Draws the 180-degree reading goal arc gauge with optional overflow split notch and hero value. */
    fun renderArcGaugeBitmap(
        ratio: Double,
        clampedRatio: Double,
        isOverflow: Boolean,
        heroValue: String,
        heroUnit: String,
        isDark: Boolean,
        widthPx: Int = 384,
        heightPx: Int = 212,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val accent = accentColor(isDark)
        val stroke = widthPx * 0.056f
        val inset = stroke / 2f + 2f
        val radius = min(widthPx / 2f - inset, heightPx - inset - 4f)
        val cx = widthPx / 2f
        val cy = heightPx - inset - 4f
        val rect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)

        if (isOverflow && ratio > 1.0) {
            val targetFraction = (1.0 / ratio).toFloat().coerceIn(0.16f, 0.86f)
            val gap = 0.028f
            val baseEnd = max(0.02f, targetFraction - gap / 2f)
            val overStart = min(0.98f, targetFraction + gap / 2f)

            val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(110, Color.red(accent), Color.green(accent), Color.blue(accent))
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.BUTT
            }
            canvas.drawArc(rect, 180f, 180f * baseEnd, false, basePaint)

            val overPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.BUTT
            }
            canvas.drawArc(rect, 180f + 180f * overStart, 180f * (1f - overStart), false, overPaint)

            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            dotPaint.color = Color.argb(110, Color.red(accent), Color.green(accent), Color.blue(accent))
            canvas.drawCircle(cx - radius, cy, stroke / 2f, dotPaint)
            dotPaint.color = accent
            canvas.drawCircle(cx + radius, cy, stroke / 2f, dotPaint)
        } else {
            val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(if (isDark) 52 else 36, Color.red(accent), Color.green(accent), Color.blue(accent))
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawArc(rect, 180f, 180f, false, trackPaint)

            if (clampedRatio > 0.0) {
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = accent
                    style = Paint.Style.STROKE
                    strokeWidth = stroke
                    strokeCap = Paint.Cap.ROUND
                }
                val sweep = (clampedRatio.coerceIn(0.015, 1.0) * 180.0).toFloat()
                canvas.drawArc(rect, 180f, sweep, false, fillPaint)
            }
        }

        // Draw hero value + unit tucked comfortably inside the arc.
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryText(isDark)
            textSize = heightPx * 0.36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondaryText(isDark)
            textSize = heightPx * 0.145f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        val baselineY = cy - heightPx * 0.22f
        canvas.drawText(heroValue, cx, baselineY, valuePaint)
        canvas.drawText(heroUnit, cx, cy - heightPx * 0.04f, unitPaint)
        return bitmap
    }

    /** Draws a compact amber flame icon for reading streak badges. */
    fun renderFlameBitmap(color: Int, sizePx: Int = 36): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val s = sizePx / 24f
        val path = Path().apply {
            moveTo(12f * s, 2.2f * s)
            cubicTo(13.6f * s, 5.8f * s, 17.8f * s, 8.2f * s, 17.8f * s, 13.6f * s)
            cubicTo(17.8f * s, 17.6f * s, 15.1f * s, 20.8f * s, 12f * s, 20.8f * s)
            cubicTo(8.9f * s, 20.8f * s, 6.2f * s, 17.6f * s, 6.2f * s, 13.6f * s)
            cubicTo(6.2f * s, 11.1f * s, 7.3f * s, 9.0f * s, 8.8f * s, 7.6f * s)
            cubicTo(8.9f * s, 9.2f * s, 9.8f * s, 10.2f * s, 10.5f * s, 10.6f * s)
            cubicTo(9.9f * s, 7.8f * s, 10.6f * s, 4.8f * s, 12f * s, 2.2f * s)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        canvas.drawPath(path, paint)
        return bitmap
    }

    /** Draws a compact upward trend line icon for the Reading Statistics card header. */
    fun renderTrendIconBitmap(color: Int, sizePx: Int = 42): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val s = sizePx / 24f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.argb(190, Color.red(color), Color.green(color), Color.blue(color))
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * s
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val line = Path().apply {
            moveTo(3.5f * s, 16.5f * s)
            lineTo(9.5f * s, 10.5f * s)
            lineTo(13.5f * s, 14.5f * s)
            lineTo(20.5f * s, 7.5f * s)
        }
        val arrow = Path().apply {
            moveTo(15.5f * s, 7.5f * s)
            lineTo(20.5f * s, 7.5f * s)
            lineTo(20.5f * s, 12.5f * s)
        }
        canvas.drawPath(line, paint)
        canvas.drawPath(arrow, paint)
        return bitmap
    }

    /** Draws the 7-day weekly rhythm bar chart for the medium Reading Statistics widget. */
    fun renderWeeklyBarsBitmap(
        bars: List<WidgetDailyBar>,
        weekdayLabels: List<String>,
        isDark: Boolean,
        weekKey: String? = null,
        widthPx: Int = 360,
        heightPx: Int = 180,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val accent = accentColor(isDark)
        val inactive = Color.argb(46, Color.red(accent), Color.green(accent), Color.blue(accent))
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondaryText(isDark)
            textSize = heightPx * 0.145f
            textAlign = Paint.Align.CENTER
        }
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        val count = 7
        val padded = WidgetSnapshot.alignWeekBars(bars, weekKey)
        val maxSeconds = max(padded.maxOrNull() ?: 0, 1)
        val slotWidth = widthPx.toFloat() / count
        val barWidth = slotWidth * 0.56f
        val topPad = heightPx * 0.06f
        val labelArea = heightPx * 0.24f
        val maxBarHeight = heightPx - topPad - labelArea
        val radius = barWidth * 0.28f

        for (i in 0 until count) {
            val secs = padded[i]
            val ratio = secs.toFloat() / maxSeconds.toFloat()
            val barHeight = max(heightPx * 0.065f, maxBarHeight * ratio)
            val centerX = slotWidth * i + slotWidth / 2f
            val bottom = heightPx - labelArea
            val rect = RectF(centerX - barWidth / 2f, bottom - barHeight, centerX + barWidth / 2f, bottom)
            barPaint.color = if (secs > 0) accent else inactive
            canvas.drawRoundRect(rect, radius, radius, barPaint)
            val label = weekdayLabels.getOrNull(i) ?: ""
            canvas.drawText(label, centerX, heightPx - heightPx * 0.04f, labelPaint)
        }
        return bitmap
    }
}

object WidgetFormatters {
    fun durationShort(context: Context, seconds: Int): String {
        val clamped = max(0, seconds)
        if (clamped == 0) return context.getString(app.bookdock.android.R.string.widget_duration_minutes, 0)
        val totalMinutes = clamped / 60
        if (totalMinutes < 1) return context.getString(app.bookdock.android.R.string.widget_duration_lt_one_min)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours == 0 -> context.getString(app.bookdock.android.R.string.widget_duration_minutes, minutes)
            minutes == 0 || hours >= 100 -> context.getString(app.bookdock.android.R.string.widget_duration_hours, hours)
            else -> context.getString(app.bookdock.android.R.string.widget_duration_hours_minutes, hours, minutes)
        }
    }

    fun compactHero(context: Context, seconds: Int): Pair<String, String> {
        val clamped = max(0, seconds)
        if (clamped in 1..59) return "<1" to context.getString(app.bookdock.android.R.string.widget_unit_minutes_full)
        val totalMinutes = clamped / 60
        if (totalMinutes < 60) {
            return totalMinutes.toString() to context.getString(app.bookdock.android.R.string.widget_unit_minutes_full)
        }
        val hours = totalMinutes / 60.0
        val formatted = if (hours >= 100.0) {
            hours.roundToInt().toString()
        } else {
            String.format(Locale.ROOT, "%.1f", hours).removeSuffix(".0")
        }
        return formatted to context.getString(app.bookdock.android.R.string.widget_unit_hours_full)
    }

    fun wordCount(context: Context, words: Int): String =
        if (words >= 10_000) {
            context.getString(app.bookdock.android.R.string.widget_words_wan, words / 10_000.0)
        } else {
            context.getString(app.bookdock.android.R.string.widget_words_exact, words)
        }
}
