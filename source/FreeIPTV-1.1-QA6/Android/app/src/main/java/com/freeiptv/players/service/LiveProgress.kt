package com.freeiptv.players.service

/** One live channel session. All times are monotonic milliseconds. */
internal class LiveProgress {
    companion object {
        const val STALL_MS = 5_000L
        const val MAX_RETRIES = 3
        const val STABLE_MS = 20_000L
    }

    private var lastPosition = 0L
    private var lastAdvance = 0L
    private var stableSince = 0L
    var retries = 0
        private set

    fun reset() { retries = 0 }

    fun nextAttempt(): Int? {
        if (retries >= MAX_RETRIES) return null
        return ++retries
    }

    fun start(now: Long, position: Long) {
        lastPosition = position
        lastAdvance = now
        stableSince = now
    }

    fun stalled(now: Long, position: Long): Boolean {
        if (position == lastPosition) return now - lastAdvance >= STALL_MS
        lastAdvance = now
        lastPosition = position
        if (now - stableSince >= STABLE_MS) reset()
        return false
    }
}

internal fun adjacentLiveIndex(index: Int, step: Int, count: Int): Int? {
    if (count == 0) return null
    if (index !in 0 until count) return if (step < 0) count - 1 else 0
    return (index + step + count) % count
}
