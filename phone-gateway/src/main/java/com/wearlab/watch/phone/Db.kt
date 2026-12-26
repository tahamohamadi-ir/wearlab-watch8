package com.wearlab.watch.phone

import android.content.Context
import androidx.room.*
import com.wearlab.common.daily.*

@Entity(tableName = "minute")
data class MinuteE(
    @PrimaryKey val min: Long, val worn: Boolean, val hr: Double?, val hrN: Int, val steps: Int, val stepsEst: Boolean,
    val angle: Double?, val move: Double?, val eda: Double?, val edaN: Int, val skin: Double?, val battery: Int,
) {
    fun row() = MinuteRow(min, worn, hr ?: Double.NaN, hrN, steps, stepsEst, angle ?: Double.NaN, move ?: Double.NaN, eda ?: Double.NaN, edaN, skin ?: Double.NaN, battery)
    companion object {
        private fun n(v: Double) = if (v.isNaN()) null else v
        fun of(r: MinuteRow) = MinuteE(r.min, r.worn, n(r.hr), r.hrN, r.steps, r.stepsEst, n(r.angle), n(r.move), n(r.eda), r.edaN, n(r.skin), r.battery)
    }
}

/** Beats as received, so HRV can be recomputed when a method improves. */
@Entity(tableName = "beats") data class BeatsE(@PrimaryKey val start: Long, val ibi: String)
/** RMSSD of one 5-minute segment (bucket = utc ms / 300000). */
@Entity(tableName = "hrv5") data class Hrv5E(@PrimaryKey val bucket: Long, val rmssd: Double)
@Entity(tableName = "event", primaryKeys = ["utcMs", "type"]) data class EventE(val utcMs: Long, val type: String, val json: String)
@Entity(tableName = "total", primaryKeys = ["date", "key"]) data class TotalE(val date: String, val key: String, val value: Double)
/** Which segments are already in: importing twice must not count steps twice. */
@Entity(tableName = "segment") data class SegmentE(@PrimaryKey val name: String, val importedMs: Long, val rows: Int, val badLines: Int)

@Dao
interface DailyDao {
    @Query("SELECT * FROM minute WHERE min >= :a AND min < :b") fun minutes(a: Long, b: Long): List<MinuteE>
    @Query("SELECT * FROM minute WHERE min IN (:m)") fun minutesAt(m: List<Long>): List<MinuteE>
    @Query("SELECT MIN(min) FROM minute") fun firstMinute(): Long?
    @Upsert fun putMinutes(r: List<MinuteE>)
    @Query("SELECT * FROM beats WHERE start >= :a AND start < :b ORDER BY start") fun beats(a: Long, b: Long): List<BeatsE>
    @Upsert fun putBeats(r: List<BeatsE>)
    @Query("SELECT * FROM hrv5 WHERE bucket >= :a AND bucket < :b") fun hrv5(a: Long, b: Long): List<Hrv5E>
    @Upsert fun putHrv5(r: List<Hrv5E>)
    @Query("SELECT * FROM event WHERE utcMs >= :a ORDER BY utcMs") fun events(a: Long): List<EventE>
    @Upsert fun putEvents(r: List<EventE>)
    @Query("SELECT * FROM total") fun totals(): List<TotalE>
    @Upsert fun putTotals(r: List<TotalE>)
    @Query("SELECT COUNT(*) FROM segment WHERE name = :n") fun hasSegment(n: String): Int
    /** From the watch only; what is entered on the phone is stored under daily_phone. */
    @Query("SELECT MAX(importedMs) FROM segment WHERE name NOT LIKE 'daily_phone/%'") fun lastImport(): Long?
    @Query("SELECT * FROM minute WHERE battery >= 0 ORDER BY min DESC LIMIT 1") fun lastBattery(): MinuteE?
    @Query("DELETE FROM event WHERE utcMs = :t AND type = :type") fun deleteEvent(t: Long, type: String)
    @Insert fun putSegment(s: SegmentE)
}

@Database(entities = [MinuteE::class, BeatsE::class, Hrv5E::class, EventE::class, TotalE::class, SegmentE::class], version = 1, exportSchema = true)
abstract class Db : RoomDatabase() {
    abstract fun dao(): DailyDao
    companion object {
        @Volatile private var one: Db? = null
        fun get(c: Context): Db = one ?: synchronized(this) { one ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "daily.db").build().also { one = it } }
    }
}

class RoomSource(private val dao: DailyDao) : Source {
    override fun firstMinute() = dao.firstMinute()
    override fun minutes(a: Long, b: Long) = dao.minutes(a, b).map { it.row() }
    override fun hrv5(a: Long, b: Long) = dao.hrv5(a, b).map { it.bucket to it.rmssd }
    override fun events(from: Long) = dao.events(from).map { DayEvent(it.utcMs, it.type, it.json) }
    override fun totals() = dao.totals().map { DayTotal(it.date, it.key, it.value) }
    override fun lastImport() = dao.lastImport()
    override fun lastBattery() = dao.lastBattery()?.let { it.min * 60_000 to it.battery }
}
