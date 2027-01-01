package app.torsher.androidtv

import android.view.PixelCopy

/** Diagnostic counters only. No host, title, frame data or persistent state. */
internal class LightingStatus {
    enum class Issue { CONNECTION, NO_VIDEO, COPYING, COPY_FAILED, NO_DELIVERY, OVERLOAD }

    @Volatile var issue: Issue? = Issue.CONNECTION
    @Volatile var copyError = PixelCopy.SUCCESS
        private set
    @Volatile var captured = 0
        private set
    @Volatile var delivered = 0
        private set

    fun connected() { issue = Issue.NO_VIDEO }
    fun copyStarted() {
        if (captured == 0) issue = Issue.COPYING
    }
    fun copyFailed(code: Int) {
        copyError = code
        issue = Issue.COPY_FAILED
    }
    fun copied() {
        captured++
        issue = if (delivered == 0) Issue.NO_DELIVERY else null
    }
    fun sent() {
        delivered++
        if (issue == Issue.NO_DELIVERY) issue = null
    }
}

/** Try one alternative after repeated conversion errors. Invalid or protected sources stay untouched. */
internal class CaptureTarget {
    private var failures = 0
    private var tried = false
    var halfFloat = false
        private set

    fun record(status: Int): Boolean {
        if (status != PixelCopy.ERROR_UNKNOWN && status != PixelCopy.ERROR_DESTINATION_INVALID) {
            failures = 0
            return false
        }
        if (++failures < 2) return false
        failures = 0
        if (tried && !halfFloat) return false
        halfFloat = !tried
        tried = true
        return true
    }
}
