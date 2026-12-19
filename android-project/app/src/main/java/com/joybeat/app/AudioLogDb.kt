package com.joybeat.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DeviceConfig(
    val deviceKey: String,
    val displayName: String,
    val macAddress: String,
    val connectionType: String,
    val drawableResId: Int,
    val drawableFileName: String,
    val lastBatteryPct: Int? = null,
    val lastHasMic: Boolean = false
)

data class DeviceMatchResult(
    val device: DeviceConfig,
    val isUnknown: Boolean,
    val autoBoundMac: Boolean
)

data class SessionLog(
    val id: Long,
    val deviceKey: String,
    val deviceName: String,
    val deviceMac: String,
    val connectionType: String,
    val isKnown: Boolean,
    val startMs: Long,
    val endMs: Long?,
    val durationMs: Long,
    val disconnectCount: Int,
    val avgVolumePct: Int,
    val maxVolumePct: Int,
    val batteryPct: Int?,
    val hasMic: Boolean,
    val minRssiDbm: Int?,
    val avgRssiDbm: Int?,
    val maxRssiDbm: Int?,
    val lastRssiDbm: Int?,
    val weakSignalEvents: Int,
    val proximityTrend: String,
    val disconnectReasonProxy: String
)

data class MostUsedSummary(
    val deviceKey: String,
    val displayName: String,
    val totalDurationMs: Long
)

data class DeviceAggregate(
    val deviceKey: String,
    val todayDurationMs: Long,
    val totalDurationMs: Long,
    val avgVolumePct: Int,
    val maxVolumePct: Int,
    val totalDisconnects: Int,
    val lastRssiDbm: Int?,
    val avgRssiDbm: Int?,
    val lastProximityTrend: String,
    val weakDrops: Int,
    val abruptDrops: Int,
    val sessionCount: Int
)

data class OverallMetrics(
    val todayDurationMs: Long,
    val totalDisconnects: Int,
    val avgVolumePct: Int,
    val highVolumeSessionCount: Int,
    val lastRssiDbm: Int?,
    val lastSignalScorePct: Int?,
    val lastProximityTrend: String,
    val weakSignalDrops: Int,
    val abruptDrops: Int,
    val unknownSessionCount: Int
)

/**
 * Local SQLite storage persisting ONLY real hardware events.
 * Features:
 * - Separate `devices` table so MAC auto-bindings survive 48h log cleanup.
 * - Rolling 48-hour purge strictly for completed sessions (end_ms IS NOT NULL).
 * - Safe orphan-session finalization without fabricating fake durations.
 * - Known-only SUM(duration_ms) ranking for Most Used Device.
 */
class AudioLogDb(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_DEVICES (
                device_key TEXT PRIMARY KEY,
                display_name TEXT NOT NULL,
                mac_address TEXT NOT NULL DEFAULT '',
                connection_type TEXT NOT NULL,
                drawable_file TEXT NOT NULL,
                last_battery_pct INTEGER,
                last_has_mic INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE $TABLE_SESSIONS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                device_key TEXT NOT NULL,
                device_name TEXT NOT NULL,
                device_mac TEXT NOT NULL DEFAULT '',
                connection_type TEXT NOT NULL,
                is_known INTEGER NOT NULL DEFAULT 1,
                start_ms INTEGER NOT NULL,
                end_ms INTEGER,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                disconnect_count INTEGER NOT NULL DEFAULT 0,
                avg_volume_pct INTEGER NOT NULL DEFAULT 0,
                max_volume_pct INTEGER NOT NULL DEFAULT 0,
                volume_sum INTEGER NOT NULL DEFAULT 0,
                volume_samples INTEGER NOT NULL DEFAULT 0,
                battery_pct INTEGER,
                has_mic INTEGER NOT NULL DEFAULT 0,
                min_rssi_dbm INTEGER,
                avg_rssi_dbm INTEGER,
                max_rssi_dbm INTEGER,
                last_rssi_dbm INTEGER,
                rssi_sum INTEGER NOT NULL DEFAULT 0,
                rssi_samples INTEGER NOT NULL DEFAULT 0,
                weak_signal_events INTEGER NOT NULL DEFAULT 0,
                proximity_trend TEXT NOT NULL DEFAULT '${SignalAnalyzer.TREND_UNAVAILABLE}',
                disconnect_reason_proxy TEXT NOT NULL DEFAULT '${SignalAnalyzer.REASON_UNKNOWN}',
                day_key TEXT NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL("CREATE INDEX idx_sessions_device_day ON $TABLE_SESSIONS(device_key, day_key)")
        db.execSQL("CREATE INDEX idx_sessions_end_ms ON $TABLE_SESSIONS(end_ms)")
        seedKnownDevices(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 3) {
            try {
                db.execSQL("ALTER TABLE $TABLE_SESSIONS ADD COLUMN is_known INTEGER NOT NULL DEFAULT 1")
            } catch (_: Exception) { }
            try {
                db.execSQL(
                    "ALTER TABLE $TABLE_SESSIONS ADD COLUMN proximity_trend TEXT NOT NULL DEFAULT '${SignalAnalyzer.TREND_UNAVAILABLE}'"
                )
            } catch (_: Exception) { }
            try {
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_sessions_end_ms ON $TABLE_SESSIONS(end_ms)")
            } catch (_: Exception) { }
            val cv = ContentValues().apply { put("drawable_file", "ic_device_makpower_premium.xml") }
            db.update(TABLE_DEVICES, cv, "device_key = ?", arrayOf(KEY_MAKPOWER))
        }
        seedKnownDevices(db)
    }

    private fun seedKnownDevices(db: SQLiteDatabase) {
        val entries = listOf(
            arrayOf(KEY_ZEB_THUNDER, "Zebronics Zeb-Thunder", CONN_BLUETOOTH, "ic_device_zeb_thunder.png"),
            arrayOf(KEY_NORD_BUDS, "OnePlus Nord Buds 3r", CONN_BLUETOOTH, "ic_device_nord_buds.png"),
            arrayOf(KEY_MAKPOWER, "Makpower Earphone", CONN_WIRED, "ic_device_makpower_premium.xml")
        )
        for (e in entries) {
            val cv = ContentValues().apply {
                put("device_key", e[0])
                put("display_name", e[1])
                put("mac_address", "")
                put("connection_type", e[2])
                put("drawable_file", e[3])
                putNull("last_battery_pct")
                put("last_has_mic", 0)
            }
            db.insertWithOnConflict(TABLE_DEVICES, null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    /**
     * Rolling 48-hour retention: deletes ONLY completed sessions older than now - 48h.
     * Never deletes active/open sessions and never clears saved device MAC bindings.
     */
    fun purgeExpiredSessions(nowMs: Long = System.currentTimeMillis()): Int {
        val cutoffMs = nowMs - RETENTION_WINDOW_MS
        return writableDatabase.delete(
            TABLE_SESSIONS,
            "end_ms IS NOT NULL AND end_ms < ?",
            arrayOf(cutoffMs.toString())
        )
    }

    /**
     * Safely closes orphaned open sessions left behind by an unexpected reboot or process kill.
     * Sets duration_ms = 0 and end_ms = start_ms so zero fake listening time is fabricated.
     */
    fun finalizeOrphanedSessions(excludeDeviceKey: String? = null): Int {
        val db = writableDatabase
        val query = if (excludeDeviceKey != null) {
            "SELECT id, start_ms FROM $TABLE_SESSIONS WHERE end_ms IS NULL AND device_key != ?"
        } else {
            "SELECT id, start_ms FROM $TABLE_SESSIONS WHERE end_ms IS NULL"
        }
        val args = if (excludeDeviceKey != null) arrayOf(excludeDeviceKey) else null
        var closedCount = 0

        db.rawQuery(query, args).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val startMs = c.getLong(1)
                val cv = ContentValues().apply {
                    put("end_ms", startMs)
                    put("duration_ms", 0L)
                    put("disconnect_count", 0)
                    put("disconnect_reason_proxy", SignalAnalyzer.REASON_INTERRUPTED)
                }
                closedCount += db.update(TABLE_SESSIONS, cv, "id = ?", arrayOf(id.toString()))
            }
        }
        return closedCount
    }

    fun getKnownDevices(): List<DeviceConfig> {
        val result = mutableListOf<DeviceConfig>()
        readableDatabase.rawQuery(
            """
            SELECT device_key, display_name, mac_address,
                   connection_type, drawable_file, last_battery_pct, last_has_mic
            FROM $TABLE_DEVICES
            ORDER BY rowid ASC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0)
                val battery = if (c.isNull(5)) null else c.getInt(5).takeIf { it in 0..100 }
                result.add(
                    DeviceConfig(
                        deviceKey = key,
                        displayName = c.getString(1),
                        macAddress = c.getString(2),
                        connectionType = c.getString(3),
                        drawableResId = drawableForKey(key),
                        drawableFileName = c.getString(4),
                        lastBatteryPct = battery,
                        lastHasMic = c.getInt(6) == 1
                    )
                )
            }
        }
        return result
    }

    fun getDeviceByKey(deviceKey: String): DeviceConfig? {
        return getKnownDevices().firstOrNull { it.deviceKey == deviceKey }
    }

    /**
     * Exact match priority order:
     * 1) Case-insensitive Bluetooth name/alias match
     * 2) Stored Bluetooth MAC address fallback
     * 3) Otherwise returns Unknown Device (never falsely mapped to a known device)
     *
     * Auto-bind: When matched by name and stored MAC is empty, persists MAC in `devices`
     * table (separate from the rolling 48h session table so recognition never resets).
     */
    fun matchBluetoothDevice(
        deviceName: String?,
        macAddress: String?,
        autoBindMac: Boolean = true
    ): DeviceMatchResult {
        val knownBt = getKnownDevices().filter { it.connectionType == CONN_BLUETOOTH }
        val rawName = deviceName?.trim().orEmpty()
        val normalizedName = rawName.lowercase(Locale.US)
        val normalizedMac = macAddress?.trim()?.uppercase(Locale.US).orEmpty()

        // Priority 1: Case-insensitive name/alias match
        var matched: DeviceConfig? = null
        if (normalizedName.isNotEmpty()) {
            matched = when {
                normalizedName.contains("zeb-thunder") ||
                    normalizedName.contains("zebronics") ||
                    normalizedName.contains("thunder") ->
                    knownBt.firstOrNull { it.deviceKey == KEY_ZEB_THUNDER }

                normalizedName.contains("buds 3 pro") ||
                    normalizedName.contains("nord buds 3r") ||
                    normalizedName.contains("nord buds") ||
                    normalizedName.contains("oneplus") ->
                    knownBt.firstOrNull { it.deviceKey == KEY_NORD_BUDS }

                else ->
                    knownBt.firstOrNull { normalizedName.contains(it.displayName.lowercase(Locale.US)) }
            }
        }

        // Auto-bind MAC if matched by name and no MAC is saved yet
        var didAutoBind = false
        if (matched != null && autoBindMac && matched.macAddress.isEmpty() && normalizedMac.isNotEmpty()) {
            val cv = ContentValues().apply { put("mac_address", normalizedMac) }
            writableDatabase.update(TABLE_DEVICES, cv, "device_key = ?", arrayOf(matched.deviceKey))
            matched = matched.copy(macAddress = normalizedMac)
            didAutoBind = true
        }

        // Priority 2: Saved MAC fallback (survives renaming in Android Bluetooth settings)
        if (matched == null && normalizedMac.isNotEmpty()) {
            matched = knownBt.firstOrNull {
                it.macAddress.isNotEmpty() && it.macAddress.uppercase(Locale.US) == normalizedMac
            }
        }

        if (matched != null) {
            return DeviceMatchResult(device = matched, isUnknown = false, autoBoundMac = didAutoBind)
        }

        // Priority 3: Unknown Device (preserve real exposed BT name without inventing fake ones)
        val unknownConfig = DeviceConfig(
            deviceKey = KEY_UNKNOWN,
            displayName = rawName.ifEmpty { "Unknown Bluetooth device" },
            macAddress = normalizedMac,
            connectionType = CONN_BLUETOOTH,
            drawableResId = R.drawable.ic_device_unknown_animated,
            drawableFileName = "ic_device_unknown_animated.xml",
            lastBatteryPct = null,
            lastHasMic = false
        )
        return DeviceMatchResult(device = unknownConfig, isUnknown = true, autoBoundMac = false)
    }

    fun updateDeviceMapping(deviceKey: String, newName: String, newMac: String) {
        val cv = ContentValues().apply {
            put("display_name", newName.trim())
            put("mac_address", newMac.trim().uppercase(Locale.US))
        }
        writableDatabase.update(TABLE_DEVICES, cv, "device_key = ?", arrayOf(deviceKey))
    }

    fun updateBattery(deviceKey: String, batteryPct: Int?) {
        if (deviceKey == KEY_UNKNOWN) return
        val cv = ContentValues().apply {
            if (batteryPct != null && batteryPct in 0..100) {
                put("last_battery_pct", batteryPct)
            } else {
                putNull("last_battery_pct")
            }
        }
        writableDatabase.update(TABLE_DEVICES, cv, "device_key = ?", arrayOf(deviceKey))
    }

    fun startRealSession(
        deviceKey: String,
        deviceName: String,
        deviceMac: String,
        connectionType: String,
        isKnown: Boolean,
        initialVolumePct: Int,
        batteryPct: Int?,
        hasMic: Boolean,
        initialRssiDbm: Int?
    ): Long {
        val nowMs = System.currentTimeMillis()
        closeOpenSessions(deviceKey, deviceMac, nowMs, null)

        val weakEvent = if (initialRssiDbm != null && initialRssiDbm <= SignalAnalyzer.WEAK_MAX_DBM) 1 else 0
        val initTrend = if (initialRssiDbm != null) {
            SignalAnalyzer.TREND_STEADY
        } else {
            SignalAnalyzer.TREND_UNAVAILABLE
        }

        val cv = ContentValues().apply {
            put("device_key", deviceKey)
            put("device_name", deviceName)
            put("device_mac", deviceMac.uppercase(Locale.US))
            put("connection_type", connectionType)
            put("is_known", if (isKnown) 1 else 0)
            put("start_ms", nowMs)
            putNull("end_ms")
            put("duration_ms", 0L)
            put("disconnect_count", 0)
            put("avg_volume_pct", initialVolumePct)
            put("max_volume_pct", initialVolumePct)
            put("volume_sum", initialVolumePct.toLong())
            put("volume_samples", 1L)
            if (batteryPct != null && batteryPct in 0..100) {
                put("battery_pct", batteryPct)
            } else {
                putNull("battery_pct")
            }
            put("has_mic", if (hasMic) 1 else 0)
            if (initialRssiDbm != null) {
                put("min_rssi_dbm", initialRssiDbm)
                put("avg_rssi_dbm", initialRssiDbm)
                put("max_rssi_dbm", initialRssiDbm)
                put("last_rssi_dbm", initialRssiDbm)
                put("rssi_sum", initialRssiDbm.toLong())
                put("rssi_samples", 1L)
            } else {
                putNull("min_rssi_dbm")
                putNull("avg_rssi_dbm")
                putNull("max_rssi_dbm")
                putNull("last_rssi_dbm")
                put("rssi_sum", 0L)
                put("rssi_samples", 0L)
            }
            put("weak_signal_events", weakEvent)
            put("proximity_trend", initTrend)
            put("disconnect_reason_proxy", SignalAnalyzer.REASON_UNKNOWN)
            put("day_key", dayKeyFor(nowMs))
        }

        if (isKnown && deviceKey != KEY_UNKNOWN) {
            val devCv = ContentValues().apply {
                if (batteryPct != null && batteryPct in 0..100) {
                    put("last_battery_pct", batteryPct)
                } else {
                    putNull("last_battery_pct")
                }
                put("last_has_mic", if (hasMic) 1 else 0)
            }
            writableDatabase.update(TABLE_DEVICES, devCv, "device_key = ?", arrayOf(deviceKey))
        }

        return writableDatabase.insert(TABLE_SESSIONS, null, cv)
    }

    fun recordVolumeSnapshot(deviceKey: String, volumePct: Int) {
        val db = writableDatabase
        db.rawQuery(
            """
            SELECT id, volume_sum, volume_samples, max_volume_pct
            FROM $TABLE_SESSIONS
            WHERE device_key = ? AND end_ms IS NULL
            ORDER BY id DESC LIMIT 1
            """.trimIndent(),
            arrayOf(deviceKey)
        ).use { c ->
            if (c.moveToFirst()) {
                val id = c.getLong(0)
                val newSum = c.getLong(1) + volumePct
                val newSamples = c.getLong(2) + 1L
                val newAvg = (newSum / newSamples).toInt()
                val newMax = maxOf(c.getInt(3), volumePct)
                val cv = ContentValues().apply {
                    put("volume_sum", newSum)
                    put("volume_samples", newSamples)
                    put("avg_volume_pct", newAvg)
                    put("max_volume_pct", newMax)
                }
                db.update(TABLE_SESSIONS, cv, "id = ?", arrayOf(id.toString()))
            }
        }
    }

    fun recordRssiSample(deviceKey: String, rssiDbm: Int, proximityTrend: String) {
        val db = writableDatabase
        db.rawQuery(
            """
            SELECT id, min_rssi_dbm, max_rssi_dbm, rssi_sum, rssi_samples, weak_signal_events
            FROM $TABLE_SESSIONS
            WHERE device_key = ? AND end_ms IS NULL
            ORDER BY id DESC LIMIT 1
            """.trimIndent(),
            arrayOf(deviceKey)
        ).use { c ->
            if (c.moveToFirst()) {
                val id = c.getLong(0)
                val prevSamples = c.getLong(4)
                val prevMin = if (c.isNull(1) || prevSamples == 0L) rssiDbm else c.getInt(1)
                val prevMax = if (c.isNull(2) || prevSamples == 0L) rssiDbm else c.getInt(2)
                val newSum = c.getLong(3) + rssiDbm
                val newSamples = prevSamples + 1L
                val newAvg = (newSum / newSamples).toInt()
                val newWeak = c.getInt(5) + if (rssiDbm <= SignalAnalyzer.WEAK_MAX_DBM) 1 else 0

                val cv = ContentValues().apply {
                    put("min_rssi_dbm", minOf(prevMin, rssiDbm))
                    put("avg_rssi_dbm", newAvg)
                    put("max_rssi_dbm", maxOf(prevMax, rssiDbm))
                    put("last_rssi_dbm", rssiDbm)
                    put("rssi_sum", newSum)
                    put("rssi_samples", newSamples)
                    put("weak_signal_events", newWeak)
                    put("proximity_trend", proximityTrend)
                }
                db.update(TABLE_SESSIONS, cv, "id = ?", arrayOf(id.toString()))
            }
        }
    }

    fun endRealSession(deviceKey: String, deviceMac: String, finalRssiDbm: Int?): SessionLog? {
        val nowMs = System.currentTimeMillis()
        closeOpenSessions(deviceKey, deviceMac, nowMs, finalRssiDbm)
        val latest = getRecentLogs(10).firstOrNull {
            it.deviceKey == deviceKey &&
                (deviceMac.isEmpty() || it.deviceMac.equals(deviceMac, ignoreCase = true))
        }
        purgeExpiredSessions(nowMs)
        return latest
    }

    private fun closeOpenSessions(
        deviceKey: String,
        deviceMac: String,
        nowMs: Long,
        finalRssiDbm: Int?
    ) {
        val db = writableDatabase
        val normalizedMac = deviceMac.uppercase(Locale.US)
        val query = if (deviceKey == KEY_UNKNOWN && normalizedMac.isNotEmpty()) {
            "SELECT id, start_ms, last_rssi_dbm, weak_signal_events FROM $TABLE_SESSIONS WHERE device_key = ? AND device_mac = ? AND end_ms IS NULL"
        } else {
            "SELECT id, start_ms, last_rssi_dbm, weak_signal_events FROM $TABLE_SESSIONS WHERE device_key = ? AND end_ms IS NULL"
        }
        val args = if (deviceKey == KEY_UNKNOWN && normalizedMac.isNotEmpty()) {
            arrayOf(deviceKey, normalizedMac)
        } else {
            arrayOf(deviceKey)
        }

        db.rawQuery(query, args).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val startMs = c.getLong(1)
                val lastRssi = finalRssiDbm ?: if (c.isNull(2)) null else c.getInt(2)
                val weakEvents = c.getInt(3)
                val reason = SignalAnalyzer.classifyDisconnectReason(lastRssi, weakEvents)
                val durationMs = (nowMs - startMs).coerceAtLeast(0L)

                val cv = ContentValues().apply {
                    put("end_ms", nowMs)
                    put("duration_ms", durationMs)
                    put("disconnect_count", 1)
                    if (lastRssi != null) put("last_rssi_dbm", lastRssi)
                    put("disconnect_reason_proxy", reason)
                }
                db.update(TABLE_SESSIONS, cv, "id = ?", arrayOf(id.toString()))
            }
        }
    }

    fun getActiveSessionDurationMs(deviceKey: String): Long {
        val nowMs = System.currentTimeMillis()
        readableDatabase.rawQuery(
            "SELECT start_ms FROM $TABLE_SESSIONS WHERE device_key = ? AND end_ms IS NULL ORDER BY id DESC LIMIT 1",
            arrayOf(deviceKey)
        ).use { c ->
            if (c.moveToFirst()) return (nowMs - c.getLong(0)).coerceAtLeast(0L)
        }
        return 0L
    }

    /**
     * Exact SQLite SUM(duration_ms) ranking across the 3 known devices only
     * so unknown passersby never pollute Most Used Device.
     */
    fun getMostUsedDevice(): MostUsedSummary? {
        val nowMs = System.currentTimeMillis()
        val sql = """
            SELECT s.device_key,
                   COALESCE(d.display_name, s.device_name) AS dev_name,
                   SUM(CASE WHEN s.end_ms IS NULL THEN (? - s.start_ms) ELSE s.duration_ms END) AS total_ms
            FROM $TABLE_SESSIONS s
            LEFT JOIN $TABLE_DEVICES d ON d.device_key = s.device_key
            WHERE s.is_known = 1 AND s.device_key != ?
            GROUP BY s.device_key
            ORDER BY total_ms DESC
            LIMIT 1
        """.trimIndent()

        readableDatabase.rawQuery(sql, arrayOf(nowMs.toString(), KEY_UNKNOWN)).use { c ->
            if (c.moveToFirst()) {
                val totalMs = c.getLong(2)
                if (totalMs > 0L) {
                    return MostUsedSummary(
                        deviceKey = c.getString(0),
                        displayName = c.getString(1),
                        totalDurationMs = totalMs
                    )
                }
            }
        }
        return null
    }

    fun getDeviceAggregate(deviceKey: String): DeviceAggregate {
        val nowMs = System.currentTimeMillis()
        val today = dayKeyFor(nowMs)
        var todayMs = 0L
        var totalMs = 0L
        var volSum = 0L
        var volCount = 0L
        var maxVol = 0
        var disconnects = 0
        var lastRssi: Int? = null
        var lastTrend = SignalAnalyzer.TREND_UNAVAILABLE
        var rssiSum = 0L
        var rssiCount = 0L
        var weakDrops = 0
        var abruptDrops = 0
        var sessions = 0

        readableDatabase.rawQuery(
            """
            SELECT start_ms, end_ms, duration_ms, disconnect_count, avg_volume_pct, max_volume_pct,
                   last_rssi_dbm, avg_rssi_dbm, proximity_trend, disconnect_reason_proxy, day_key
            FROM $TABLE_SESSIONS
            WHERE device_key = ?
            ORDER BY start_ms DESC
            """.trimIndent(),
            arrayOf(deviceKey)
        ).use { c ->
            while (c.moveToNext()) {
                val startMs = c.getLong(0)
                val duration = if (c.isNull(1)) (nowMs - startMs).coerceAtLeast(0L) else c.getLong(2)
                totalMs += duration
                if (c.getString(10) == today) todayMs += duration
                disconnects += c.getInt(3)
                val avgV = c.getInt(4)
                val maxV = c.getInt(5)
                if (avgV > 0) {
                    volSum += avgV
                    volCount++
                }
                if (maxV > maxVol) maxVol = maxV
                if (lastRssi == null && !c.isNull(6)) {
                    lastRssi = c.getInt(6)
                    lastTrend = c.getString(8) ?: SignalAnalyzer.TREND_UNAVAILABLE
                }
                if (!c.isNull(7)) {
                    rssiSum += c.getInt(7)
                    rssiCount++
                }
                when (c.getString(9)) {
                    SignalAnalyzer.REASON_WEAK_DROP -> weakDrops++
                    SignalAnalyzer.REASON_ABRUPT_DROP -> abruptDrops++
                }
                sessions++
            }
        }

        return DeviceAggregate(
            deviceKey = deviceKey,
            todayDurationMs = todayMs,
            totalDurationMs = totalMs,
            avgVolumePct = if (volCount > 0) (volSum / volCount).toInt() else 0,
            maxVolumePct = maxVol,
            totalDisconnects = disconnects,
            lastRssiDbm = lastRssi,
            avgRssiDbm = if (rssiCount > 0) (rssiSum / rssiCount).toInt() else null,
            lastProximityTrend = lastTrend,
            weakDrops = weakDrops,
            abruptDrops = abruptDrops,
            sessionCount = sessions
        )
    }

    fun getOverallMetrics(): OverallMetrics {
        val nowMs = System.currentTimeMillis()
        val today = dayKeyFor(nowMs)
        var todayMs = 0L
        var disconnects = 0
        var volSum = 0L
        var volCount = 0L
        var highVolSessions = 0
        var lastRssi: Int? = null
        var lastTrend = SignalAnalyzer.TREND_UNAVAILABLE
        var weakDrops = 0
        var abruptDrops = 0
        var unknownCount = 0

        readableDatabase.rawQuery(
            """
            SELECT is_known, device_key, start_ms, end_ms, duration_ms, disconnect_count, avg_volume_pct,
                   max_volume_pct, last_rssi_dbm, proximity_trend, disconnect_reason_proxy, day_key
            FROM $TABLE_SESSIONS
            ORDER BY start_ms DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                val isKnown = c.getInt(0) == 1 && c.getString(1) != KEY_UNKNOWN
                if (!isKnown) {
                    unknownCount++
                    continue
                }
                val startMs = c.getLong(2)
                val duration = if (c.isNull(3)) (nowMs - startMs).coerceAtLeast(0L) else c.getLong(4)
                if (c.getString(11) == today) todayMs += duration
                disconnects += c.getInt(5)
                val avgV = c.getInt(6)
                if (avgV > 0) {
                    volSum += avgV
                    volCount++
                }
                if (c.getInt(7) >= HIGH_VOLUME_THRESHOLD_PCT) highVolSessions++
                if (lastRssi == null && !c.isNull(8)) {
                    lastRssi = c.getInt(8)
                    lastTrend = c.getString(9) ?: SignalAnalyzer.TREND_UNAVAILABLE
                }
                when (c.getString(10)) {
                    SignalAnalyzer.REASON_WEAK_DROP -> weakDrops++
                    SignalAnalyzer.REASON_ABRUPT_DROP -> abruptDrops++
                }
            }
        }

        return OverallMetrics(
            todayDurationMs = todayMs,
            totalDisconnects = disconnects,
            avgVolumePct = if (volCount > 0) (volSum / volCount).toInt() else 0,
            highVolumeSessionCount = highVolSessions,
            lastRssiDbm = lastRssi,
            lastSignalScorePct = lastRssi?.let { SignalAnalyzer.scoreFromRssi(it) },
            lastProximityTrend = lastTrend,
            weakSignalDrops = weakDrops,
            abruptDrops = abruptDrops,
            unknownSessionCount = unknownCount
        )
    }

    fun getRecentLogs(limit: Int = 40): List<SessionLog> {
        val nowMs = System.currentTimeMillis()
        val list = mutableListOf<SessionLog>()
        val sql = """
            SELECT s.id, s.device_key, COALESCE(d.display_name, s.device_name), s.device_mac,
                   s.connection_type, s.is_known, s.start_ms, s.end_ms, s.duration_ms, s.disconnect_count,
                   s.avg_volume_pct, s.max_volume_pct, s.battery_pct, s.has_mic,
                   s.min_rssi_dbm, s.avg_rssi_dbm, s.max_rssi_dbm, s.last_rssi_dbm,
                   s.weak_signal_events, s.proximity_trend, s.disconnect_reason_proxy
            FROM $TABLE_SESSIONS s
            LEFT JOIN $TABLE_DEVICES d ON d.device_key = s.device_key
            ORDER BY s.start_ms DESC
            LIMIT ?
        """.trimIndent()

        readableDatabase.rawQuery(sql, arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) {
                val startMs = c.getLong(6)
                val endMs = if (c.isNull(7)) null else c.getLong(7)
                val durationMs = if (endMs == null) (nowMs - startMs).coerceAtLeast(0L) else c.getLong(8)
                list.add(
                    SessionLog(
                        id = c.getLong(0),
                        deviceKey = c.getString(1),
                        deviceName = c.getString(2),
                        deviceMac = c.getString(3),
                        connectionType = c.getString(4),
                        isKnown = c.getInt(5) == 1,
                        startMs = startMs,
                        endMs = endMs,
                        durationMs = durationMs,
                        disconnectCount = c.getInt(9),
                        avgVolumePct = c.getInt(10),
                        maxVolumePct = c.getInt(11),
                        batteryPct = if (c.isNull(12)) null else c.getInt(12).takeIf { it in 0..100 },
                        hasMic = c.getInt(13) == 1,
                        minRssiDbm = if (c.isNull(14)) null else c.getInt(14),
                        avgRssiDbm = if (c.isNull(15)) null else c.getInt(15),
                        maxRssiDbm = if (c.isNull(16)) null else c.getInt(16),
                        lastRssiDbm = if (c.isNull(17)) null else c.getInt(17),
                        weakSignalEvents = c.getInt(18),
                        proximityTrend = c.getString(19) ?: SignalAnalyzer.TREND_UNAVAILABLE,
                        disconnectReasonProxy = c.getString(20) ?: SignalAnalyzer.REASON_UNKNOWN
                    )
                )
            }
        }
        return list
    }

    private fun dayKeyFor(timestampMs: Long): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestampMs))
    }

    companion object {
        const val DB_NAME = "joybeat_audio_logs.db"
        const val DB_VERSION = 3
        const val RETENTION_WINDOW_MS = 48L * 60L * 60L * 1000L

        const val TABLE_DEVICES = "devices"
        const val TABLE_SESSIONS = "audio_sessions"

        const val KEY_ZEB_THUNDER = "zeb_thunder"
        const val KEY_NORD_BUDS = "nord_buds_3r"
        const val KEY_MAKPOWER = "makpower"
        const val KEY_UNKNOWN = "unknown"

        const val CONN_BLUETOOTH = "BLUETOOTH"
        const val CONN_WIRED = "WIRED"

        const val HIGH_VOLUME_THRESHOLD_PCT = 75

        fun drawableForKey(deviceKey: String): Int {
            return when (deviceKey) {
                KEY_ZEB_THUNDER -> R.drawable.ic_device_zeb_thunder
                KEY_NORD_BUDS -> R.drawable.ic_device_nord_buds
                KEY_MAKPOWER -> R.drawable.ic_device_makpower_premium
                else -> R.drawable.ic_device_unknown_animated
            }
        }

        fun formatDuration(durationMs: Long): String {
            val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
            val h = totalSec / 3600L
            val m = (totalSec % 3600L) / 60L
            val s = totalSec % 60L
            return when {
                h > 0L -> String.format(Locale.US, "%dh %02dm", h, m)
                m > 0L -> String.format(Locale.US, "%dm %02ds", m, s)
                else -> "$s sec"
            }
        }

        fun formatTimestamp(ms: Long): String {
            return SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()).format(Date(ms))
        }
    }
}
