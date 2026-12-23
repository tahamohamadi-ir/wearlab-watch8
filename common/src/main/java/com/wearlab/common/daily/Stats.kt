package com.wearlab.common.daily

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sqrt

/** The few numerical routines the analysis needs, matching numpy / scipy (tested against them). */
object Stats {
    /** Linear-interpolation percentile (numpy default); [v] must be sorted and non-empty. */
    fun percentileSorted(v: DoubleArray, p: Double): Double {
        val x = (v.size - 1) * p / 100; val i = floor(x).toInt()
        return if (i + 1 >= v.size) v.last() else v[i] + (v[i + 1] - v[i]) * (x - i)
    }

    fun median(v: DoubleArray): Double = if (v.isEmpty()) Double.NaN else v.sortedArray().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

    /** Ranks from 1, ties get their average. */
    fun rank(v: DoubleArray): DoubleArray {
        val o = v.indices.sortedBy { v[it] }; val r = DoubleArray(v.size)
        var i = 0
        while (i < o.size) {
            var j = i
            while (j + 1 < o.size && v[o[j + 1]] == v[o[i]]) j++
            for (k in i..j) r[o[k]] = (i + j) / 2.0 + 1
            i = j + 1
        }
        return r
    }

    fun pearson(a: DoubleArray, b: DoubleArray): Double {
        val ma = a.average(); val mb = b.average(); var s = 0.0; var x = 0.0; var y = 0.0
        for (i in a.indices) { s += (a[i] - ma) * (b[i] - mb); x += (a[i] - ma) * (a[i] - ma); y += (b[i] - mb) * (b[i] - mb) }
        return s / sqrt(x * y)
    }

    fun spearman(a: DoubleArray, b: DoubleArray) = pearson(rank(a), rank(b))

    /** Two-sided p of Student's t. */
    fun tTwoSided(t: Double, df: Double) = incBeta(df / 2, 0.5, df / (df + t * t))

    private fun lgamma(x: Double): Double {
        val c = doubleArrayOf(76.18009172947146, -86.50532032941677, 24.01409824083091, -1.231739572450155, 0.1208650973866179e-2, -0.5395239384953e-5)
        var y = x; var s = 1.000000000190015
        for (k in c) s += k / ++y
        val t = x + 5.5
        return ln(2.5066282746310005 * s / x) - (t - (x + 0.5) * ln(t))
    }

    private fun incBeta(a: Double, b: Double, x: Double): Double {
        if (x <= 0) return 0.0
        if (x >= 1) return 1.0
        val f = exp(lgamma(a + b) - lgamma(a) - lgamma(b) + a * ln(x) + b * ln(1 - x))
        return if (x < (a + 1) / (a + b + 2)) f * cf(a, b, x) / a else 1 - f * cf(b, a, 1 - x) / b
    }

    /** Continued fraction of the incomplete beta function (modified Lentz). */
    private fun cf(a: Double, b: Double, x: Double): Double {
        fun g(v: Double) = if (abs(v) < 1e-300) 1e-300 else v
        var c = 1.0; var d = 1 / g(1 - (a + b) * x / (a + 1)); var h = d
        for (m in 1..500) {
            var q = m * (b - m) * x / ((a + 2 * m - 1) * (a + 2 * m))
            d = 1 / g(1 + q * d); c = g(1 + q / c); h *= d * c
            q = -(a + m) * (a + b + m) * x / ((a + 2 * m) * (a + 2 * m + 1))
            d = 1 / g(1 + q * d); c = g(1 + q / c); h *= d * c
            if (abs(d * c - 1) < 1e-14) break
        }
        return h
    }

    /** Residuals of [y] after least squares on an intercept and [xs] (Gram-Schmidt; a column that adds nothing is skipped). */
    fun residuals(y: DoubleArray, xs: List<DoubleArray>): DoubleArray {
        val basis = ArrayList<DoubleArray>()
        for (x in listOf(DoubleArray(y.size) { 1.0 }) + xs) {
            val v = x.copyOf(); val n0 = sqrt(v.sumOf { it * it })
            repeat(2) { for (b in basis) { val k = dot(v, b); for (i in v.indices) v[i] -= k * b[i] } }
            val n = sqrt(v.sumOf { it * it })
            if (n > 1e-9 * n0) basis += DoubleArray(v.size) { v[it] / n }
        }
        val r = y.copyOf()
        for (b in basis) { val k = dot(r, b); for (i in r.indices) r[i] -= k * b[i] }
        return r
    }

    fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }
}
