package com.wearlab.common.daily

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Port of `analysis/wearlab/daily.py`, function by function; `DailyParityTest` checks both against the same data. The rules are the same:
 * published transparent quantities, comparison with the wearer's own past only, missing data stays missing, "goes together" never "causes".
 */
object Daily {
    const val DAY = 1440
    const val MIN_NIGHTS = 14
    const val RANGE_DAYS = 28

    enum class State { MISSING, LEARNING, BELOW, USUAL, ABOVE }
    class Range(val n: Int, val median: Double, val lo: Double, val hi: Double) { val ready get() = n >= MIN_NIGHTS }
    class Trend(val state: State, val weekMs: Double = Double.NaN, val lo: Double = Double.NaN, val hi: Double = Double.NaN)
    class Rise(val start: Int, val minutes: Int, val aboveBpm: Double)
    class Bout(val start: Int, val end: Int, val run: Boolean)
    class Active(val moderate: Int, val vigorous: Int) { val who get() = moderate + 2 * vigorous }
    class Together(val x: String, val y: String, val rho: Double, val n: Int, val p: Double, val tested: Int)

    fun runs(n: Int, on: (Int) -> Boolean): List<IntArray> {
        val out = ArrayList<IntArray>(); var a = -1
        for (i in 0..n) { val v = i < n && on(i); if (v && a < 0) a = i; if (!v && a >= 0) { out += intArrayOf(a, i); a = -1 } }
        return out
    }

    // -------------------------------------------------------------------------------- sleep

    /** van Hees 2015: no z-angle change above 5 degrees for at least 5 minutes; [move] adds changes inside a minute. */
    fun sustainedInactivity(angle: DoubleArray, worn: BooleanArray, move: DoubleArray? = null, deg: Double = 5.0, minutes: Int = 5): BooleanArray {
        val out = BooleanArray(angle.size); var start = 0
        for (i in 0..angle.size) {
            val moved = i == angle.size || !worn[i] || angle[i].isNaN() || (i > 0 && abs(angle[i] - angle[i - 1]) > deg) || (move != null && move[i] > deg)
            if (moved) { if (i - start >= minutes) out.fill(true, start, i); start = i + 1 }
        }
        return out
    }

    /** Main sleep: still blocks > 30 min, gaps < 60 min bridged, the longest of at least 2 h (last steps of HDCZA). */
    fun sleepPeriod(still: BooleanArray, from: Int, to: Int, minBlock: Int = 30, bridge: Int = 60): IntArray? {
        val merged = ArrayList<IntArray>()
        for (r in runs(to - from) { still[from + it] }) {
            if (r[1] - r[0] <= minBlock) continue
            if (merged.isNotEmpty() && r[0] - merged.last()[1] < bridge) merged.last()[1] = r[1] else merged += r
        }
        val b = merged.maxByOrNull { it[1] - it[0] } ?: return null
        return if (b[1] - b[0] >= 120) intArrayOf(b[0] + from, b[1] + from) else null
    }

    fun sleepRegularity(asleep: BooleanArray, valid: BooleanArray, from: Int, to: Int, minPairsH: Int = 120): Double? {
        var n = 0; var same = 0
        for (i in from until to - DAY) if (valid[i] && valid[i + DAY]) { n++; if (asleep[i] == asleep[i + DAY]) same++ }
        return if (n < minPairsH * 60) null else 200.0 * same / n - 100
    }

    // -------------------------------------------------------------------------------- heart

    /** Lowest 30-minute mean of still, valid minutes. */
    fun restingHr(hr: DoubleArray, still: BooleanArray, from: Int, to: Int, width: Int = 30): Double? {
        var best = Double.NaN; var s = 0.0; var n = 0; var total = 0
        fun ok(i: Int) = still[i] && !hr[i].isNaN()
        for (i in from until to) {
            if (ok(i)) { s += hr[i]; n++; total++ }
            if (i - width >= from && ok(i - width)) { s -= hr[i - width]; n-- }
            if (i - from >= width - 1 && n >= 0.8 * width) { val m = s / n; if (best.isNaN() || m < best) best = m }
        }
        return if (total < width || best.isNaN()) null else best
    }

    /** Same artefact rule as features.py (20 % from the local median of 5); differences only between beats that really follow each other. */
    fun rmssd(runs: List<IntArray>, minBeats: Int = 100): Double? {
        val x = ArrayList<Int>(); val id = ArrayList<Int>()
        runs.forEachIndexed { r, a -> a.forEach { x += it; id += r } }
        val keep = BooleanArray(x.size) { true }
        if (x.size >= 3) for (i in x.indices) {
            val m = IntArray(5) { k -> x[(i + k - 2).coerceIn(0, x.size - 1)] }.also { it.sort() }[2]
            keep[i] = abs(x[i] - m) <= 0.20 * m
        }
        if (keep.count { it } < minBeats) return null
        var s = 0.0; var n = 0
        for (i in 1 until x.size) if (keep[i] && keep[i - 1] && id[i] == id[i - 1]) { val d = (x[i] - x[i - 1]).toDouble(); s += d * d; n++ }
        return if (n >= maxOf(5, minBeats / 2)) sqrt(s / n) else null
    }

    /** Median over the 5-minute segments of the night; at least 6 usable segments. */
    fun nightHrv(segments: List<Double>): Double? = if (segments.size >= 6) Stats.median(segments.toDoubleArray()) else null

    /** Own usual heart rate by hour: 10th-90th percentile of the previous 28 days without walking minutes; null below 7 days. */
    fun hourlyBand(hr: DoubleArray, steps: IntArray, today: Int): Array<DoubleArray?> {
        val v = Array(24) { ArrayList<Double>() }; val days = Array(24) { HashSet<Int>() }
        for (i in maxOf(0, (today - RANGE_DAYS) * DAY) until today * DAY) if (!hr[i].isNaN() && steps[i] < 60) { val h = i % DAY / 60; v[h].add(hr[i]); days[h].add(i / DAY) }
        return Array(24) { h -> if (days[h].size < 7) null else v[h].toDoubleArray().also { it.sort() }.let { doubleArrayOf(Stats.percentileSorted(it, 10.0), Stats.percentileSorted(it, 90.0)) } }
    }

    /** Hours whose usual range comes mostly from sleep. It says nothing about being awake then, so a late evening is not a "rise". */
    fun sleepingHours(hr: DoubleArray, steps: IntArray, asleep: BooleanArray, today: Int): Set<Int> {
        val all = IntArray(24); val z = IntArray(24)
        for (i in maxOf(0, (today - RANGE_DAYS) * DAY) until today * DAY) if (!hr[i].isNaN() && steps[i] < 60) { val h = i % DAY / 60; all[h]++; if (asleep[i]) z[h]++ }
        return (0 until 24).filter { all[it] > 0 && z[it] * 2 > all[it] }.toSet()
    }

    /** At least 10 min, on average [minAbove] bpm above the own range, with no walking then or in the 30 min before. One minute in ten is above a 90th percentile anyway. The app asks; it does not call this stress. */
    fun unexplainedRises(hr: DoubleArray, steps: IntArray, band: Array<DoubleArray?>, asleep: BooleanArray, from: Int, to: Int, minLen: Int = 10, cooldown: Int = 30, bridge: Int = 12, minAbove: Double = 5.0): List<Rise> {
        val n = to - from; val on = BooleanArray(n); val free = BooleanArray(n); var lastWalk = -9999
        for (k in 0 until n) {
            val i = from + k
            if (steps[i] >= 60) lastWalk = k
            if (asleep[i] || k - lastWalk <= cooldown) continue
            if (hr[i].isNaN()) { free[k] = true; continue }
            val hi = band[k / 60 % 24]?.get(1) ?: continue
            var s = 0.0; var c = 0
            for (j in maxOf(0, k - 2)..minOf(n - 1, k + 2)) if (!hr[from + j].isNaN()) { s += hr[from + j]; c++ }
            on[k] = s / c > hi
        }
        // By day about one minute in ten is measured: unmeasured gaps between two raised readings are joined.
        for ((a, b) in runs(n) { !on[it] }) if (a > 0 && b < n && b - a <= bridge && (a until b).all { free[it] }) on.fill(true, a, b)
        return runs(n) { on[it] }.filter { it[1] - it[0] >= minLen }.map { (a, b) -> Rise(a, b - a, (a until b).filter { !hr[from + it].isNaN() && band[it / 60 % 24] != null }.map { hr[from + it] - band[it / 60 % 24]!![1] }.average()) }.filter { it.aboveBpm >= minAbove }
    }

    // -------------------------------------------------------------------------------- activity

    fun activeMinutes(steps: IntArray, from: Int, to: Int) = Active((from until to).count { steps[it] in 100..129 }, (from until to).count { steps[it] >= 130 })

    /** Walks and runs: at least 60 steps/min for 10 min, pauses up to 2 min bridged. */
    fun bouts(steps: IntArray, from: Int, to: Int, minLen: Int = 10): List<Bout> {
        val n = to - from; val m = BooleanArray(n) { steps[from + it] >= 60 }
        for ((a, b) in runs(n) { !m[it] }) if (a > 0 && b < n && b - a <= 2) m.fill(true, a, b)
        return runs(n) { m[it] }.filter { it[1] - it[0] >= minLen }.map { (a, b) -> Bout(a, b, Stats.median(DoubleArray(b - a) { steps[from + a + it].toDouble() }) >= 140) }
    }

    fun hrZones(hr: List<Double>, rest: Double, max: Double): IntArray {
        val z = IntArray(5)
        for (v in hr) if (!v.isNaN()) { val r = (v - rest) / (max - rest); if (r >= .5) z[when { r < .6 -> 0; r < .7 -> 1; r < .8 -> 2; r < .9 -> 3; else -> 4 }]++ }
        return z
    }

    fun trimp(hr: List<Double>, rest: Double, max: Double) = hr.filter { !it.isNaN() }.sumOf { val r = ((it - rest) / (max - rest)).coerceIn(0.0, 1.0); r * 0.75 * exp(1.8 * r) }

    // -------------------------------------------------------------------------------- own range

    /** Median +- 1.28 robust SD of the last 28 values before the day judged. */
    fun ownRange(history: List<Double?>): Range {
        val x = history.takeLast(RANGE_DAYS).filterNotNull().toDoubleArray()
        if (x.size < MIN_NIGHTS) return Range(x.size, Double.NaN, Double.NaN, Double.NaN)
        val m = Stats.median(x); val sd = 1.4826 * Stats.median(DoubleArray(x.size) { abs(x[it] - m) })
        return Range(x.size, m, m - 1.28 * sd, m + 1.28 * sd)
    }

    fun compare(v: Double?, r: Range) = when { v == null -> State.MISSING; !r.ready -> State.LEARNING; v > r.hi -> State.ABOVE; v < r.lo -> State.BELOW; else -> State.USUAL }

    /** 7-day mean of ln RMSSD against the preceding 28 days +- 0.5 SD. */
    fun hrvTrend(rmssd: List<Double?>): Trend {
        val x = List(maxOf(0, 35 - rmssd.size)) { null } + rmssd
        val wk = x.takeLast(7).filterNotNull().map { ln(it) }; val ref = x.dropLast(7).takeLast(28).filterNotNull().map { ln(it) }
        if (wk.size < 5 || ref.size < MIN_NIGHTS) return Trend(State.LEARNING)
        val m = wk.average(); val mu = ref.average(); val sd = sqrt(ref.sumOf { (it - mu) * (it - mu) } / (ref.size - 1))
        return Trend(if (m > mu + .5 * sd) State.ABOVE else if (m < mu - .5 * sd) State.BELOW else State.USUAL, exp(m), exp(mu - .5 * sd), exp(mu + .5 * sd))
    }

    /** Two nights in a row with at least two of: heart rate up, HRV down, skin temperature up. A prompt to take note, not a diagnosis. */
    fun severalSigns(nightHr: List<Double?>, hrv: List<Double?>, skin: List<Double?>, day: Int): Boolean = day >= 1 && listOf(day - 1, day).all { d ->
        listOf(
            compare(nightHr[d], ownRange(nightHr.subList(0, d))) == State.ABOVE, compare(hrv[d], ownRange(hrv.subList(0, d))) == State.BELOW,
            compare(skin[d], ownRange(skin.subList(0, d))) == State.ABOVE,
        ).count { it } >= 2
    }

    // -------------------------------------------------------------------------------- associations

    private fun detrend(s: List<Double?>) = DoubleArray(s.size) { i ->
        val v = s[i] ?: return@DoubleArray Double.NaN
        v - Stats.median((maxOf(0, i - 3)..minOf(s.size - 1, i + 3)).mapNotNull { s[it] }.toDoubleArray())
    }

    private fun autocorr(r: DoubleArray, lags: Int): DoubleArray {
        val m = r.average(); val z = DoubleArray(r.size) { r[it] - m }; val d = Stats.dot(z, z)
        return DoubleArray(lags) { k -> var s = 0.0; for (i in 0 until z.size - k - 1) s += z[i] * z[i + k + 1]; s / d }
    }

    /**
     * Which daily measures go together with how the wearer felt: Spearman between deviations from the 7-day running median, effective
     * sample size (Bartlett), Benjamini-Hochberg over every pair tested, |rho| >= 0.3, same direction in both halves, and nothing a
     * stronger measure already explains.
     */
    fun associations(x: Map<String, List<Double?>>, y: Map<String, List<Double?>>, minN: Int = 21, q: Double = 0.10): List<Together> {
        val dx = x.mapValues { detrend(it.value) }; val dy = y.mapValues { detrend(it.value) }
        class R(val x: String, val y: String, val rho: Double, val n: Int, val steady: Boolean, val p: Double)
        val res = ArrayList<R>()
        for ((kx, a) in dx) for ((ky, b) in dy) {
            val ok = a.indices.filter { !a[it].isNaN() && !b[it].isNaN() }; val n = ok.size
            if (n < minN) continue
            val va = DoubleArray(n) { a[ok[it]] }; val vb = DoubleArray(n) { b[ok[it]] }
            if (va.max() == va.min() || vb.max() == vb.min()) continue
            val ra = Stats.rank(va); val rb = Stats.rank(vb); val rho = Stats.pearson(ra, rb)
            val ca = autocorr(ra, 7); val cb = autocorr(rb, 7)
            val nEff = (n / maxOf(1.0, 1 + 2 * Stats.dot(ca, cb))).coerceIn(5.0, n.toDouble())
            val t = abs(rho) * sqrt((nEff - 2) / maxOf(1 - rho * rho, 1e-9)); val h = n / 2
            val steady = listOf(0 to h, h to n).all { (p, r) -> sign(rho) * Stats.spearman(va.copyOfRange(p, r), vb.copyOfRange(p, r)) >= 0.15 }
            res += R(kx, ky, Math.rint(rho * 100) / 100, n, steady, Stats.tTwoSided(t, nEff - 2))
        }
        res.sortBy { it.p }
        val keep = res.indices.lastOrNull { res[it].p <= q * (it + 1) / res.size }?.plus(1) ?: 0
        val out = ArrayList<Together>()
        for (r in res.take(keep)) {
            if (abs(r.rho) < 0.3 || !r.steady) continue
            val known = out.filter { it.y == r.y }.map { dx.getValue(it.x) }
            if (known.isNotEmpty() && abs(partial(dx.getValue(r.x), dy.getValue(r.y), known)) < 0.3) continue
            out += Together(r.x, r.y, r.rho, r.n, r.p, res.size)
        }
        return out
    }

    private fun partial(a: DoubleArray, b: DoubleArray, given: List<DoubleArray>): Double {
        val ok = a.indices.filter { i -> !a[i].isNaN() && !b[i].isNaN() && given.none { it[i].isNaN() } }
        fun r(v: DoubleArray) = Stats.rank(DoubleArray(ok.size) { v[ok[it]] })
        val g = given.map { r(it) }
        return Stats.pearson(Stats.residuals(r(a), g), Stats.residuals(r(b), g))
    }
}
