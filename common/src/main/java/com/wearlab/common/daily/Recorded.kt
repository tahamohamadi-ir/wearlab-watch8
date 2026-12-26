package com.wearlab.common.daily

import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** One position of a workout; [t] = seconds from its start. */
class Fix(val t: Int, val lat: Double, val lon: Double)

/** A workout the wearer started on the watch. It travels as one event of type [TYPE], at its start; heart rate is in the minute rows. */
class Recorded(val startMs: Long, val endMs: Long, val kind: String, val activeSec: Int, val meters: Double?, val kcal: Double?, val hrMean: Double?, val hrMax: Double?, val route: List<Fix>) {
    fun event() = DayEvent(startMs, TYPE, JSONObject().put("kind", kind).put("end", endMs).put("active_s", activeSec).apply {
        meters?.let { put("m", Math.round(it)) }; kcal?.let { put("kcal", Math.round(it)) }; hrMean?.let { put("hr_mean", Math.round(it)) }; hrMax?.let { put("hr_max", Math.round(it)) }
        if (route.size > 1) put("route", pack(route))
    }.toString())
    /** Seconds per kilometre; null when it would be noise. */
    val pace: Double? get() = meters?.takeIf { it >= 200 && activeSec > 0 }?.let { activeSec / (it / 1000) }

    companion object {
        const val TYPE = "workout"
        val KINDS = listOf("walk", "run", "bike", "strength", "other")
        fun outdoor(kind: String) = kind == "walk" || kind == "run" || kind == "bike"

        fun of(e: DayEvent): Recorded? = runCatching { val j = JSONObject(e.json); fun d(k: String) = if (j.has(k)) j.getDouble(k) else null
            Recorded(e.utcMs, j.getLong("end"), j.getString("kind"), j.getInt("active_s"), d("m"), d("kcal"), d("hr_mean"), d("hr_max"), unpack(j.optString("route"))) }.getOrNull()?.takeIf { it.endMs > it.startMs }

        /** Differences in seconds and 1e-5 degrees (about a metre), so an hour outdoors stays small. */
        fun pack(r: List<Fix>): String { var t = 0; var a = 0L; var b = 0L
            return r.joinToString(";") { f -> val x = (f.lat * 1e5).roundToLong(); val y = (f.lon * 1e5).roundToLong(); "${f.t - t} ${x - a} ${y - b}".also { t = f.t; a = x; b = y } } }
        fun unpack(s: String): List<Fix> { if (s.isBlank()) return emptyList(); var t = 0; var a = 0L; var b = 0L
            return s.split(';').map { val p = it.split(' '); t += p[0].toInt(); a += p[1].toLong(); b += p[2].toLong(); Fix(t, a / 1e5, b / 1e5) } }

        fun metres(a: Fix, b: Fix): Double { val r = Math.PI / 180; val h = sin((b.lat - a.lat) * r / 2).let { it * it } + cos(a.lat * r) * cos(b.lat * r) * sin((b.lon - a.lon) * r / 2).let { it * it }
            return 2 * 6_371_000 * asin(sqrt(h)) }
    }
}
