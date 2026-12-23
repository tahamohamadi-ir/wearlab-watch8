package com.wearlab.watch

import com.wearlab.watch.acquisition.StallPolicy
import com.wearlab.watch.acquisition.StallPolicy.Action.*
import org.junit.Assert.assertEquals
import org.junit.Test

class StallPolicyTest {
    private val s = 1_000_000_000L
    private val p = StallPolicy(flushEverySec = 30, restartAfterSec = 600)

    @Test fun batchedSilenceIsNeverARestart() {
        // The regression: 15 s and even 5 minutes of silence must not discard the pending batch.
        assertEquals(NONE, p.decide(15 * s, 15 * s))
        assertEquals(FLUSH, p.decide(300 * s, 30 * s))
    }

    @Test fun flushIsRateLimited() {
        assertEquals(FLUSH, p.decide(30 * s, 30 * s))
        assertEquals(NONE, p.decide(45 * s, 15 * s))
    }

    @Test fun restartOnlyAfterLongSilence() = assertEquals(RESTART, p.decide(600 * s, 1 * s))

    @Test fun zeroDisables() {
        assertEquals(NONE, StallPolicy(0, 0).decide(9_999 * s, 9_999 * s))
        assertEquals(RESTART, StallPolicy(0, 600).decide(600 * s, 600 * s))
    }
}
