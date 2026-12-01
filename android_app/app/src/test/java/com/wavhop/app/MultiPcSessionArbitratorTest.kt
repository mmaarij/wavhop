package com.wavhop.app

import com.wavhop.app.data.DecryptedPcMediaState
import com.wavhop.app.service.MultiPcSessionArbitrator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiPcSessionArbitratorTest {

    private fun buildState(
        deviceId: String,
        deviceName: String,
        status: String,
        title: String = "Track Title"
    ) = DecryptedPcMediaState(
        version = 1,
        deviceId = deviceId,
        timestampMs = 1731600000000L,
        deviceName = deviceName,
        sourceApp = "YouTube Music",
        status = status,
        title = title,
        artist = "Artist",
        album = "Album",
        positionMs = 30_000L,
        durationMs = 180_000L,
        volumePercent = 50,
        isMuted = false,
        canSeek = true,
        canNext = true,
        canPrevious = true
    )

    @Test
    fun singlePlayingPc_becomesActiveSession() {
        val arbitrator = MultiPcSessionArbitrator(staleTimeoutMs = 60_000L)
        val decision = arbitrator.onDeviceStateUpdated(
            buildState("dev_laptop1", "Work Laptop", "playing"),
            nowEpochMs = 1_000L
        )

        assertEquals("dev_laptop1", decision.activeDeviceId)
        assertFalse(decision.shouldDismissNotification)
        assertTrue(decision.inactiveDeviceIds.isEmpty())
    }

    @Test
    fun multiPcArbitration_switchesToNewlyPlayingPc_andFallsBackWhenPaused() {
        val arbitrator = MultiPcSessionArbitrator(staleTimeoutMs = 60_000L)

        val d1 = arbitrator.onDeviceStateUpdated(
            buildState("dev_laptop1", "Work Laptop", "playing"),
            nowEpochMs = 1_000L
        )
        assertEquals("dev_laptop1", d1.activeDeviceId)

        val d2 = arbitrator.onDeviceStateUpdated(
            buildState("dev_gaming2", "Gaming Rig", "paused"),
            nowEpochMs = 2_000L
        )
        assertEquals("dev_laptop1", d2.activeDeviceId)
        assertTrue("dev_gaming2" in d2.inactiveDeviceIds)

        val d3 = arbitrator.onDeviceStateUpdated(
            buildState("dev_gaming2", "Gaming Rig", "playing"),
            nowEpochMs = 3_000L
        )
        assertEquals("dev_gaming2", d3.activeDeviceId)
        assertTrue("dev_laptop1" in d3.inactiveDeviceIds)

        val d4 = arbitrator.onDeviceStateUpdated(
            buildState("dev_gaming2", "Gaming Rig", "paused"),
            nowEpochMs = 4_000L
        )
        assertEquals("dev_laptop1", d4.activeDeviceId)
        assertTrue("dev_gaming2" in d4.inactiveDeviceIds)
    }

    @Test
    fun stoppedLwtOrStaleTimeout_dismissesNotificationCleanly() {
        val arbitrator = MultiPcSessionArbitrator(staleTimeoutMs = 60_000L)

        arbitrator.onDeviceStateUpdated(
            buildState("dev_laptop1", "Work Laptop", "playing"),
            nowEpochMs = 10_000L
        )
        val pausedDecision = arbitrator.onDeviceStateUpdated(
            buildState("dev_laptop1", "Work Laptop", "paused"),
            nowEpochMs = 20_000L
        )
        assertEquals("dev_laptop1", pausedDecision.activeDeviceId)
        assertFalse(pausedDecision.shouldDismissNotification)

        val staleDecision = arbitrator.evaluate(nowEpochMs = 85_000L)
        assertNull(staleDecision.activeDeviceId)
        assertTrue(staleDecision.shouldDismissNotification)

        arbitrator.onDeviceStateUpdated(
            buildState("dev_laptop1", "Work Laptop", "playing"),
            nowEpochMs = 90_000L
        )
        val lwtStoppedDecision = arbitrator.onDeviceStateUpdated(
            buildState("dev_laptop1", "Work Laptop", "stopped", title = ""),
            nowEpochMs = 95_000L
        )
        assertNull(lwtStoppedDecision.activeDeviceId)
        assertTrue(lwtStoppedDecision.shouldDismissNotification)
    }
}
