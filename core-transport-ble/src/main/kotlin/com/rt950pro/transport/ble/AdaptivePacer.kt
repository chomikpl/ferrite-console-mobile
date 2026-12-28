package com.rt950pro.transport.ble

/**
 * Pure adaptive pacing controller for BLE GATT writes.
 * Starts at [basePaceMs] (safe for BT513 9600 baud), steps down slowly toward [minPaceMs]
 * after consecutive clean writes, and backs off immediately toward [maxPaceMs] on error/disconnect.
 */
class AdaptivePacer(
    basePaceMs: Long = 25L,
    minPaceMs: Long = 8L,
    maxPaceMs: Long = 60L,
    val enabled: Boolean = true,
    private val successesPerStep: Int = 6,
    private val stepDownMs: Long = 3L,
    private val backoffMs: Long = 15L,
) {
    @Volatile var basePaceMs: Long = basePaceMs
        private set
    @Volatile var minPaceMs: Long = minPaceMs
        private set
    @Volatile var maxPaceMs: Long = maxPaceMs
        private set

    @Volatile
    var currentPaceMs: Long = basePaceMs.coerceIn(minPaceMs, maxPaceMs)
        private set

    private var cleanStreak: Int = 0

    @Synchronized
    fun onSuccess() {
        if (!enabled) return
        cleanStreak++
        if (cleanStreak >= successesPerStep) {
            cleanStreak = 0
            currentPaceMs = (currentPaceMs - stepDownMs).coerceAtLeast(minPaceMs)
        }
    }

    @Synchronized
    fun onError() {
        cleanStreak = 0
        if (!enabled) {
            currentPaceMs = basePaceMs.coerceIn(minPaceMs, maxPaceMs)
            return
        }
        currentPaceMs = (currentPaceMs + backoffMs).coerceAtMost(maxPaceMs)
    }

    @Synchronized
    fun reset() {
        cleanStreak = 0
        currentPaceMs = basePaceMs.coerceIn(minPaceMs, maxPaceMs)
    }

    /** Change pacing profile when the negotiated UART baud changes. */
    @Synchronized
    fun configure(basePaceMs: Long, minPaceMs: Long, maxPaceMs: Long = this.maxPaceMs) {
        require(minPaceMs >= 0L && maxPaceMs >= minPaceMs)
        this.minPaceMs = minPaceMs
        this.maxPaceMs = maxPaceMs
        this.basePaceMs = basePaceMs.coerceIn(minPaceMs, maxPaceMs)
        reset()
    }
}
