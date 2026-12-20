package com.wavhop.app.service

import com.wavhop.app.data.DecryptedPcMediaState
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Tracks short-lived optimistic UI states on Android (volume adjustments, seek drags, play/pause)
 * so rapid user interactions feel immediate and stale in-flight MQTT echoes from Windows never
 * yank the volume slider, seek bar, or play/pause button backwards.
 */
class OptimisticControlTracker(
    private val volumeGuardMs: Long = DEFAULT_VOLUME_GUARD_MS,
    private val seekGuardMs: Long = DEFAULT_SEEK_GUARD_MS,
    private val playbackGuardMs: Long = DEFAULT_PLAYBACK_GUARD_MS,
    private val seekConfirmToleranceMs: Long = DEFAULT_SEEK_CONFIRM_TOLERANCE_MS
) {
    companion object {
        const val DEFAULT_VOLUME_GUARD_MS = 1_500L
        const val DEFAULT_SEEK_GUARD_MS = 2_200L
        const val DEFAULT_PLAYBACK_GUARD_MS = 1_500L
        const val DEFAULT_SEEK_CONFIRM_TOLERANCE_MS = 3_000L
    }

    private data class PendingVolume(
        val targetPercent: Int,
        val expiresAtElapsedMs: Long
    )

    private data class PendingSeek(
        val targetPositionMs: Long,
        val issuedAtElapsedMs: Long,
        val expiresAtElapsedMs: Long,
        val trackKey: String
    )

    private data class PendingPlayback(
        val targetStatus: String,
        val expiresAtElapsedMs: Long
    )

    private val pendingVolumes = ConcurrentHashMap<String, PendingVolume>()
    private val pendingSeeks = ConcurrentHashMap<String, PendingSeek>()
    private val pendingPlaybacks = ConcurrentHashMap<String, PendingPlayback>()

    @Synchronized
    fun recordVolumeCommand(deviceId: String, targetPercent: Int, nowElapsedMs: Long) {
        pendingVolumes[deviceId] = PendingVolume(
            targetPercent = targetPercent.coerceIn(0, 100),
            expiresAtElapsedMs = nowElapsedMs + volumeGuardMs
        )
    }

    @Synchronized
    fun recordSeekCommand(
        deviceId: String,
        targetPositionMs: Long,
        trackKey: String,
        nowElapsedMs: Long
    ) {
        pendingSeeks[deviceId] = PendingSeek(
            targetPositionMs = targetPositionMs.coerceAtLeast(0L),
            issuedAtElapsedMs = nowElapsedMs,
            expiresAtElapsedMs = nowElapsedMs + seekGuardMs,
            trackKey = trackKey
        )
    }

    @Synchronized
    fun recordPlaybackCommand(deviceId: String, targetStatus: String, nowElapsedMs: Long) {
        pendingPlaybacks[deviceId] = PendingPlayback(
            targetStatus = targetStatus,
            expiresAtElapsedMs = nowElapsedMs + playbackGuardMs
        )
    }

    @Synchronized
    fun clearDevice(deviceId: String) {
        pendingVolumes.remove(deviceId)
        pendingSeeks.remove(deviceId)
        pendingPlaybacks.remove(deviceId)
    }

    @Synchronized
    fun clearAll() {
        pendingVolumes.clear()
        pendingSeeks.clear()
        pendingPlaybacks.clear()
    }

    /**
     * Reconciles an incoming Windows state packet against any active optimistic user commands.
     * - If Windows confirms our command (or the guard expires / track changes / PC stops), the guard clears.
     * - While a guard is still active and the incoming packet reflects stale pre-command state,
     *   the returned state keeps the optimistic value so Android's UI never rubber-bands.
     */
    @Synchronized
    fun reconcileIncomingState(
        deviceId: String,
        incoming: DecryptedPcMediaState,
        nowElapsedMs: Long
    ): DecryptedPcMediaState {
        if (incoming.isStopped || incoming.status.equals("unpaired", ignoreCase = true)) {
            clearDevice(deviceId)
            return incoming
        }

        var effectiveVolume = incoming.volumePercent.coerceIn(0, 100)
        val pendingVol = pendingVolumes[deviceId]
        if (pendingVol != null) {
            if (nowElapsedMs >= pendingVol.expiresAtElapsedMs ||
                effectiveVolume == pendingVol.targetPercent
            ) {
                pendingVolumes.remove(deviceId)
            } else {
                effectiveVolume = pendingVol.targetPercent
            }
        }

        var effectiveStatus = incoming.status
        val pendingPlay = pendingPlaybacks[deviceId]
        if (pendingPlay != null) {
            if (nowElapsedMs >= pendingPlay.expiresAtElapsedMs ||
                effectiveStatus.equals(pendingPlay.targetStatus, ignoreCase = true)
            ) {
                pendingPlaybacks.remove(deviceId)
            } else {
                effectiveStatus = pendingPlay.targetStatus
            }
        }

        val incomingIsPlaying = effectiveStatus.equals("playing", ignoreCase = true)
        var effectivePositionMs = incoming.positionMs
        val pendingSeek = pendingSeeks[deviceId]
        if (pendingSeek != null) {
            val currentTrackKey = trackKeyFor(incoming)
            val trackChanged = pendingSeek.trackKey.isNotBlank() &&
                currentTrackKey.isNotBlank() &&
                pendingSeek.trackKey != currentTrackKey

            if (trackChanged || nowElapsedMs >= pendingSeek.expiresAtElapsedMs) {
                pendingSeeks.remove(deviceId)
            } else {
                val elapsedSinceSeek = (nowElapsedMs - pendingSeek.issuedAtElapsedMs).coerceAtLeast(0L)
                val extrapolatedPos = if (incomingIsPlaying) {
                    pendingSeek.targetPositionMs + elapsedSinceSeek
                } else {
                    pendingSeek.targetPositionMs
                }
                val clampedExtrapolated = if (incoming.durationMs > 0L) {
                    extrapolatedPos.coerceIn(0L, incoming.durationMs)
                } else {
                    extrapolatedPos.coerceAtLeast(0L)
                }

                if (abs(incoming.positionMs - clampedExtrapolated) <= seekConfirmToleranceMs) {
                    // Windows confirmed the seek target; accept Windows' authoritative position
                    pendingSeeks.remove(deviceId)
                } else {
                    // Ignore stale pre-seek position echo and keep smooth extrapolated timeline
                    effectivePositionMs = clampedExtrapolated
                }
            }
        }

        return if (
            effectiveVolume == incoming.volumePercent &&
            effectiveStatus == incoming.status &&
            effectivePositionMs == incoming.positionMs
        ) {
            incoming
        } else {
            incoming.copy(
                volumePercent = effectiveVolume,
                status = effectiveStatus,
                positionMs = effectivePositionMs
            )
        }
    }

    fun trackKeyFor(state: DecryptedPcMediaState): String =
        "${state.title}|${state.artist}|${state.album}"
}
