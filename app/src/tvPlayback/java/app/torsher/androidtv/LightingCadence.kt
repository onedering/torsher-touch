package app.torsher.androidtv

/** Limits lighting work based on decoder progress and copy cost. Used by the capture coroutine. */
internal class LightingCadence(private val lowPower: Boolean = false, private val matchFrames: Boolean = false) {
    private var sampleIntervalMs = NORMAL_INTERVAL_MS
    private var suspendedUntilMs = Long.MIN_VALUE
    private var lastObservationMs: Long? = null
    private var lastRendered = 0
    private var lastDropped = 0
    private var severeWindows = 0
    private var slowCopies = 0
    private var healthyMs = 0L

    /** The decoder counters are cumulative and may reset when the decoder changes. */
    fun observe(nowMs: Long, rendered: Int, dropped: Int) {
        val previousMs = lastObservationMs
        val elapsedMs = if (previousMs == null) 0L else nowMs - previousMs
        val reset = previousMs == null || elapsedMs < 0 || elapsedMs > MAX_WINDOW_MS ||
            rendered < lastRendered || dropped < lastDropped
        if (!reset && elapsedMs < MIN_WINDOW_MS) return

        val renderedDelta = rendered.toLong() - lastRendered
        val droppedDelta = dropped.toLong() - lastDropped
        lastObservationMs = nowMs
        lastRendered = rendered
        lastDropped = dropped
        if (reset) {
            slowDown(NORMAL_INTERVAL_MS)
            severeWindows = 0
            slowCopies = 0
            if (elapsedMs < 0) suspendedUntilMs = Long.MIN_VALUE
            return
        }
        if (isSuspended(nowMs) || previousMs != null && isSuspended(previousMs)) return

        // Use both an absolute count and a share to avoid suspending on an isolated drop.
        val severeDrops = droppedDelta >= 2 && droppedDelta * 5 >= renderedDelta + droppedDelta
        severeWindows = if (severeDrops) severeWindows + 1 else 0
        when {
            severeWindows >= 2 -> {
                slowDown(SLOW_INTERVAL_MS)
                severeWindows = 0
                suspendedUntilMs = nowMs + SUSPEND_MS
            }
            severeDrops || renderedDelta == 0L -> slowDown(SLOW_INTERVAL_MS)
            droppedDelta > 0L -> slowDown(REDUCED_INTERVAL_MS)
            else -> recover(elapsedMs)
        }
    }

    fun captured(durationNs: Long) {
        slowCopies = if (durationNs >= SLOW_COPY_NS) (slowCopies + 1).coerceAtMost(4) else 0
        when {
            durationNs >= VERY_SLOW_COPY_NS || slowCopies >= 4 -> slowDown(SLOW_INTERVAL_MS)
            slowCopies >= 2 -> slowDown(REDUCED_INTERVAL_MS)
            slowCopies > 0 -> healthyMs = 0L
        }
    }

    fun intervalMs(nowMs: Long): Long =
        when {
            isSuspended(nowMs) -> suspendedUntilMs - nowMs
            lowPower && sampleIntervalMs >= REDUCED_INTERVAL_MS -> SLOW_INTERVAL_MS
            lowPower -> ECO_INTERVAL_MS
            matchFrames && sampleIntervalMs == FAST_INTERVAL_MS -> FILM_INTERVAL_MS
            else -> sampleIntervalMs
        }

    fun isSuspended(nowMs: Long): Boolean = nowMs < suspendedUntilMs

    private fun slowDown(intervalMs: Long) {
        sampleIntervalMs = sampleIntervalMs.coerceAtLeast(intervalMs)
        healthyMs = 0L
    }

    private fun recover(elapsedMs: Long) {
        if (sampleIntervalMs == FAST_INTERVAL_MS) return
        healthyMs += elapsedMs
        if (healthyMs < RECOVERY_MS) return
        sampleIntervalMs = when (sampleIntervalMs) {
            SLOW_INTERVAL_MS -> REDUCED_INTERVAL_MS
            REDUCED_INTERVAL_MS -> NORMAL_INTERVAL_MS
            else -> FAST_INTERVAL_MS
        }
        healthyMs = 0L
    }

    private companion object {
        const val FILM_INTERVAL_MS = 33L
        const val ECO_INTERVAL_MS = 250L
        const val FAST_INTERVAL_MS = 84L
        const val NORMAL_INTERVAL_MS = 100L
        const val REDUCED_INTERVAL_MS = 200L
        const val SLOW_INTERVAL_MS = 500L
        const val MIN_WINDOW_MS = 400L
        const val MAX_WINDOW_MS = 1_500L
        const val RECOVERY_MS = 2_000L
        const val SUSPEND_MS = 5_000L
        const val SLOW_COPY_NS = 20_000_000L
        const val VERY_SLOW_COPY_NS = 100_000_000L
    }
}
