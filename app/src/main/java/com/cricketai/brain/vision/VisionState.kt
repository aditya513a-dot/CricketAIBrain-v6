package com.cricketai.brain.vision

/**
 * Process-wide vision lifecycle flag.
 *
 * A MediaProjection consent token is single-use on Android 14+, so the app must
 * know whether a capture session is already being requested or running before
 * asking for consent again. A second dialog on top of an active session would
 * either be ignored by the system or invalidate the running token.
 *
 * Pure Kotlin on purpose: the PLAY -> consent wiring is unit tested on the JVM
 * without an Activity or a real projection. This is one of the documented
 * singletons in AGENTS.md §15.
 */
object VisionState {

    enum class Status {
        /** No capture session and no open consent dialog. */
        IDLE,

        /** The consent dialog is on screen; a token is expected. */
        REQUESTING,

        /** Consent granted and the foreground service is capturing. */
        RUNNING
    }

    @Volatile
    private var status = Status.IDLE

    fun current(): Status = status

    fun isRunning(): Boolean = status == Status.RUNNING

    fun isRequesting(): Boolean = status == Status.REQUESTING

    /**
     * Claims the consent request for this caller.
     *
     * @return true only when the state was IDLE, so a repeated PLAY tap can never
     * stack two dialogs or burn a second single-use token.
     */
    @Synchronized
    fun markRequesting(): Boolean {
        if (status != Status.IDLE) return false
        status = Status.REQUESTING
        return true
    }

    /** Consent granted and the mediaProjection foreground service is up. */
    @Synchronized
    fun markRunning() {
        status = Status.RUNNING
    }

    /** Consent denied, capture stopped, or the service destroyed. */
    @Synchronized
    fun markStopped() {
        status = Status.IDLE
    }

    /** Test hook: forget any previous session. */
    @Synchronized
    internal fun resetForTest() {
        status = Status.IDLE
    }
}
