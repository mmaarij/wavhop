package com.wavhop.app

import com.wavhop.app.data.DecryptedPcMediaState
import com.wavhop.app.service.OptimisticControlTracker
import org.junit.Assert.assertEquals
import org.junit.Test

class OptimisticControlTrackerTest {

    private fun buildState(
        deviceId: String = "dev_laptop1",
        status: String = "playing",
        title: String = "Double Infinity",
        positionMs: Long = 115_000L,
        durationMs: Long = 252_000L,
        volumePercent: Int = 50
    ) = DecryptedPcMediaState(
        version = 1,
        deviceId = deviceId,
        timestampMs = 1731600000000L,
        deviceName = "Pavilion 15",
        sourceApp = "YouTube Music",
        status = status,
        title = title,
        artist = "Big Thief",
        album = "Album",
        positionMs = positionMs,
        durationMs = durationMs,
        volumePercent = volumePercent,
        isMuted = false,
        canSeek = true,
        canNext = true,
        canPrevious = true
    )

    @Test
    fun rapidVolumeBurst_ignoresStaleEchoesUntilTargetConfirmed() {
        val tracker = OptimisticControlTracker(volumeGuardMs = 1_500L)

        // User presses volume up 3 times: 10 -> 15 -> 20 -> 25
        tracker.recordVolumeCommand("dev_laptop1", 15, nowElapsedMs = 1_000L)
        tracker.recordVolumeCommand("dev_laptop1", 20, nowElapsedMs = 1_120L)
        tracker.recordVolumeCommand("dev_laptop1", 25, nowElapsedMs = 1_240L)

        // Stale echo from press #1 (vol 15) arrives at t=1_300ms: must NOT pull slider back
        val afterEcho1 = tracker.reconcileIncomingState(
            "dev_laptop1",
            buildState(volumePercent = 15),
            nowElapsedMs = 1_300L
        )
        assertEquals(25, afterEcho1.volumePercent)

        // Stale echo from press #2 (vol 20) arrives at t=1_450ms: must NOT pull slider back
        val afterEcho2 = tracker.reconcileIncomingState(
            "dev_laptop1",
            buildState(volumePercent = 20),
            nowElapsedMs = 1_450L
        )
        assertEquals(25, afterEcho2.volumePercent)

        // Echo from press #3 (vol 25) confirms target -> guard clears immediately
        val afterEcho3 = tracker.reconcileIncomingState(
            "dev_laptop1",
            buildState(volumePercent = 25),
            nowElapsedMs = 1_600L
        )
        assertEquals(25, afterEcho3.volumePercent)

        // Subsequent PC-side volume change (to 40) takes effect immediately
        val afterPcChange = tracker.reconcileIncomingState(
            "dev_laptop1",
            buildState(volumePercent = 40),
            nowElapsedMs = 1_700L
        )
        assertEquals(40, afterPcChange.volumePercent)
    }

    @Test
    fun volumeGuard_expiresAndResyncsIfPacketDropped() {
        val tracker = OptimisticControlTracker(volumeGuardMs = 1_500L)
        tracker.recordVolumeCommand("dev_laptop1", 60, nowElapsedMs = 1_000L)

        // After 1.5s guard expires, Windows' authoritative volume wins
        val afterExpiry = tracker.reconcileIncomingState(
            "dev_laptop1",
            buildState(volumePercent = 55),
            nowElapsedMs = 2_600L
        )
        assertEquals(55, afterExpiry.volumePercent)
    }

    @Test
    fun seekForward_ignoresStalePreSeekEchoAndExtrapolatesSmoothly() {
        val tracker = OptimisticControlTracker(seekGuardMs = 2_200L, seekConfirmToleranceMs = 3_000L)
        val initial = buildState(status = "playing", positionMs = 115_000L)

        // User drags seek bar from 01:55 (115s) to 03:01 (181s) at t=5_000ms
        tracker.recordSeekCommand(
            deviceId = "dev_laptop1",
            targetPositionMs = 181_000L,
            trackKey = tracker.trackKeyFor(initial),
            nowElapsedMs = 5_000L
        )

        // Stale heartbeat or slow SMTC read arrives 250ms later with old position 115.25s
        val afterStale = tracker.reconcileIncomingState(
            "dev_laptop1",
            buildState(status = "playing", positionMs = 115_250L),
            nowElapsedMs = 5_250L
        )
        // Must NOT snap back to 115s; stays smoothly extrapolated at 181_250ms
        assertEquals(181_250L, afterStale.positionMs)

        // Windows confirms seek at 181_600ms (within 3s tolerance) -> guard clears & accepts exact pos
        val afterConfirm = tracker.reconcileIncomingState(
            "dev_laptop1",
            buildState(status = "playing", positionMs = 181_600L),
            nowElapsedMs = 5_500L
        )
        assertEquals(181_600L, afterConfirm.positionMs)
    }

    @Test
    fun seekGuard_clearsImmediatelyWhenTrackChanges() {
        val tracker = OptimisticControlTracker(seekGuardMs = 2_200L)
        val track1 = buildState(title = "Track One", positionMs = 100_000L)
        tracker.recordSeekCommand("dev_laptop1", 180_000L, tracker.trackKeyFor(track1), nowElapsedMs = 5_000L)

        val nextTrack = buildState(title = "Track Two", positionMs = 500L)
        val reconciled = tracker.reconcileIncomingState("dev_laptop1", nextTrack, nowElapsedMs = 5_200L)
        assertEquals(500L, reconciled.positionMs)
    }

    @Test
    fun optimisticPause_ignoresStalePlayingEchoUntilPausedConfirmed() {
        val tracker = OptimisticControlTracker(playbackGuardMs = 1_500L)
        tracker.recordPlaybackCommand("dev_laptop1", "paused", nowElapsedMs = 2_000L)

        val stalePlaying = tracker.reconcileIncomingState(
            "dev_laptop1",
            buildState(status = "playing"),
            nowElapsedMs = 2_200L
        )
        assertEquals("paused", stalePlaying.status)

        val confirmedPaused = tracker.reconcileIncomingState(
            "dev_laptop1",
            buildState(status = "paused"),
            nowElapsedMs = 2_450L
        )
        assertEquals("paused", confirmedPaused.status)
    }
}
