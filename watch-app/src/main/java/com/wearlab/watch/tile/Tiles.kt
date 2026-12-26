package com.wearlab.watch.tile

import android.app.PendingIntent
import android.content.Intent
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.degrees
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders.*
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.data.*
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.google.common.util.concurrent.ListenableFuture
import com.wearlab.common.Words
import com.wearlab.watch.MainActivity
import com.wearlab.watch.daily.DailyEngine
import com.wearlab.watch.daily.DailyPrefs
import com.wearlab.watch.daily.DailyUi
import java.util.Calendar

/** Position of the last reading against the wearer's own range for this hour. A reading older than 20 minutes is not called "now". */
class HeartNow(u: DailyUi, band: Array<DoubleArray?>?, nowMs: Long = System.currentTimeMillis()) {
    private val hour = Calendar.getInstance().apply { timeInMillis = nowMs }[Calendar.HOUR_OF_DAY]
    val hr = u.hr?.takeIf { u.worn && nowMs - u.hrAtMs < 20 * 60_000L }
    val range = band?.get(hour)
    val out = hr != null && range != null && (hr > range[1] || hr < range[0])
    fun word(w: Words) = when {
        hr == null || range == null -> null
        hr > range[1] -> w("بالاتر از معمول", "above your usual")
        hr < range[0] -> w("پایین‌تر از معمول", "below your usual")
        else -> w("در محدوده‌ی شما", "in your range")
    }
}

/** One swipe from the watch face: heart rate, the wearer's own range, steps. */
class DayTile : TileService() {
    private fun text(s: String, size: Float, color: Long, bold: Boolean = false) = Text.Builder().setText(s).setMaxLines(1)
        .setFontStyle(FontStyle.Builder().setSize(sp(size)).setColor(argb(color.toInt())).setWeight(if (bold) FONT_WEIGHT_BOLD else FONT_WEIGHT_NORMAL).build()).build()
    private fun gap(h: Float) = Spacer.Builder().setHeight(dp(h)).build()

    private fun layout(): LayoutElement {
        val w = DailyPrefs.words(this); val u = DailyEngine.ui.value; val n = HeartNow(u, DailyPrefs.summary(this)?.band)
        val open = ModifiersBuilders.Clickable.Builder().setId("open").setOnClick(
            ActionBuilders.LaunchAction.Builder().setAndroidActivity(ActionBuilders.AndroidActivity.Builder().setPackageName(packageName).setClassName(MainActivity::class.java.name).build()).build(),
        ).build()
        val col = Column.Builder().setHorizontalAlignment(HORIZONTAL_ALIGN_CENTER)
        if (!DailyPrefs.enabled(this)) col.addContent(text("WearLab", 20f, 0xFFFFFFFF, true)).addContent(gap(4f)).addContent(text(w("برای روشن کردن پایش لمس کنید", "Tap to turn monitoring on"), 12f, 0xFF9DB3B8))
        else {
            col.addContent(text(n.hr?.let { w.num(it) } ?: "–", 48f, if (n.out) 0xFFFF7A8E else 0xFFFFFFFF))
                .addContent(text(n.word(w) ?: if (!u.worn) w("روی مچ نیست", "not worn") else w("ضربان در دقیقه", "beats per minute"), 13f, 0xFF9DB3B8))
                .addContent(gap(10f)).addContent(text(w.num(u.steps), 26f, 0xFFFFFFFF, true)).addContent(text((DailyPrefs.summary(this)?.goal ?: 0).let { g -> if (g > 0) w("قدم از ${w.num(g)}", "steps of ${w.num(g)}") else w("قدم", "steps") }, 13f, 0xFF9DB3B8))
        }
        val box = Box.Builder().setWidth(expand()).setHeight(expand()).setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(open).build()).addContent(col.build())
        n.range?.let { r ->
            // the bezel shows 40-140 bpm over the upper 240 degrees: own range and the present reading
            fun deg(v: Double) = ((v - 40) / 100).coerceIn(0.0, 1.0).toFloat() * 240f - 120f
            fun arc(a: Float, len: Float, c: Long, t: Float) = Arc.Builder().setAnchorAngle(degrees(a)).setAnchorType(ARC_ANCHOR_START)
                .addContent(ArcLine.Builder().setLength(degrees(len)).setThickness(dp(t)).setColor(argb(c.toInt())).build()).build()
            box.addContent(arc(-120f, 240f, 0xFF23383F, 6f)).addContent(arc(deg(r[0]), deg(r[1]) - deg(r[0]), 0xFF4A8A96, 6f))
            n.hr?.let { box.addContent(arc(deg(it.toDouble()) - 1.5f, 3f, if (n.out) 0xFFFF7A8E else 0xFFFFFFFF, 12f)) }
        }
        return box.build()
    }

    override fun onTileRequest(r: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> = CallbackToFutureAdapter.getFuture { c ->
        c.set(TileBuilders.Tile.Builder().setResourcesVersion("1").setFreshnessIntervalMillis(10 * 60_000L).setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout())).build()); "tile"
    }

    override fun onTileResourcesRequest(r: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { c -> c.set(ResourceBuilders.Resources.Builder().setVersion("1").build()); "resources" }
}

/** Steps of today on any watch face; the arc is the way to the goal, or to 10,000 when none is set. */
class StepsComplication : SuspendingComplicationDataSourceService() {
    private fun data(type: ComplicationType, n: Int, goal: Int, tap: PendingIntent?): ComplicationData? {
        val w = DailyPrefs.words(this); val t = PlainComplicationText.Builder(if (n >= 10_000) w.num(n / 1000.0, 1) + "k" else w.num(n)).build(); val d = PlainComplicationText.Builder("${w.num(n)} ${w("قدم", "steps")}").build()
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(t, d).setTitle(PlainComplicationText.Builder(w("قدم", "steps")).build()).setTapAction(tap).build()
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(minOf(n, goal).toFloat(), 0f, goal.toFloat(), d).setText(t).setTapAction(tap).build()
            else -> null
        }
    }
    override fun getPreviewData(type: ComplicationType) = data(type, 6200, 8000, null)
    override suspend fun onComplicationRequest(request: ComplicationRequest) = data(request.complicationType, DailyEngine.ui.value.steps, DailyPrefs.summary(this)?.goal?.takeIf { it > 0 } ?: 10_000, PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
}

/** Heart rate on any watch face; as a ranged value the arc is the wearer's own range for this hour. */
class HeartComplication : SuspendingComplicationDataSourceService() {
    private fun data(type: ComplicationType, hr: String, value: Float?, lo: Float, hi: Float, about: String, tap: PendingIntent?): ComplicationData? {
        val t = PlainComplicationText.Builder(hr).build(); val d = PlainComplicationText.Builder(about).build()
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(t, d).setTapAction(tap).build()
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder((value ?: lo).coerceIn(lo, hi), lo, hi, d).setText(t).setTapAction(tap).build()
            else -> null
        }
    }

    override fun getPreviewData(type: ComplicationType) = data(type, "68", 68f, 52f, 84f, "68 bpm", null)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val w = DailyPrefs.words(this); val n = HeartNow(DailyEngine.ui.value, DailyPrefs.summary(this)?.band)
        val lo = n.range?.get(0)?.toFloat() ?: 40f; val hi = maxOf(lo + 1, n.range?.get(1)?.toFloat() ?: 140f)
        val tap = PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return data(request.complicationType, n.hr?.let { w.num(it) } ?: "–", n.hr?.toFloat(), lo, hi, n.hr?.let { "${w.num(it)} ${w("ضربان در دقیقه", "beats per minute")}" } ?: w("داده‌ای نیست", "no data"), tap)
    }
}
