package com.wearlab.watch.acquisition

/**
 * What to do about a tracker that has been quiet.
 *
 * With the display off the Samsung trackers deliver in batches, so silence is normal and the samples are waiting on
 * the sensor side. Restarting a tracker then throws the waiting batch away (this is what v0.4-0.5 did after 10-15 s).
 * So: ask for the batch with flush() first, and restart only after a silence no batch interval can explain.
 */
class StallPolicy(private val flushEverySec: Int, private val restartAfterSec: Int) {
    enum class Action { NONE, FLUSH, RESTART }

    fun decide(silentNs: Long, sinceFlushNs: Long): Action = when {
        restartAfterSec > 0 && silentNs >= restartAfterSec * SEC -> Action.RESTART
        flushEverySec > 0 && silentNs >= flushEverySec * SEC && sinceFlushNs >= flushEverySec * SEC -> Action.FLUSH
        else -> Action.NONE
    }

    companion object {
        private const val SEC = 1_000_000_000L
        const val DEFAULT_FLUSH_SEC = 30
        const val DEFAULT_RESTART_SEC = 600
    }
}
