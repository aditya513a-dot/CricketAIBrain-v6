package com.cricketai.brain.core

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Thread-safe state machine for the whole app (IDLE / CALIBRATING / RECORDING /
 * PLAYING / PAUSED). Pure Kotlin so it can be unit tested on the JVM.
 *
 * Transitions are guarded: an illegal transition is rejected and logged, the
 * current state is left untouched. Listeners are notified outside the lock so a
 * listener can never deadlock the machine.
 */
class AppState {

    enum class State {
        IDLE,
        CALIBRATING,
        RECORDING,
        PLAYING,
        PAUSED
    }

    fun interface Listener {
        fun onStateChanged(from: State, to: State)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()

    @Volatile
    private var state: State = State.IDLE

    fun current(): State = state

    fun isPlaying(): Boolean = state == State.PLAYING

    fun isRecording(): Boolean = state == State.RECORDING

    fun isActive(): Boolean = state == State.PLAYING || state == State.PAUSED

    /** @return true when [next] is now the current state (or was already). */
    fun transitionTo(next: State): Boolean {
        val from = synchronized(this) {
            val current = state
            if (current == next) return true
            if (!isAllowed(current, next)) {
                LogBuffer.w(TAG, "rejected transition $current -> $next")
                return false
            }
            state = next
            current
        }
        notifyListeners(from, next)
        return true
    }

    /** Back to IDLE from any state; used by EXIT / cleanup paths. */
    fun reset(): Boolean = transitionTo(State.IDLE)

    fun addListener(listener: Listener): Boolean = listeners.addIfAbsent(listener)

    fun removeListener(listener: Listener): Boolean = listeners.remove(listener)

    fun clearListeners() = listeners.clear()

    private fun notifyListeners(from: State, to: State) {
        for (listener in listeners) {
            try {
                listener.onStateChanged(from, to)
            } catch (t: Throwable) {
                // A broken listener must never break the state machine.
                LogBuffer.e(TAG, "listener failed on $from -> $to", t)
            }
        }
    }

    private fun isAllowed(from: State, to: State): Boolean = when (to) {
        // Leaving to IDLE is always legal (EXIT / cleanup).
        State.IDLE -> true
        State.CALIBRATING -> from == State.IDLE
        State.RECORDING -> from == State.IDLE
        State.PLAYING -> from == State.IDLE || from == State.PAUSED
        State.PAUSED -> from == State.PLAYING
    }

    companion object {
        private const val TAG = "AppState"

        private val sharedLock = Any()

        @Volatile
        private var sharedInstance: AppState? = null

        /**
         * Process-wide state machine. Every controller (CAL, REC, PLAY, the
         * accessibility kill switch) must use this instance; a private
         * `AppState()` would create an isolated machine and mode changes would
         * never reach the agent loop.
         */
        val shared: AppState
            get() {
                sharedInstance?.let { return it }
                return synchronized(sharedLock) {
                    sharedInstance ?: AppState().also { sharedInstance = it }
                }
            }

        /** Test hook: drops listeners and creates a fresh singleton next access. */
        internal fun resetSharedForTest() {
            synchronized(sharedLock) {
                sharedInstance?.clearListeners()
                sharedInstance = null
            }
        }
    }
}
