package com.wavhop.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.VolumeProviderCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.wavhop.app.crypto.AesGcmCrypto
import com.wavhop.app.data.ControlCommandPayloadV1
import com.wavhop.app.data.DecryptedPcMediaState
import com.wavhop.app.data.PairedPcProfile
import com.wavhop.app.data.PairedPcRepository
import com.wavhop.app.service.KeepAliveWorker
import com.wavhop.app.service.MultiPcSessionArbitrator
import com.wavhop.app.service.OptimisticControlTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocketFactory
import kotlin.math.min
import kotlin.math.pow

class MediaBridgeService : Service() {

    companion object {
        @Volatile
        var isServiceRunning: Boolean = false
            private set

        private const val TAG = "MediaBridgeService"
        const val FGS_CHANNEL_ID = "wavhop_background_bridge_channel"
        private const val MEDIA_CHANNEL_ID = "wavhop_media_controls_channel"
        private const val FGS_NOTIFICATION_ID = 1001
        private const val MEDIA_NOTIFICATION_ID = 1002

        const val ACTION_REFRESH_PROFILES = "com.wavhop.app.ACTION_REFRESH_PROFILES"
        const val ACTION_UNPAIR_PC = "com.wavhop.app.ACTION_UNPAIR_PC"
        const val ACTION_DISABLE_ALL_AND_STOP = "com.wavhop.app.ACTION_DISABLE_ALL_AND_STOP"
        const val EXTRA_DEVICE_ID = "extra_device_id"
        private const val ACTION_PLAY = "com.wavhop.app.ACTION_PLAY"
        private const val ACTION_PAUSE = "com.wavhop.app.ACTION_PAUSE"
        private const val ACTION_NEXT = "com.wavhop.app.ACTION_NEXT"
        private const val ACTION_PREV = "com.wavhop.app.ACTION_PREV"
        private const val REQUEST_CODE_DISABLE_ALL_AND_STOP = 20
        private const val REQUEST_CODE_HIDE_STANDBY_NOTIFICATION = 21

        fun ensureNotificationChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

                val standbyChannel = NotificationChannel(
                    FGS_CHANNEL_ID,
                    "wavhop Background Relay Service",
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description = "Keeps wavhop connected to paired Windows PCs"
                    setShowBadge(false)
                }

                val mediaChannel = NotificationChannel(
                    MEDIA_CHANNEL_ID,
                    "wavhop Media Controls",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Native media player controls for audio playing on paired Windows PCs"
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }

                nm.createNotificationChannel(standbyChannel)
                nm.createNotificationChannel(mediaChannel)
            }
            com.wavhop.app.service.UpdateCheckWorker.ensureUpdateChannel(context)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile
    private var isShuttingDown: Boolean = false

    private val mediaSessions = ConcurrentHashMap<String, MediaSessionCompat>()
    private val volumeProviders = ConcurrentHashMap<String, VolumeProviderCompat>()
    private val artworkCache = ConcurrentHashMap<String, Pair<String, Bitmap>>()
    private val lastMetadataSignatures = ConcurrentHashMap<String, String>()
    private var lastNotificationSignature: String? = null
    private val arbitrator = MultiPcSessionArbitrator()
    private val optimisticTracker = OptimisticControlTracker()
    private val volumeDragJobs = ConcurrentHashMap<String, Job>()
    private val lastVolumeDragSendMs = ConcurrentHashMap<String, Long>()
    private val pendingVolumeDragTarget = ConcurrentHashMap<String, Int>()

    private val mqttClients = ConcurrentHashMap<String, MqttAsyncClient>()
    private val mqttJobs = ConcurrentHashMap<String, Job>()
    private var staleCheckJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        isShuttingDown = false
        PairedPcRepository.ensureInitialized(applicationContext)
        createNotificationChannels()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            FGS_NOTIFICATION_ID,
            buildForegroundStandbyNotification(),
            fgsType
        )
        registerNetworkCallback()
        startStaleSessionSweepLoop()

        serviceScope.launch {
            PairedPcRepository.profilesFlow.collect { profiles ->
                syncMqttConnections(profiles)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val targetDeviceId = intent?.getStringExtra(EXTRA_DEVICE_ID)
            ?: PairedPcRepository.activeDeviceIdFlow.value

        when (intent?.action) {
            ACTION_DISABLE_ALL_AND_STOP -> {
                Log.i(TAG, "User tapped notification stop action. Disabling all paired PCs and stopping service.")
                PairedPcRepository.disableAllProfiles(applicationContext)
                stopServiceCleanly()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_PROFILES -> {
                syncMqttConnections(PairedPcRepository.getProfiles(applicationContext))
            }
            ACTION_UNPAIR_PC -> {
                val unpairDeviceId = intent.getStringExtra(EXTRA_DEVICE_ID)
                if (!unpairDeviceId.isNullOrBlank()) {
                    notifyPcOfClientUnpairAndDelete(unpairDeviceId)
                }
            }
            ACTION_PLAY -> targetDeviceId?.let { applyOptimisticPlaybackAction(it, play = true) }
            ACTION_PAUSE -> targetDeviceId?.let { applyOptimisticPlaybackAction(it, play = false) }
            ACTION_NEXT -> targetDeviceId?.let { sendEncryptedControl(it, ControlCommandPayloadV1(action = "next")) }
            ACTION_PREV -> targetDeviceId?.let { sendEncryptedControl(it, ControlCommandPayloadV1(action = "previous")) }
        }
        return if (isShuttingDown || !PairedPcRepository.hasEnabledProfiles(applicationContext)) {
            START_NOT_STICKY
        } else {
            START_STICKY
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (PairedPcRepository.getProfiles(applicationContext).any { it.isEnabled }) {
            val restartIntent = Intent(applicationContext, MediaBridgeService::class.java)
            val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    applicationContext,
                    99,
                    restartIntent,
                    PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    applicationContext,
                    99,
                    restartIntent,
                    PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.set(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 1_000L,
                pendingIntent
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Wavhop::MqttBridgeWakeLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not acquire wake lock", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) it.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun getOrCreateMediaSession(profile: PairedPcProfile, initialVolume: Int): MediaSessionCompat {
        return mediaSessions.getOrPut(profile.deviceId) {
            val sessionTag = "Wavhop_${profile.deviceId}"
            val session = MediaSessionCompat(this, sessionTag)

            val volumeProvider = object : VolumeProviderCompat(
                VOLUME_CONTROL_ABSOLUTE,
                100,
                initialVolume.coerceIn(0, 100)
            ) {
                override fun onSetVolumeTo(volume: Int) {
                    val clamped = volume.coerceIn(0, 100)
                    val now = SystemClock.elapsedRealtime()
                    if (currentVolume != clamped) {
                        currentVolume = clamped
                    }
                    optimisticTracker.recordVolumeCommand(profile.deviceId, clamped, now)
                    sendThrottledDragVolume(profile.deviceId, clamped, now)
                }

                override fun onAdjustVolume(direction: Int) {
                    if (direction == 0) return
                    val nextVol = (currentVolume + (direction * 5)).coerceIn(0, 100)
                    val now = SystemClock.elapsedRealtime()
                    volumeDragJobs.remove(profile.deviceId)?.cancel()
                    pendingVolumeDragTarget.remove(profile.deviceId)
                    if (currentVolume != nextVol) {
                        currentVolume = nextVol
                    }
                    optimisticTracker.recordVolumeCommand(profile.deviceId, nextVol, now)
                    // Hardware button taps and holds always send immediately for instant live audio feedback on Windows
                    sendEncryptedControl(
                        profile.deviceId,
                        ControlCommandPayloadV1(action = "set_volume", volumePercent = nextVol)
                    )
                }
            }
            volumeProviders[profile.deviceId] = volumeProvider
            session.setPlaybackToRemote(volumeProvider)

            session.setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    applyOptimisticPlaybackAction(profile.deviceId, play = true)
                }

                override fun onPause() {
                    applyOptimisticPlaybackAction(profile.deviceId, play = false)
                }

                override fun onStop() {
                    applyOptimisticPlaybackAction(profile.deviceId, play = false)
                }

                override fun onSkipToNext() {
                    optimisticTracker.clearDevice(profile.deviceId)
                    sendEncryptedControl(profile.deviceId, ControlCommandPayloadV1(action = "next"))
                }

                override fun onSkipToPrevious() {
                    optimisticTracker.clearDevice(profile.deviceId)
                    sendEncryptedControl(profile.deviceId, ControlCommandPayloadV1(action = "previous"))
                }

                override fun onSeekTo(pos: Long) {
                    applyOptimisticSeekAction(profile.deviceId, pos)
                }
            })

            session
        }
    }

    private fun sendThrottledDragVolume(deviceId: String, clampedVolume: Int, nowElapsedMs: Long) {
        pendingVolumeDragTarget[deviceId] = clampedVolume
        val lastSent = lastVolumeDragSendMs[deviceId] ?: 0L
        val elapsed = nowElapsedMs - lastSent
        if (elapsed >= 45L) {
            volumeDragJobs.remove(deviceId)?.cancel()
            lastVolumeDragSendMs[deviceId] = nowElapsedMs
            pendingVolumeDragTarget.remove(deviceId)
            sendEncryptedControl(
                deviceId,
                ControlCommandPayloadV1(action = "set_volume", volumePercent = clampedVolume)
            )
        } else if (volumeDragJobs[deviceId]?.isActive != true) {
            val waitMs = (45L - elapsed).coerceAtLeast(10L)
            volumeDragJobs[deviceId] = serviceScope.launch {
                delay(waitMs)
                val finalVol = pendingVolumeDragTarget.remove(deviceId) ?: return@launch
                lastVolumeDragSendMs[deviceId] = SystemClock.elapsedRealtime()
                sendEncryptedControl(
                    deviceId,
                    ControlCommandPayloadV1(action = "set_volume", volumePercent = finalVol)
                )
            }
        }
    }

    private fun buildPlaybackState(state: DecryptedPcMediaState, updateTimeElapsedMs: Long): PlaybackStateCompat {
        var actions = PlaybackStateCompat.ACTION_PLAY or
                PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_PLAY_PAUSE
        if (state.canNext) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_NEXT
        if (state.canPrevious) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
        if (state.canSeek && state.durationMs > 0L) actions = actions or PlaybackStateCompat.ACTION_SEEK_TO

        val playbackStateInt = when {
            state.isPlaying -> PlaybackStateCompat.STATE_PLAYING
            state.isPaused -> PlaybackStateCompat.STATE_PAUSED
            else -> PlaybackStateCompat.STATE_STOPPED
        }
        val playbackSpeed = if (state.isPlaying) 1.0f else 0.0f

        return PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(
                playbackStateInt,
                state.positionMs,
                playbackSpeed,
                updateTimeElapsedMs
            )
            .build()
    }

    private fun extrapolateCurrentPositionMs(state: DecryptedPcMediaState, nowElapsedMs: Long): Long {
        if (!state.isPlaying) return state.positionMs
        val elapsed = (nowElapsedMs - state.receivedElapsedRealtimeMs).coerceAtLeast(0L)
        val extrapolated = state.positionMs + elapsed
        return if (state.durationMs > 0L) {
            extrapolated.coerceIn(0L, state.durationMs)
        } else {
            extrapolated.coerceAtLeast(0L)
        }
    }

    private fun applyOptimisticSeekAction(deviceId: String, requestedPosMs: Long) {
        val now = SystemClock.elapsedRealtime()
        val tracked = arbitrator.getTrackedState(deviceId)
        val clampedPos = if (tracked != null && tracked.durationMs > 0L) {
            requestedPosMs.coerceIn(0L, tracked.durationMs)
        } else {
            requestedPosMs.coerceAtLeast(0L)
        }

        if (tracked != null && !tracked.isStopped) {
            optimisticTracker.recordSeekCommand(
                deviceId = deviceId,
                targetPositionMs = clampedPos,
                trackKey = optimisticTracker.trackKeyFor(tracked),
                nowElapsedMs = now
            )
            val optimisticState = tracked.copy(
                positionMs = clampedPos,
                receivedElapsedRealtimeMs = now
            )
            mediaSessions[deviceId]?.setPlaybackState(buildPlaybackState(optimisticState, now))
            val decision = arbitrator.onDeviceStateUpdated(optimisticState)
            PairedPcRepository.updateLiveState(optimisticState, decision.activeDeviceId)
        }

        sendEncryptedControl(
            deviceId,
            ControlCommandPayloadV1(action = "seek", seekPositionMs = clampedPos)
        )
    }

    private fun applyOptimisticPlaybackAction(deviceId: String, play: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val targetStatus = if (play) "playing" else "paused"
        val tracked = arbitrator.getTrackedState(deviceId)

        if (tracked != null && !tracked.isStopped) {
            optimisticTracker.recordPlaybackCommand(deviceId, targetStatus, now)
            val frozenPos = extrapolateCurrentPositionMs(tracked, now)
            val optimisticState = tracked.copy(
                status = targetStatus,
                positionMs = frozenPos,
                receivedElapsedRealtimeMs = now
            )
            mediaSessions[deviceId]?.setPlaybackState(buildPlaybackState(optimisticState, now))
            val decision = arbitrator.onDeviceStateUpdated(optimisticState)
            PairedPcRepository.updateLiveState(optimisticState, decision.activeDeviceId)
            applyArbitrationDecision(decision)
        }

        sendEncryptedControl(
            deviceId,
            ControlCommandPayloadV1(action = if (play) "play" else "pause")
        )
    }

    private fun releaseMediaSession(deviceId: String) {
        mediaSessions.remove(deviceId)?.let { session ->
            try {
                session.setPlaybackState(
                    PlaybackStateCompat.Builder()
                        .setState(PlaybackStateCompat.STATE_NONE, 0L, 0f)
                        .build()
                )
                session.setMetadata(null)
                session.isActive = false
                session.release()
            } catch (_: Exception) {
            }
        }
        volumeProviders.remove(deviceId)
        lastMetadataSignatures.remove(deviceId)
        volumeDragJobs.remove(deviceId)?.cancel()
        pendingVolumeDragTarget.remove(deviceId)
        optimisticTracker.clearDevice(deviceId)
    }

    private fun updateMediaSessionForState(profile: PairedPcProfile, state: DecryptedPcMediaState) {
        if (state.isStopped) {
            // Completely release MediaSessionCompat when PC stops/quits/turns off so Android System UI
            // and paired smartwatches immediately dismiss the media card instead of keeping stale buttons
            releaseMediaSession(profile.deviceId)
            return
        }

        val session = getOrCreateMediaSession(profile, state.volumePercent)
        val clampedVol = state.volumePercent.coerceIn(0, 100)
        volumeProviders[profile.deviceId]?.let { vp ->
            if (vp.currentVolume != clampedVol) {
                vp.currentVolume = clampedVol
            }
        }

        val artId = System.identityHashCode(state.artworkBitmap)
        val metadataSig = "${state.title}|${state.artist}|${state.album}|${state.deviceName}|${state.sourceApp}|${state.durationMs}|$artId"
        if (lastMetadataSignatures[profile.deviceId] != metadataSig) {
            lastMetadataSignatures[profile.deviceId] = metadataSig
            val metadataBuilder = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, state.title.ifBlank { state.deviceName })
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, state.artist.ifBlank { state.sourceApp })
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, state.album)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, state.title.ifBlank { state.deviceName })
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, state.deviceName)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_DESCRIPTION, state.sourceApp)
                .putLong(
                    MediaMetadataCompat.METADATA_KEY_DURATION,
                    if (state.durationMs > 0L) state.durationMs else -1L
                )

            if (state.artworkBitmap != null) {
                metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, state.artworkBitmap)
                metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ART, state.artworkBitmap)
                metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, state.artworkBitmap)
            }

            session.setMetadata(metadataBuilder.build())
        }

        session.setPlaybackState(buildPlaybackState(state, state.receivedElapsedRealtimeMs))
    }

    private fun applyArbitrationDecision(decision: MultiPcSessionArbitrator.ArbitrationDecision) {
        PairedPcRepository.setActiveDeviceId(decision.activeDeviceId)

        for ((deviceId, session) in mediaSessions) {
            val shouldBeActive = (deviceId == decision.activeDeviceId) && !decision.shouldDismissNotification
            if (session.isActive != shouldBeActive) {
                session.isActive = shouldBeActive
            }
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val activeId = decision.activeDeviceId
        val activeState = decision.activeState

        if (decision.shouldDismissNotification || activeId == null || activeState == null) {
            for (deviceId in mediaSessions.keys.toList()) {
                releaseMediaSession(deviceId)
            }
            lastNotificationSignature = null
            nm.cancel(MEDIA_NOTIFICATION_ID)
            return
        }

        val activeSession = mediaSessions[activeId] ?: return
        val artId = System.identityHashCode(activeState.artworkBitmap)
        val notificationSig = "$activeId|${activeState.isPlaying}|${activeState.title}|${activeState.artist}|${activeState.deviceName}|${activeState.sourceApp}|$artId"
        if (lastNotificationSignature != notificationSig) {
            lastNotificationSignature = notificationSig
            val mediaNotification = buildActivePcMediaNotification(activeState, activeSession)
            nm.notify(MEDIA_NOTIFICATION_ID, mediaNotification)
        }
    }

    private fun buildActivePcMediaNotification(
        state: DecryptedPcMediaState,
        session: MediaSessionCompat
    ): Notification {
        val isPlaying = state.isPlaying

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevPendingIntent = serviceActionPendingIntent(ACTION_PREV, state.deviceId, 10)
        val playPausePendingIntent = serviceActionPendingIntent(
            if (isPlaying) ACTION_PAUSE else ACTION_PLAY,
            state.deviceId,
            11
        )
        val nextPendingIntent = serviceActionPendingIntent(ACTION_NEXT, state.deviceId, 12)

        val playPauseIcon = if (isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val playPauseTitle = if (isPlaying) "Pause" else "Play"

        val subtitleText = buildString {
            append(state.deviceName)
            if (state.sourceApp.isNotBlank()) {
                append(" • ")
                append(state.sourceApp)
            }
        }

        return NotificationCompat.Builder(this, MEDIA_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_laptop)
            .setContentTitle(state.title.ifBlank { state.deviceName })
            .setContentText(state.artist.ifBlank { state.deviceName })
            .setSubText(subtitleText)
            .setLargeIcon(state.artworkBitmap)
            .setContentIntent(openAppIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_previous, "Previous", prevPendingIntent)
            .addAction(playPauseIcon, playPauseTitle, playPausePendingIntent)
            .addAction(android.R.drawable.ic_media_next, "Next", nextPendingIntent)
            .setStyle(
                MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setRemotePlaybackInfo(state.deviceName, R.drawable.ic_laptop, openAppIntent)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun buildForegroundStandbyNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val disableAllIntent = Intent(this, MediaBridgeService::class.java)
            .setAction(ACTION_DISABLE_ALL_AND_STOP)
        val disableAllPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_DISABLE_ALL_AND_STOP,
            disableAllIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hideNoticeIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, FGS_CHANNEL_ID)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        val hideNoticePendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_CODE_HIDE_STANDBY_NOTIFICATION,
            hideNoticeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val expandedDescription =
            "Keeping your paired PCs connected. Safe to hide this notice forever without affecting wavhop. Tapping \"Disconnect all & stop\" toggles off all PCs in the app and stops the background service until you turn one back on."

        return NotificationCompat.Builder(this, FGS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_laptop)
            .setContentTitle("wavhop")
            .setContentText("Background relay active (safe to hide · expand for options)")
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedDescription))
            .setContentIntent(openAppIntent)
            .addAction(
                android.R.drawable.ic_lock_power_off,
                "Disconnect all & stop",
                disableAllPendingIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Hide notice",
                hideNoticePendingIntent
            )
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .build()
    }

    private fun serviceActionPendingIntent(action: String, deviceId: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, MediaBridgeService::class.java)
            .setAction(action)
            .putExtra(EXTRA_DEVICE_ID, deviceId)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(this, requestCode, intent, flags)
        } else {
            PendingIntent.getService(this, requestCode, intent, flags)
        }
    }

    private fun createNotificationChannels() {
        ensureNotificationChannels(applicationContext)
    }

    private fun syncMqttConnections(allProfiles: List<PairedPcProfile>) {
        if (isShuttingDown) return

        val enabledProfiles = allProfiles.filter { it.isEnabled }
        if (enabledProfiles.isEmpty()) {
            Log.i(TAG, "No enabled paired PCs remaining. Closing background connections and stopping service.")
            stopServiceCleanly()
            return
        }

        KeepAliveWorker.schedule(applicationContext)
        acquireWakeLock()

        val enabledIds = enabledProfiles.map { it.deviceId }.toSet()

        val removedIds = mqttClients.keys.filter { it !in enabledIds }
        for (removedId in removedIds) {
            mqttJobs.remove(removedId)?.cancel()
            mqttClients.remove(removedId)?.let { client ->
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        client.disconnectForcibly(1_000L, 1_000L)
                        client.close()
                    } catch (_: Exception) {
                    }
                }
            }
            mediaSessions.remove(removedId)?.let { session ->
                session.isActive = false
                session.release()
            }
            volumeProviders.remove(removedId)
            artworkCache.remove(removedId)
            val decision = arbitrator.removeDevice(removedId)
            applyArbitrationDecision(decision)
        }

        for (profile in enabledProfiles) {
            val existingClient = mqttClients[profile.deviceId]
            if (existingClient == null || (!existingClient.isConnected && mqttJobs[profile.deviceId]?.isActive != true)) {
                connectProfileWithBackoff(profile)
            }
        }

        updateOverallConnectionIndicator()
    }

    private fun stopServiceCleanly() {
        if (isShuttingDown) return
        isShuttingDown = true
        isServiceRunning = false

        KeepAliveWorker.cancel(applicationContext)
        unregisterNetworkCallback()
        staleCheckJob?.cancel()
        mqttJobs.values.forEach { it.cancel() }
        mqttJobs.clear()

        val clientsToClose = mqttClients.values.toList()
        mqttClients.clear()
        if (clientsToClose.isNotEmpty()) {
            CoroutineScope(Dispatchers.IO).launch {
                for (client in clientsToClose) {
                    try {
                        client.disconnectForcibly(500L, 500L)
                        client.close()
                    } catch (_: Exception) {
                    }
                }
            }
        }

        for (deviceId in mediaSessions.keys.toList()) {
            releaseMediaSession(deviceId)
        }
        volumeProviders.clear()
        artworkCache.clear()
        PairedPcRepository.setActiveDeviceId(null)
        PairedPcRepository.setMqttConnected(false)

        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(MEDIA_NOTIFICATION_ID)
        } catch (_: Exception) {
        }

        releaseWakeLock()
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    private fun connectProfileWithBackoff(profile: PairedPcProfile) {
        if (isShuttingDown) return
        mqttJobs.remove(profile.deviceId)?.cancel()
        val job = serviceScope.launch(Dispatchers.IO) {
            var attempt = 0
            while (isActive) {
                val latestProfile = PairedPcRepository.profilesFlow.value
                    .find { it.deviceId == profile.deviceId && it.isEnabled }
                    ?: break

                try {
                    val existing = mqttClients[latestProfile.deviceId]
                    if (existing?.isConnected == true) break

                    val clientId = "wavhop-and-${latestProfile.deviceId}-${UUID.randomUUID().toString().take(6)}"
                    val client = existing ?: MqttAsyncClient(
                        latestProfile.pahoServerUri,
                        clientId,
                        MemoryPersistence()
                    ).also {
                        it.setCallback(createCallbackForProfile(latestProfile))
                        mqttClients[latestProfile.deviceId] = it
                    }

                    val options = MqttConnectOptions().apply {
                        userName = latestProfile.username
                        password = latestProfile.password.toCharArray()
                        isCleanSession = false
                        keepAliveInterval = 30
                        connectionTimeout = 15
                        isAutomaticReconnect = false
                        if (latestProfile.pahoServerUri.startsWith("ssl://")) {
                            socketFactory = SSLSocketFactory.getDefault()
                        }
                    }

                    Log.i(TAG, "Connecting to ${latestProfile.pahoServerUri} for PC '${latestProfile.deviceName}'...")
                    client.connect(options).waitForCompletion(15_000L)
                    updateOverallConnectionIndicator()
                    attempt = 0
                    break
                } catch (e: Exception) {
                    attempt++
                    updateOverallConnectionIndicator()
                    val backoffSeconds = min(60.0, 2.0.pow(min(attempt, 6).toDouble())).toLong()
                    Log.w(TAG, "MQTT connect failed for '${latestProfile.deviceName}' (${e.message}). Retrying in ${backoffSeconds}s...")
                    delay(backoffSeconds * 1_000L)
                }
            }
        }
        mqttJobs[profile.deviceId] = job
    }

    private fun createCallbackForProfile(profile: PairedPcProfile): MqttCallbackExtended {
        return object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                if (isShuttingDown) return
                updateOverallConnectionIndicator()
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        val client = mqttClients[profile.deviceId] ?: return@launch
                        client.subscribe(profile.wildcardStateTopic, 1).waitForCompletion(5_000L)
                        Log.i(TAG, "Subscribed to wildcard topic ${profile.wildcardStateTopic}")
                        // Send encrypted pair_ack so the Windows PC knows pairing succeeded and can auto-close the QR modal
                        sendEncryptedControl(profile.deviceId, ControlCommandPayloadV1(action = "pair_ack"))
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to subscribe to ${profile.wildcardStateTopic}", e)
                    }
                }
            }

            override fun connectionLost(cause: Throwable?) {
                if (isShuttingDown) return
                Log.w(TAG, "Connection lost for PC '${profile.deviceName}': ${cause?.message}")
                updateOverallConnectionIndicator()
                connectProfileWithBackoff(profile)
            }

            override fun messageArrived(topic: String?, message: MqttMessage?) {
                val encryptedBase64 = message?.payload?.let { String(it, Charsets.UTF_8).trim() } ?: return
                if (encryptedBase64.isEmpty() || topic == null) return

                val parts = topic.split("/")
                val topicDeviceId = if (parts.size >= 5 && parts[3] == "devices") parts[4] else profile.deviceId

                val matchingProfile = PairedPcRepository.profilesFlow.value.find {
                    it.deviceId == topicDeviceId && it.isEnabled
                } ?: return

                handleEncryptedStateMessage(matchingProfile, encryptedBase64)
            }

            override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
        }
    }

    private fun handleEncryptedStateMessage(profile: PairedPcProfile, encryptedBase64: String) {
        try {
            val decryptedJson = AesGcmCrypto.decrypt(encryptedBase64, profile.aesKeyBase64)
            val jsonObj = JSONObject(decryptedJson)

            // If the Windows PC explicitly initiated Reset/Unpair, automatically remove it from this Android device
            if (jsonObj.optString("status", "").equals("unpaired", ignoreCase = true)) {
                Log.i(TAG, "Received authenticated unpair notice from PC '${profile.deviceName}'. Removing profile...")
                serviceScope.launch(Dispatchers.Main) {
                    PairedPcRepository.deleteProfile(applicationContext, profile.deviceId)
                }
                return
            }

            val rawArtB64 = when {
                !jsonObj.isNull("artwork_base64") -> jsonObj.optString("artwork_base64", "")
                !jsonObj.isNull("artworkBase64") -> jsonObj.optString("artworkBase64", "")
                else -> ""
            }.ifBlank { null }

            val bitmap: Bitmap? = if (rawArtB64 != null) {
                val cached = artworkCache[profile.deviceId]
                if (cached != null && cached.first == rawArtB64) {
                    cached.second
                } else {
                    try {
                        val bytes = Base64.getDecoder().decode(rawArtB64)
                        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (decoded != null) {
                            artworkCache[profile.deviceId] = Pair(rawArtB64, decoded)
                        }
                        decoded
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to decode album artwork for ${profile.deviceName}", e)
                        null
                    }
                }
            } else {
                artworkCache.remove(profile.deviceId)
                null
            }

            val parsedState = DecryptedPcMediaState.fromDecryptedJson(
                deviceId = profile.deviceId,
                fallbackDeviceName = profile.deviceName,
                rawJson = decryptedJson,
                artworkBitmap = bitmap,
                receivedElapsedRealtimeMs = SystemClock.elapsedRealtime()
            )

            serviceScope.launch(Dispatchers.Main) {
                val nowElapsed = SystemClock.elapsedRealtime()
                val reconciledState = optimisticTracker.reconcileIncomingState(
                    deviceId = profile.deviceId,
                    incoming = parsedState,
                    nowElapsedMs = nowElapsed
                )
                updateMediaSessionForState(profile, reconciledState)
                val decision = arbitrator.onDeviceStateUpdated(reconciledState)
                PairedPcRepository.updateLiveState(reconciledState, decision.activeDeviceId)
                applyArbitrationDecision(decision)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt or parse state payload for PC '${profile.deviceName}'", e)
        }
    }

    private fun notifyPcOfClientUnpairAndDelete(deviceId: String) {
        val profile = PairedPcRepository.profilesFlow.value.find { it.deviceId == deviceId }
        if (profile == null) {
            PairedPcRepository.deleteProfile(applicationContext, deviceId)
            return
        }

        serviceScope.launch(Dispatchers.IO) {
            try {
                val client = mqttClients[profile.deviceId]
                if (client != null && client.isConnected) {
                    val cmd = ControlCommandPayloadV1(
                        action = "client_unpaired",
                        clientId = PairedPcRepository.getOrCreateClientId(applicationContext),
                        clientName = PairedPcRepository.getFriendlyDeviceName(applicationContext)
                    )
                    val encryptedBase64 = AesGcmCrypto.encrypt(cmd.toJsonString(), profile.aesKeyBase64)
                    val mqttMsg = MqttMessage(encryptedBase64.toByteArray(Charsets.UTF_8)).apply {
                        qos = 1
                        isRetained = false
                    }
                    client.publish(profile.controlTopic, mqttMsg).waitForCompletion(2_000L)
                }
            } catch (_: Exception) {
            } finally {
                serviceScope.launch(Dispatchers.Main) {
                    PairedPcRepository.deleteProfile(applicationContext, deviceId)
                }
            }
        }
    }

    fun sendEncryptedControl(deviceId: String, command: ControlCommandPayloadV1) {
        val profile = PairedPcRepository.profilesFlow.value.find { it.deviceId == deviceId && it.isEnabled }
            ?: return

        serviceScope.launch(Dispatchers.IO) {
            try {
                val client = mqttClients[profile.deviceId]
                if (client == null || !client.isConnected) {
                    connectProfileWithBackoff(profile)
                    return@launch
                }

                val enrichedCommand = command.copy(
                    clientId = command.clientId ?: PairedPcRepository.getOrCreateClientId(applicationContext),
                    clientName = command.clientName ?: PairedPcRepository.getFriendlyDeviceName(applicationContext)
                )

                val plaintextJson = enrichedCommand.toJsonString()
                val encryptedBase64 = AesGcmCrypto.encrypt(plaintextJson, profile.aesKeyBase64)
                val isLifecycleAction = command.action == "pair_ack" || command.action == "client_unpaired"
                val mqttMsg = MqttMessage(encryptedBase64.toByteArray(Charsets.UTF_8)).apply {
                    // Use QoS 0 for real-time playback/volume controls so offline clicks are never queued and replayed later
                    qos = if (isLifecycleAction) 1 else 0
                    isRetained = false
                }
                client.publish(profile.controlTopic, mqttMsg)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to publish encrypted control '${command.action}' to ${profile.deviceName}", e)
            }
        }
    }

    private fun startStaleSessionSweepLoop() {
        staleCheckJob?.cancel()
        staleCheckJob = serviceScope.launch {
            while (isActive) {
                delay(30_000L)
                if (mediaSessions.isNotEmpty()) {
                    val decision = arbitrator.evaluate(System.currentTimeMillis())
                    if (decision.shouldDismissNotification) {
                        applyArbitrationDecision(decision)
                    }
                }
            }
        }
    }

    private fun updateOverallConnectionIndicator() {
        val anyConnected = mqttClients.values.any {
            try {
                it.isConnected
            } catch (_: Exception) {
                false
            }
        }
        PairedPcRepository.setMqttConnected(anyConnected)
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (isShuttingDown) return
            syncMqttConnections(PairedPcRepository.profilesFlow.value)
        }
    }

    private fun registerNetworkCallback() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, networkCallback)
        } catch (e: Exception) {
            Log.w(TAG, "Could not register NetworkCallback", e)
        }
    }

    private fun unregisterNetworkCallback() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        isServiceRunning = false
        isShuttingDown = true
        unregisterNetworkCallback()
        staleCheckJob?.cancel()
        mqttJobs.values.forEach { it.cancel() }
        mqttJobs.clear()

        for (client in mqttClients.values) {
            try {
                client.disconnectForcibly(500L, 500L)
                client.close()
            } catch (_: Exception) {
            }
        }
        mqttClients.clear()

        for (session in mediaSessions.values) {
            try {
                session.isActive = false
                session.release()
            } catch (_: Exception) {
            }
        }
        mediaSessions.clear()
        volumeProviders.clear()
        lastMetadataSignatures.clear()
        lastNotificationSignature = null
        volumeDragJobs.values.forEach { it.cancel() }
        volumeDragJobs.clear()
        pendingVolumeDragTarget.clear()
        lastVolumeDragSendMs.clear()
        optimisticTracker.clearAll()
        artworkCache.clear()
        PairedPcRepository.setMqttConnected(false)
        serviceScope.cancel()

        releaseWakeLock()
        super.onDestroy()
    }
}
