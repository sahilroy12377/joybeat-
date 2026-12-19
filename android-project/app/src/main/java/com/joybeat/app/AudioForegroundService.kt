package com.joybeat.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Lightweight background service tuned for 2GB RAM Android devices.
 * Handles 100% automatic session open/close for known and unknown devices,
 * orphan-session recovery, 48-hour rolling purge, and lightweight 8-second RSSI sampling.
 */
class AudioForegroundService : Service() {

    private lateinit var db: AudioLogDb
    private lateinit var overlayController: OverlayController

    private val signalHandler = Handler(Looper.getMainLooper())
    private val recentRssiSamples = ArrayDeque<Int>(MAX_TREND_SAMPLES)
    private var activeBtDevice: BluetoothDevice? = null
    private var activeBtKey: String? = null
    private var isScreenOff = false
    private var lastPlugState = -1
    private var dynamicRegistered = false

    private val signalSampleRunnable = object : Runnable {
        override fun run() {
            val btKey = activeBtKey
            val btDevice = activeBtDevice
            if (btKey == null || btDevice == null || isScreenOff) return

            if (hasBluetoothPermission()) {
                val rssi = SignalAnalyzer.tryReadDeviceRssi(btDevice)
                if (rssi != null) {
                    pushRssiSample(rssi)
                    val trend = SignalAnalyzer.computeProximityTrend(recentRssiSamples.toList())
                    db.recordRssiSample(btKey, rssi, trend)
                    broadcastRefresh()
                }
            }
            signalHandler.postDelayed(this, SIGNAL_SAMPLE_INTERVAL_MS)
        }
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_HEADSET_PLUG -> onWiredHeadsetPlug(intent)
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOff = true
                    stopSignalSampling()
                    overlayController.hide()
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOff = false
                    if (activeBtKey != null && activeBtDevice != null) {
                        startSignalSampling()
                    }
                }
                ACTION_VOLUME_CHANGED -> onVolumeChanged()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        db = AudioLogDb(this)
        db.finalizeOrphanedSessions()
        db.purgeExpiredSessions()

        overlayController = OverlayController(this)
        ensureNotificationChannel()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(getString(R.string.notif_idle)),
                fgsType
            )
        } catch (_: SecurityException) {
            stopSelf()
            return
        }

        registerDynamicReceivers()
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                db.purgeExpiredSessions()
                updateNotification(getString(R.string.notif_idle))
            }

            ACTION_STOP -> {
                stopSignalSampling()
                recentRssiSamples.clear()
                activeBtDevice = null
                activeBtKey = null
                overlayController.hide()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_BT_CONNECTED -> {
                val name = intent.getStringExtra(EXTRA_BT_NAME)
                val mac = intent.getStringExtra(EXTRA_BT_MAC)
                val device = readBluetoothDeviceExtra(intent)
                val battery = readOptionalIntExtra(intent, EXTRA_BATTERY_PCT)?.takeIf { it in 0..100 }
                val rssi = readOptionalIntExtra(intent, EXTRA_RSSI_DBM)?.takeIf { it in -120..10 }
                handleBluetoothConnected(name, mac, device, battery, rssi)
            }

            ACTION_BT_DISCONNECTED -> {
                val name = intent.getStringExtra(EXTRA_BT_NAME)
                val mac = intent.getStringExtra(EXTRA_BT_MAC)
                val rssi = readOptionalIntExtra(intent, EXTRA_RSSI_DBM)?.takeIf { it in -120..10 }
                handleBluetoothDisconnected(name, mac, rssi)
            }

            ACTION_BT_BATTERY -> {
                val name = intent.getStringExtra(EXTRA_BT_NAME)
                val mac = intent.getStringExtra(EXTRA_BT_MAC)
                val battery = readOptionalIntExtra(intent, EXTRA_BATTERY_PCT)?.takeIf { it in 0..100 }
                if (battery != null) {
                    val match = db.matchBluetoothDevice(name, mac, autoBindMac = true)
                    if (!match.isUnknown) {
                        db.updateBattery(match.device.deviceKey, battery)
                        broadcastRefresh()
                    }
                }
            }

            ACTION_TEST_OVERLAY -> {
                // Strictly read-only: NEVER writes to AudioLogDb.
                val key = intent.getStringExtra(EXTRA_DEVICE_KEY) ?: AudioLogDb.KEY_ZEB_THUNDER
                val device = db.getDeviceByKey(key) ?: return START_STICKY
                val agg = db.getDeviceAggregate(device.deviceKey)
                val currentVol = getCurrentVolumePct()
                overlayController.show(
                    OverlayData(
                        device = device,
                        isConnected = true,
                        isTestPreview = true,
                        sessionDurationMs = db.getActiveSessionDurationMs(device.deviceKey),
                        todayDurationMs = agg.todayDurationMs,
                        currentVolumePct = currentVol,
                        avgVolumePct = agg.avgVolumePct,
                        maxVolumePct = maxOf(agg.maxVolumePct, currentVol),
                        disconnectCount = agg.totalDisconnects,
                        batteryPct = device.lastBatteryPct,
                        hasMic = device.lastHasMic,
                        isUnknown = false,
                        lastRssiDbm = agg.lastRssiDbm,
                        proximityTrend = agg.lastProximityTrend
                    )
                )
            }
        }
        return START_STICKY
    }

    private fun handleBluetoothConnected(
        name: String?,
        mac: String?,
        btDevice: BluetoothDevice?,
        battery: Int?,
        initialRssi: Int?
    ) {
        val match = db.matchBluetoothDevice(name, mac, autoBindMac = true)
        val device = match.device
        val cleanMac = mac.orEmpty()
        val currentVol = getCurrentVolumePct()

        recentRssiSamples.clear()
        if (initialRssi != null) pushRssiSample(initialRssi)
        val trend = SignalAnalyzer.computeProximityTrend(recentRssiSamples.toList())

        db.startRealSession(
            deviceKey = device.deviceKey,
            deviceName = device.displayName,
            deviceMac = cleanMac,
            connectionType = AudioLogDb.CONN_BLUETOOTH,
            isKnown = !match.isUnknown,
            initialVolumePct = currentVol,
            batteryPct = battery,
            hasMic = false,
            initialRssiDbm = initialRssi
        )

        activeDeviceKey = device.deviceKey
        activeBtKey = device.deviceKey
        activeBtDevice = btDevice
        if (!isScreenOff && btDevice != null) {
            startSignalSampling()
        }

        val agg = db.getDeviceAggregate(device.deviceKey)
        updateNotification(
            if (match.isUnknown) {
                "Unknown device: ${device.displayName}"
            } else {
                "Connected: ${device.displayName}"
            }
        )

        overlayController.show(
            OverlayData(
                device = device.copy(lastBatteryPct = battery),
                isConnected = true,
                isTestPreview = false,
                sessionDurationMs = 0L,
                todayDurationMs = agg.todayDurationMs,
                currentVolumePct = currentVol,
                avgVolumePct = agg.avgVolumePct,
                maxVolumePct = maxOf(agg.maxVolumePct, currentVol),
                disconnectCount = agg.totalDisconnects,
                batteryPct = battery,
                hasMic = false,
                isUnknown = match.isUnknown,
                lastRssiDbm = initialRssi,
                proximityTrend = trend
            )
        )
        broadcastRefresh()
    }

    private fun handleBluetoothDisconnected(name: String?, mac: String?, finalRssi: Int?) {
        val match = db.matchBluetoothDevice(name, mac, autoBindMac = false)
        val device = match.device
        val cleanMac = mac.orEmpty()

        if (finalRssi != null) pushRssiSample(finalRssi)
        val trend = SignalAnalyzer.computeProximityTrend(recentRssiSamples.toList())

        val closed = db.endRealSession(device.deviceKey, cleanMac, finalRssi)
        if (activeBtKey == device.deviceKey) {
            stopSignalSampling()
            recentRssiSamples.clear()
            activeBtKey = null
            activeBtDevice = null
        }
        if (activeDeviceKey == device.deviceKey) {
            activeDeviceKey = null
        }

        val agg = db.getDeviceAggregate(device.deviceKey)
        val currentVol = getCurrentVolumePct()
        val dropReason = closed?.disconnectReasonProxy
            ?: SignalAnalyzer.classifyDisconnectReason(finalRssi, 0)

        updateNotification(getString(R.string.notif_idle))
        overlayController.show(
            OverlayData(
                device = device,
                isConnected = false,
                isTestPreview = false,
                sessionDurationMs = closed?.durationMs ?: 0L,
                todayDurationMs = agg.todayDurationMs,
                currentVolumePct = currentVol,
                avgVolumePct = agg.avgVolumePct,
                maxVolumePct = agg.maxVolumePct,
                disconnectCount = agg.totalDisconnects,
                batteryPct = device.lastBatteryPct,
                hasMic = false,
                isUnknown = match.isUnknown,
                lastRssiDbm = closed?.lastRssiDbm ?: finalRssi,
                proximityTrend = closed?.proximityTrend ?: trend,
                disconnectReasonProxy = dropReason
            )
        )
        broadcastRefresh()
    }

    private fun onWiredHeadsetPlug(intent: Intent) {
        val state = intent.getIntExtra("state", -1)
        val hasMic = intent.getIntExtra("microphone", 0) == 1

        if (lastPlugState == -1) {
            lastPlugState = state
            if (state != 1) return
        }
        if (state == lastPlugState) return
        lastPlugState = state

        val device = db.getDeviceByKey(AudioLogDb.KEY_MAKPOWER) ?: return
        val currentVol = getCurrentVolumePct()

        if (state == 1) {
            db.startRealSession(
                deviceKey = device.deviceKey,
                deviceName = device.displayName,
                deviceMac = "",
                connectionType = AudioLogDb.CONN_WIRED,
                isKnown = true,
                initialVolumePct = currentVol,
                batteryPct = null,
                hasMic = hasMic,
                initialRssiDbm = null
            )
            activeDeviceKey = device.deviceKey
            val agg = db.getDeviceAggregate(device.deviceKey)
            updateNotification("Plugged in: ${device.displayName}")
            overlayController.show(
                OverlayData(
                    device = device.copy(lastHasMic = hasMic),
                    isConnected = true,
                    isTestPreview = false,
                    sessionDurationMs = 0L,
                    todayDurationMs = agg.todayDurationMs,
                    currentVolumePct = currentVol,
                    avgVolumePct = agg.avgVolumePct,
                    maxVolumePct = maxOf(agg.maxVolumePct, currentVol),
                    disconnectCount = agg.totalDisconnects,
                    batteryPct = null,
                    hasMic = hasMic,
                    isUnknown = false,
                    lastRssiDbm = null,
                    proximityTrend = SignalAnalyzer.WIRED_NO_RF_LABEL
                )
            )
        } else if (state == 0) {
            val closed = db.endRealSession(device.deviceKey, "", null)
            if (activeDeviceKey == device.deviceKey) {
                activeDeviceKey = activeBtKey
            }
            val agg = db.getDeviceAggregate(device.deviceKey)
            updateNotification(getString(R.string.notif_idle))
            overlayController.show(
                OverlayData(
                    device = device.copy(lastHasMic = hasMic),
                    isConnected = false,
                    isTestPreview = false,
                    sessionDurationMs = closed?.durationMs ?: 0L,
                    todayDurationMs = agg.todayDurationMs,
                    currentVolumePct = currentVol,
                    avgVolumePct = agg.avgVolumePct,
                    maxVolumePct = agg.maxVolumePct,
                    disconnectCount = agg.totalDisconnects,
                    batteryPct = null,
                    hasMic = hasMic,
                    isUnknown = false,
                    lastRssiDbm = null,
                    proximityTrend = SignalAnalyzer.WIRED_NO_RF_LABEL
                )
            )
        }
        broadcastRefresh()
    }

    private fun pushRssiSample(rssiDbm: Int) {
        if (recentRssiSamples.size >= MAX_TREND_SAMPLES) {
            recentRssiSamples.removeFirst()
        }
        recentRssiSamples.addLast(rssiDbm)
    }

    private fun startSignalSampling() {
        stopSignalSampling()
        signalHandler.postDelayed(signalSampleRunnable, SIGNAL_SAMPLE_INTERVAL_MS)
    }

    private fun stopSignalSampling() {
        signalHandler.removeCallbacks(signalSampleRunnable)
    }

    private fun onVolumeChanged() {
        val key = activeDeviceKey ?: return
        db.recordVolumeSnapshot(key, getCurrentVolumePct())
    }

    private fun readOptionalIntExtra(intent: Intent, key: String): Int? {
        return if (intent.hasExtra(key)) intent.getIntExtra(key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE } else null
    }

    private fun readBluetoothDeviceExtra(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_BT_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_BT_DEVICE)
        }
    }

    private fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun getCurrentVolumePct(): Int {
        val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 0
        val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return ((current * 100f) / max).toInt().coerceIn(0, 100)
    }

    private fun registerDynamicReceivers() {
        if (dynamicRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_HEADSET_PLUG)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(ACTION_VOLUME_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(systemReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(systemReceiver, filter)
        }
        dynamicRegistered = true
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_description)
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_audio)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pi)
            .build()
    }

    private fun updateNotification(text: String) {
        val canNotify = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else true
        if (!canNotify) return
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun broadcastRefresh() {
        sendBroadcast(Intent(ACTION_DATA_UPDATED).setPackage(packageName))
    }

    override fun onDestroy() {
        isRunning = false
        stopSignalSampling()
        recentRssiSamples.clear()
        activeBtDevice = null
        activeBtKey = null
        activeDeviceKey = null
        overlayController.hide()
        if (dynamicRegistered) {
            try { unregisterReceiver(systemReceiver) } catch (_: IllegalArgumentException) { }
            dynamicRegistered = false
        }
        db.close()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "joybeat_monitor_channel"
        const val NOTIFICATION_ID = 3001
        private const val SIGNAL_SAMPLE_INTERVAL_MS = 8000L
        private const val MAX_TREND_SAMPLES = 4

        const val ACTION_START = "com.joybeat.app.START"
        const val ACTION_STOP = "com.joybeat.app.STOP"
        const val ACTION_BT_CONNECTED = "com.joybeat.app.BT_CONNECTED"
        const val ACTION_BT_DISCONNECTED = "com.joybeat.app.BT_DISCONNECTED"
        const val ACTION_BT_BATTERY = "com.joybeat.app.BT_BATTERY"
        const val ACTION_TEST_OVERLAY = "com.joybeat.app.TEST_OVERLAY"
        const val ACTION_DATA_UPDATED = "com.joybeat.app.DATA_UPDATED"

        const val EXTRA_BT_NAME = "extra_bt_name"
        const val EXTRA_BT_MAC = "extra_bt_mac"
        const val EXTRA_BT_DEVICE = "extra_bt_device"
        const val EXTRA_BATTERY_PCT = "extra_battery_pct"
        const val EXTRA_RSSI_DBM = "extra_rssi_dbm"
        const val EXTRA_DEVICE_KEY = "extra_device_key"

        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var activeDeviceKey: String? = null
            private set

        fun dispatch(context: Context, intent: Intent) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
                // Guard against Android 12+ background start limits
            }
        }
    }
}
