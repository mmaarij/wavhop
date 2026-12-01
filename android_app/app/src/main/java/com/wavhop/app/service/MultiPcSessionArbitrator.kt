package com.wavhop.app.service

import com.wavhop.app.data.DecryptedPcMediaState
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class MultiPcSessionArbitrator(
    private val staleTimeoutMs: Long = DEFAULT_STALE_TIMEOUT_MS
) {
    companion object {
        const val DEFAULT_STALE_TIMEOUT_MS = 10 * 60 * 1000L // 10 minutes
    }

    data class TrackedDeviceEntry(
        val state: DecryptedPcMediaState,
        val lastUpdatedEpochMs: Long,
        val playingPrioritySeq: Long,
        val activityPrioritySeq: Long
    )

    data class ArbitrationDecision(
        val activeDeviceId: String?,
        val activeState: DecryptedPcMediaState?,
        val inactiveDeviceIds: Set<String>,
        val shouldDismissNotification: Boolean
    )

    private val sequenceGenerator = AtomicLong(0L)
    private val entries = ConcurrentHashMap<String, TrackedDeviceEntry>()

    @Synchronized
    fun onDeviceStateUpdated(
        newState: DecryptedPcMediaState,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ArbitrationDecision {
        val previous = entries[newState.deviceId]
        val seq = sequenceGenerator.incrementAndGet()

        val playingSeq = when {
            newState.isPlaying -> seq
            previous != null -> previous.playingPrioritySeq
            else -> 0L
        }

        val activitySeq = when {
            newState.isPlaying || newState.isPaused -> seq
            previous != null -> previous.activityPrioritySeq
            else -> 0L
        }

        entries[newState.deviceId] = TrackedDeviceEntry(
            state = newState,
            lastUpdatedEpochMs = nowEpochMs,
            playingPrioritySeq = playingSeq,
            activityPrioritySeq = activitySeq
        )

        return evaluate(nowEpochMs)
    }

    @Synchronized
    fun removeDevice(
        deviceId: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ArbitrationDecision {
        entries.remove(deviceId)
        return evaluate(nowEpochMs)
    }

    @Synchronized
    fun evaluate(nowEpochMs: Long = System.currentTimeMillis()): ArbitrationDecision {
        if (entries.isEmpty()) {
            return ArbitrationDecision(
                activeDeviceId = null,
                activeState = null,
                inactiveDeviceIds = emptySet(),
                shouldDismissNotification = true
            )
        }

        val playingCandidates = entries.values.filter { entry ->
            entry.state.isPlaying && (nowEpochMs - entry.lastUpdatedEpochMs) <= staleTimeoutMs
        }

        val winningEntry: TrackedDeviceEntry? = if (playingCandidates.isNotEmpty()) {
            playingCandidates.maxByOrNull { it.playingPrioritySeq }
        } else {
            val pausedCandidates = entries.values.filter { entry ->
                entry.state.isPaused &&
                        entry.state.title.isNotBlank() &&
                        (nowEpochMs - entry.lastUpdatedEpochMs) <= staleTimeoutMs
            }
            pausedCandidates.maxByOrNull { it.activityPrioritySeq }
        }

        val activeId = winningEntry?.state?.deviceId
        val inactiveIds = entries.keys.filter { it != activeId }.toSet()

        return ArbitrationDecision(
            activeDeviceId = activeId,
            activeState = winningEntry?.state,
            inactiveDeviceIds = inactiveIds,
            shouldDismissNotification = (winningEntry == null)
        )
    }

    fun getTrackedState(deviceId: String): DecryptedPcMediaState? = entries[deviceId]?.state
}
