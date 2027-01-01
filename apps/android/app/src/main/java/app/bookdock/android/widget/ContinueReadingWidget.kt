package app.bookdock.android.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.currentState
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.bookdock.android.MainActivity
import app.bookdock.android.R
import kotlin.math.roundToInt

internal val WIDGET_MEDIUM_BREAKPOINT = 200.dp

internal fun deepLinkAction(context: Context, link: BookDockDeepLink): Action {
    val intent = Intent(Intent.ACTION_VIEW, link.toUri(), context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    return actionStartActivity(intent)
}

class ContinueReadingWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ContinueReadingWidget()
}

class ContinueReadingWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val revision = currentState(key = WIDGET_REVISION_KEY) ?: 0L
            val snapshot = remember(revision) { WidgetSnapshotStore.load(context)?.projected() }
            val isDark = WidgetGraphics.isDarkTheme(context)
            ContinueReadingContent(
                context = context,
                snapshot = snapshot,
                isDark = isDark,
            )
        }
    }
}

@Composable
private fun ContinueReadingContent(
    context: Context,
    snapshot: WidgetSnapshot?,
    isDark: Boolean,
) {
    val book = snapshot?.recentBook
    val size = LocalSize.current
    val isMedium = size.width >= WIDGET_MEDIUM_BREAKPOINT
    val destination = book?.deepLink ?: BookDockDeepLink.Archive
    val bgColor = if (book != null) {
        Color(WidgetGraphics.ambientBackgroundColor(book.ambientColor, isDark))
    } else {
        Color(WidgetGraphics.surfaceBackground(isDark))
    }

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(bgColor)
            .clickable(deepLinkAction(context, destination)),
    ) {
        if (book != null) {
            if (isMedium) {
                ContinueReadingMedium(context, book, snapshot.goals, isDark)
            } else {
                ContinueReadingSmall(context, book, snapshot.goals)
            }
        } else {
            ContinueReadingEmpty(context, isDark)
        }
    }
}

@Composable
private fun ContinueReadingSmall(
    context: Context,
    book: WidgetBookSnapshot,
    goals: WidgetGoalSnapshot,
) {
    val brandBitmap = remember { WidgetGraphics.renderBrandMarkBitmap(android.graphics.Color.argb(225, 255, 255, 255), 54) }
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .defaultWeight()
                .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            CoverArtwork(context, book, widthDp = 68, heightDp = 96)
            Spacer(modifier = GlanceModifier.defaultWeight())
            Image(
                provider = ImageProvider(brandBitmap),
                contentDescription = context.getString(R.string.app_name),
                modifier = GlanceModifier.size(18.dp),
            )
        }
        FooterStrip(context, book, goals, horizontalPaddingDp = 12)
    }
}

@Composable
private fun ContinueReadingMedium(
    context: Context,
    book: WidgetBookSnapshot,
    goals: WidgetGoalSnapshot,
    isDark: Boolean,
) {
    val brandBitmap = remember { WidgetGraphics.renderBrandMarkBitmap(android.graphics.Color.argb(200, 255, 255, 255), 48) }
    val white = ColorProvider(Color.White)
    val whiteMuted = ColorProvider(Color.White.copy(alpha = 0.78f))

    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .defaultWeight()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverArtwork(context, book, widthDp = 68, heightDp = 96)
            Spacer(modifier = GlanceModifier.width(14.dp))
            Column(
                modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = book.title,
                        style = TextStyle(color = white, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                        maxLines = 2,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    Image(
                        provider = ImageProvider(brandBitmap),
                        contentDescription = context.getString(R.string.app_name),
                        modifier = GlanceModifier.size(15.dp),
                    )
                }
                if (!book.author.isNullOrBlank()) {
                    Spacer(modifier = GlanceModifier.height(3.dp))
                    Text(
                        text = book.author,
                        style = TextStyle(color = whiteMuted, fontSize = 12.sp),
                        maxLines = 1,
                    )
                }
                val progress = book.progress
                if (progress != null) {
                    Spacer(modifier = GlanceModifier.defaultWeight())
                    val clamped = progress.coerceIn(0.0, 1.0)
                    val pct = (clamped * 100.0).roundToInt()
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LinearProgressIndicator(
                            progress = clamped.toFloat(),
                            modifier = GlanceModifier.defaultWeight().height(4.dp),
                            color = ColorProvider(Color.White.copy(alpha = if (isDark) 0.90f else 0.95f)),
                            backgroundColor = ColorProvider(Color.White.copy(alpha = 0.26f)),
                        )
                        Spacer(modifier = GlanceModifier.width(8.dp))
                        Text(
                            text = "$pct%",
                            style = TextStyle(color = whiteMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        FooterStrip(context, book, goals, horizontalPaddingDp = 16)
    }
}

@Composable
private fun CoverArtwork(
    context: Context,
    book: WidgetBookSnapshot,
    widthDp: Int,
    heightDp: Int,
) {
    val coverBitmap = WidgetGraphics.loadCoverBitmap(context, book.coverFileName)
    if (coverBitmap != null) {
        Image(
            provider = ImageProvider(coverBitmap),
            contentDescription = book.title,
            contentScale = ContentScale.Crop,
            modifier = GlanceModifier
                .width(widthDp.dp)
                .height(heightDp.dp)
                .cornerRadius(7.dp),
        )
    } else {
        Box(
            modifier = GlanceModifier
                .width(widthDp.dp)
                .height(heightDp.dp)
                .cornerRadius(7.dp)
                .background(Color.White.copy(alpha = 0.20f))
                .padding(7.dp),
            contentAlignment = Alignment.BottomStart,
        ) {
            Column(modifier = GlanceModifier.fillMaxWidth()) {
                Text(
                    text = book.title,
                    style = TextStyle(color = ColorProvider(Color.White), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    maxLines = 3,
                )
                if (!book.author.isNullOrBlank()) {
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = book.author,
                        style = TextStyle(color = ColorProvider(Color.White.copy(alpha = 0.78f)), fontSize = 8.sp),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun FooterStrip(
    context: Context,
    book: WidgetBookSnapshot,
    goals: WidgetGoalSnapshot,
    horizontalPaddingDp: Int,
) {
    val white = ColorProvider(Color.White)
    val dailyTarget = goals.goals.dailySeconds
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.22f))
            .padding(horizontal = horizontalPaddingDp.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dailyTarget != null && dailyTarget > 0) {
            val ratio = (goals.todaySeconds.toDouble() / dailyTarget.toDouble()).coerceIn(0.0, 1.0)
            val completed = goals.todaySeconds >= dailyTarget
            val ringBitmap = WidgetGraphics.renderMiniGoalRingBitmap(ratio, completed, sizePx = 40)
            Image(
                provider = ImageProvider(ringBitmap),
                contentDescription = null,
                modifier = GlanceModifier.size(13.dp),
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            val label = if (completed) {
                context.getString(R.string.widget_daily_goal_met)
            } else {
                val remaining = (dailyTarget - goals.todaySeconds).coerceAtLeast(0)
                context.getString(
                    R.string.widget_goal_remaining_today,
                    WidgetFormatters.durationShort(context, remaining),
                )
            }
            Text(
                text = label,
                style = TextStyle(color = white, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
        } else if (book.progress != null) {
            val pct = (book.progress.coerceIn(0.0, 1.0) * 100.0).roundToInt()
            Text(
                text = context.getString(R.string.widget_progress_resume, pct),
                style = TextStyle(color = white, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
        } else {
            Text(
                text = book.title,
                style = TextStyle(color = white, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ContinueReadingEmpty(context: Context, isDark: Boolean) {
    val accent = ColorProvider(Color(WidgetGraphics.accentColor(isDark)))
    val primary = ColorProvider(Color(WidgetGraphics.primaryText(isDark)))
    val secondary = ColorProvider(Color(WidgetGraphics.secondaryText(isDark)))
    val brandBitmap = remember(isDark) { WidgetGraphics.renderBrandMarkBitmap(WidgetGraphics.accentColor(isDark), 64) }

    Column(
        modifier = GlanceModifier.fillMaxSize().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(brandBitmap),
            contentDescription = context.getString(R.string.app_name),
            modifier = GlanceModifier.size(26.dp),
        )
        Spacer(modifier = GlanceModifier.defaultWeight())
        Text(
            text = context.getString(R.string.widget_continue_title),
            style = TextStyle(color = primary, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
        Spacer(modifier = GlanceModifier.height(2.dp))
        Text(
            text = context.getString(R.string.widget_continue_empty),
            style = TextStyle(color = secondary, fontSize = 12.sp),
            maxLines = 2,
        )
    }
}
