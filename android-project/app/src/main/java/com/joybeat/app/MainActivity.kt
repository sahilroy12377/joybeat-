package com.joybeat.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * Joybeat main dashboard with simple, friendly English navigation tabs:
 * Overview | Devices | Logs | Permissions.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var db: AudioLogDb

    private lateinit var tvTopPermissionIndicator: TextView
    private lateinit var tabOverview: TextView
    private lateinit var tabDevices: TextView
    private lateinit var tabLogs: TextView
    private lateinit var tabPermissions: TextView

    private lateinit var sectionOverview: LinearLayout
    private lateinit var sectionDevices: LinearLayout
    private lateinit var sectionLogs: LinearLayout
    private lateinit var sectionPermissions: LinearLayout

    private lateinit var tvMostUsedDevice: TextView
    private lateinit var tvMostUsedMeta: TextView
    private lateinit var tvTodayTotal: TextView
    private lateinit var tvTotalDrops: TextView
    private lateinit var tvAvgVolume: TextView
    private lateinit var tvSignalSummary: TextView
    private lateinit var pbSignalBar: ProgressBar
    private lateinit var tvSignalTrend: TextView
    private lateinit var tvDropSummary: TextView
    private lateinit var tvServiceState: TextView
    private lateinit var btnToggleService: Button
    private lateinit var btnTestOverlay: Button

    private lateinit var containerDevices: LinearLayout
    private lateinit var tvEarSafetySummary: TextView
    private lateinit var containerLogs: LinearLayout

    private lateinit var tvPermOverlayStatus: TextView
    private lateinit var tvPermBluetoothStatus: TextView
    private lateinit var tvPermNotifStatus: TextView
    private lateinit var btnGrantOverlay: Button
    private lateinit var btnGrantBluetooth: Button
    private lateinit var btnGrantNotifications: Button

    private var activeTab = TAB_OVERVIEW

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        ensureMonitorRunningIfAllowed()
        refreshAll()
    }

    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioForegroundService.ACTION_DATA_UPDATED) {
                refreshAll()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        db = AudioLogDb(this)
        db.finalizeOrphanedSessions(AudioForegroundService.activeDeviceKey)
        db.purgeExpiredSessions()

        bindViews()
        wireClicks()
        ensureMonitorRunningIfAllowed()
        selectTab(TAB_OVERVIEW)
    }

    override fun onResume() {
        super.onResume()
        db.purgeExpiredSessions()
        val filter = IntentFilter(AudioForegroundService.ACTION_DATA_UPDATED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(refreshReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(refreshReceiver, filter)
        }
        refreshAll()
    }

    override fun onPause() {
        try { unregisterReceiver(refreshReceiver) } catch (_: IllegalArgumentException) { }
        super.onPause()
    }

    override fun onDestroy() {
        db.close()
        super.onDestroy()
    }

    private fun ensureMonitorRunningIfAllowed() {
        if (!AudioForegroundService.isRunning && hasBluetoothPermission()) {
            AudioForegroundService.dispatch(
                this,
                Intent(this, AudioForegroundService::class.java).apply {
                    action = AudioForegroundService.ACTION_START
                }
            )
        }
    }

    private fun bindViews() {
        tvTopPermissionIndicator = findViewById(R.id.tvTopPermissionIndicator)
        tabOverview = findViewById(R.id.tabOverview)
        tabDevices = findViewById(R.id.tabDevices)
        tabLogs = findViewById(R.id.tabLogs)
        tabPermissions = findViewById(R.id.tabPermissions)

        sectionOverview = findViewById(R.id.sectionOverview)
        sectionDevices = findViewById(R.id.sectionDevices)
        sectionLogs = findViewById(R.id.sectionLogs)
        sectionPermissions = findViewById(R.id.sectionPermissions)

        tvMostUsedDevice = findViewById(R.id.tvMostUsedDevice)
        tvMostUsedMeta = findViewById(R.id.tvMostUsedMeta)
        tvTodayTotal = findViewById(R.id.tvTodayTotal)
        tvTotalDrops = findViewById(R.id.tvTotalDrops)
        tvAvgVolume = findViewById(R.id.tvAvgVolume)
        tvSignalSummary = findViewById(R.id.tvSignalSummary)
        pbSignalBar = findViewById(R.id.pbSignalBar)
        tvSignalTrend = findViewById(R.id.tvSignalTrend)
        tvDropSummary = findViewById(R.id.tvDropSummary)
        tvServiceState = findViewById(R.id.tvServiceState)
        btnToggleService = findViewById(R.id.btnToggleService)
        btnTestOverlay = findViewById(R.id.btnTestOverlay)

        containerDevices = findViewById(R.id.containerDevices)
        tvEarSafetySummary = findViewById(R.id.tvEarSafetySummary)
        containerLogs = findViewById(R.id.containerLogs)

        tvPermOverlayStatus = findViewById(R.id.tvPermOverlayStatus)
        tvPermBluetoothStatus = findViewById(R.id.tvPermBluetoothStatus)
        tvPermNotifStatus = findViewById(R.id.tvPermNotifStatus)
        btnGrantOverlay = findViewById(R.id.btnGrantOverlay)
        btnGrantBluetooth = findViewById(R.id.btnGrantBluetooth)
        btnGrantNotifications = findViewById(R.id.btnGrantNotifications)
    }

    private fun wireClicks() {
        tabOverview.setOnClickListener { selectTab(TAB_OVERVIEW) }
        tabDevices.setOnClickListener { selectTab(TAB_DEVICES) }
        tabLogs.setOnClickListener { selectTab(TAB_LOGS) }
        tabPermissions.setOnClickListener { selectTab(TAB_PERMISSIONS) }

        btnToggleService.setOnClickListener {
            if (AudioForegroundService.isRunning) {
                startService(Intent(this, AudioForegroundService::class.java).apply {
                    action = AudioForegroundService.ACTION_STOP
                })
                btnToggleService.postDelayed({ refreshAll() }, 250)
            } else {
                if (!hasBluetoothPermission()) {
                    Toast.makeText(
                        this,
                        "Please allow Bluetooth Access first in Permissions.",
                        Toast.LENGTH_SHORT
                    ).show()
                    selectTab(TAB_PERMISSIONS)
                    return@setOnClickListener
                }
                AudioForegroundService.dispatch(
                    this,
                    Intent(this, AudioForegroundService::class.java).apply {
                        action = AudioForegroundService.ACTION_START
                    }
                )
                btnToggleService.postDelayed({ refreshAll() }, 250)
            }
        }

        btnTestOverlay.setOnClickListener {
            dispatchTestOverlay(AudioLogDb.KEY_ZEB_THUNDER)
        }

        btnGrantOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        btnGrantBluetooth.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                ensureMonitorRunningIfAllowed()
                refreshAll()
            }
        }

        btnGrantNotifications.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                refreshAll()
            }
        }
    }

    private fun dispatchTestOverlay(deviceKey: String) {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Please allow Screen Overlay first in Permissions.",
                Toast.LENGTH_SHORT
            ).show()
            selectTab(TAB_PERMISSIONS)
            return
        }
        if (!hasBluetoothPermission()) {
            Toast.makeText(
                this,
                "Please allow Bluetooth Access first in Permissions.",
                Toast.LENGTH_SHORT
            ).show()
            selectTab(TAB_PERMISSIONS)
            return
        }
        val intent = Intent(this, AudioForegroundService::class.java).apply {
            action = AudioForegroundService.ACTION_TEST_OVERLAY
            putExtra(AudioForegroundService.EXTRA_DEVICE_KEY, deviceKey)
        }
        AudioForegroundService.dispatch(this, intent)
    }

    private fun selectTab(tab: Int) {
        activeTab = tab
        sectionOverview.visibility = if (tab == TAB_OVERVIEW) View.VISIBLE else View.GONE
        sectionDevices.visibility = if (tab == TAB_DEVICES) View.VISIBLE else View.GONE
        sectionLogs.visibility = if (tab == TAB_LOGS) View.VISIBLE else View.GONE
        sectionPermissions.visibility = if (tab == TAB_PERMISSIONS) View.VISIBLE else View.GONE

        styleTab(tabOverview, tab == TAB_OVERVIEW)
        styleTab(tabDevices, tab == TAB_DEVICES)
        styleTab(tabLogs, tab == TAB_LOGS)
        styleTab(tabPermissions, tab == TAB_PERMISSIONS)
    }

    private fun styleTab(view: TextView, selected: Boolean) {
        if (selected) {
            view.setBackgroundResource(R.drawable.bg_tab_active)
            view.setTextColor(ContextCompat.getColor(this, R.color.accent_teal))
        } else {
            view.setBackgroundResource(android.R.color.transparent)
            view.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }
    }

    private fun refreshAll() {
        val overlayOk = Settings.canDrawOverlays(this)
        val btOk = hasBluetoothPermission()
        val notifOk = hasNotificationPermission()
        val allOk = overlayOk && btOk && notifOk

        tvTopPermissionIndicator.text = if (allOk) "Ready" else "Setup needed"
        tvTopPermissionIndicator.setTextColor(
            ContextCompat.getColor(this, if (allOk) R.color.status_ok else R.color.status_warn)
        )

        val mostUsed = db.getMostUsedDevice()
        if (mostUsed == null) {
            tvMostUsedDevice.text = getString(R.string.no_usage_yet)
            tvMostUsedMeta.text = "Connect your headphones or earbuds to start tracking."
        } else {
            tvMostUsedDevice.text = mostUsed.displayName
            tvMostUsedMeta.text = "Total listening: ${AudioLogDb.formatDuration(mostUsed.totalDurationMs)}"
        }

        val overall = db.getOverallMetrics()
        tvTodayTotal.text = AudioLogDb.formatDuration(overall.todayDurationMs)
        tvTotalDrops.text = overall.totalDisconnects.toString()
        tvAvgVolume.text = "${overall.avgVolumePct}%"

        tvSignalSummary.text = SignalAnalyzer.formatSignalLabel(overall.lastRssiDbm)
        pbSignalBar.progress = overall.lastSignalScorePct ?: 0
        tvSignalTrend.text = if (overall.lastRssiDbm != null) {
            "Trend: ${overall.lastProximityTrend}"
        } else {
            getString(R.string.signal_not_available)
        }
        tvDropSummary.text =
            "Weak before drop: ${overall.weakSignalDrops} · Sudden disconnect: ${overall.abruptDrops}"

        val running = AudioForegroundService.isRunning
        tvServiceState.text = if (running) "Monitor is running" else "Monitor is stopped"
        btnToggleService.text = if (running) {
            getString(R.string.btn_stop_monitor)
        } else {
            getString(R.string.btn_start_monitor)
        }

        tvPermOverlayStatus.text = if (overlayOk) "Allowed" else "Not allowed yet"
        tvPermOverlayStatus.setTextColor(
            ContextCompat.getColor(this, if (overlayOk) R.color.status_ok else R.color.status_missing)
        )
        tvPermBluetoothStatus.text = if (btOk) "Allowed" else "Not allowed yet"
        tvPermBluetoothStatus.setTextColor(
            ContextCompat.getColor(this, if (btOk) R.color.status_ok else R.color.status_missing)
        )
        tvPermNotifStatus.text = if (notifOk) "Allowed" else "Optional — tap below to allow"
        tvPermNotifStatus.setTextColor(
            ContextCompat.getColor(this, if (notifOk) R.color.status_ok else R.color.status_warn)
        )

        renderDevices()
        renderLogs(overall.highVolumeSessionCount, overall.unknownSessionCount)
    }

    private fun renderDevices() {
        containerDevices.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val devices = db.getKnownDevices()
        val activeKey = AudioForegroundService.activeDeviceKey

        for (device in devices) {
            val agg = db.getDeviceAggregate(device.deviceKey)
            val row = inflater.inflate(R.layout.item_device_row, containerDevices, false)
            val iv = row.findViewById<ImageView>(R.id.ivDeviceCutout)
            val tvTitle = row.findViewById<TextView>(R.id.tvDeviceTitle)
            val tvStatus = row.findViewById<TextView>(R.id.tvDeviceStatus)
            val tvUsage = row.findViewById<TextView>(R.id.tvDeviceUsage)
            val btnTest = row.findViewById<Button>(R.id.btnDeviceTestOverlay)
            val btnEdit = row.findViewById<Button>(R.id.btnDeviceEdit)

            bindDeviceIcon(iv, device)
            tvTitle.text = device.displayName

            val connLabel = if (activeKey == device.deviceKey) "Connected" else "Standby"
            val detailLine = if (device.connectionType == AudioLogDb.CONN_BLUETOOTH) {
                val batteryText = device.lastBatteryPct?.let { "Battery: $it%" }
                    ?: getString(R.string.battery_not_available)
                val macNote = if (device.macAddress.isNotEmpty()) " · Linked" else ""
                "$batteryText$macNote"
            } else {
                if (device.lastHasMic) "Wired · Mic ready" else "Wired headset"
            }
            tvStatus.text = "$connLabel · $detailLine"

            val usageBase =
                "Today ${AudioLogDb.formatDuration(agg.todayDurationMs)} · Total ${AudioLogDb.formatDuration(agg.totalDurationMs)} · ${agg.totalDisconnects} drops"
            tvUsage.text = if (device.connectionType == AudioLogDb.CONN_BLUETOOTH) {
                val sigText = SignalAnalyzer.formatSignalWithTrend(agg.lastRssiDbm, agg.lastProximityTrend)
                val dropText = if (agg.weakDrops > 0 || agg.abruptDrops > 0) {
                    "\nWeak before drop: ${agg.weakDrops} · Sudden disconnect: ${agg.abruptDrops}"
                } else ""
                "$usageBase\n$sigText$dropText"
            } else {
                "$usageBase\n${getString(R.string.wired_no_rf)}"
            }

            btnTest.setOnClickListener { dispatchTestOverlay(device.deviceKey) }
            btnEdit.setOnClickListener { showEditDialog(device) }
            containerDevices.addView(row)
        }
    }

    private fun renderLogs(highVolCount: Int, unknownCount: Int) {
        containerLogs.removeAllViews()
        tvEarSafetySummary.text =
            "High-volume sessions (>=${AudioLogDb.HIGH_VOLUME_THRESHOLD_PCT}%): $highVolCount · Unknown alerts: $unknownCount"

        val logs = db.getRecentLogs(40)
        if (logs.isEmpty()) {
            val empty = TextView(this).apply {
                text = getString(R.string.no_logs_yet)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                textSize = 13f
                setPadding(0, 16, 0, 16)
            }
            containerLogs.addView(empty)
            return
        }

        val inflater = LayoutInflater.from(this)
        logs.forEachIndexed { idx, log ->
            val row = inflater.inflate(R.layout.item_log_row, containerLogs, false)
            val tvDevice = row.findViewById<TextView>(R.id.tvLogDevice)
            val tvDetail = row.findViewById<TextView>(R.id.tvLogDetail)
            val tvDur = row.findViewById<TextView>(R.id.tvLogDuration)
            val divider = row.findViewById<View>(R.id.dividerLog)

            tvDevice.text = if (!log.isKnown || log.deviceKey == AudioLogDb.KEY_UNKNOWN) {
                "Unknown Device · ${log.deviceName}"
            } else {
                log.deviceName
            }
            val startStr = AudioLogDb.formatTimestamp(log.startMs)
            val endStr = log.endMs?.let { AudioLogDb.formatTimestamp(it) } ?: "Active"
            val warn = if (log.maxVolumePct >= AudioLogDb.HIGH_VOLUME_THRESHOLD_PCT) " · High volume" else ""
            val bat = if (log.connectionType == AudioLogDb.CONN_BLUETOOTH) {
                log.batteryPct?.let { " · Battery: $it%" } ?: " · Battery not available"
            } else ""

            val signalLine = if (log.connectionType == AudioLogDb.CONN_BLUETOOTH) {
                val range = if (log.minRssiDbm != null && log.avgRssiDbm != null && log.maxRssiDbm != null) {
                    "Peak ${log.maxRssiDbm} / Avg ${log.avgRssiDbm} / Low ${log.minRssiDbm} dBm · ${log.proximityTrend}"
                } else {
                    getString(R.string.signal_not_available)
                }
                val dropReason = if (log.endMs != null) {
                    " · ${SignalAnalyzer.formatDropReasonLabel(log.disconnectReasonProxy)}"
                } else ""
                "\n$range$dropReason"
            } else {
                "\n${getString(R.string.wired_no_rf)}"
            }

            tvDetail.text =
                "$startStr → $endStr\nAvg ${log.avgVolumePct}% / Max ${log.maxVolumePct}%$warn$bat · Disconnects: ${log.disconnectCount}$signalLine"
            tvDur.text = AudioLogDb.formatDuration(log.durationMs)
            if (idx == logs.lastIndex) divider.visibility = View.GONE
            containerLogs.addView(row)
        }
    }

    private fun showEditDialog(device: DeviceConfig) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_edit_device, null, false)
        val etName = view.findViewById<EditText>(R.id.etEditName)
        val etMac = view.findViewById<EditText>(R.id.etEditMac)
        etName.setText(device.displayName)
        etMac.setText(device.macAddress)

        AlertDialog.Builder(this)
            .setTitle("Edit ${device.displayName}")
            .setView(view)
            .setPositiveButton("Save") { _, _ ->
                val newName = etName.text.toString().trim().ifEmpty { device.displayName }
                val newMac = etMac.text.toString().trim()
                db.updateDeviceMapping(device.deviceKey, newName, newMac)
                refreshAll()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun bindDeviceIcon(view: ImageView, device: DeviceConfig) {
        if (device.drawableFileName.endsWith(".xml", ignoreCase = true)) {
            view.setImageResource(device.drawableResId)
            return
        }
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(resources, device.drawableResId, bounds)
            var sample = 1
            while (bounds.outHeight / sample > 180 || bounds.outWidth / sample > 180) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeResource(resources, device.drawableResId, opts)
            if (bmp != null) view.setImageBitmap(bmp) else view.setImageResource(device.drawableResId)
        } catch (_: Exception) {
            view.setImageResource(device.drawableResId)
        }
    }

    private fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    private fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    companion object {
        private const val TAB_OVERVIEW = 0
        private const val TAB_DEVICES = 1
        private const val TAB_LOGS = 2
        private const val TAB_PERMISSIONS = 3
    }
}
