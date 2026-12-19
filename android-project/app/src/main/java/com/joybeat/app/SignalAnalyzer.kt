package com.joybeat.app

import android.bluetooth.BluetoothDevice
import android.content.Intent

enum class SignalBucket(val label: String) {
    STRONG("Strong"),
    FAIR("Fair"),
    WEAK("Weak"),
    UNKNOWN("Unavailable")
}

data class SignalSnapshot(
    val rssiDbm: Int,
    val scorePct: Int,
    val bucket: SignalBucket,
    val isWeak: Boolean
)

/**
 * Offline, zero-dependency Bluetooth signal strength, proximity trend,
 * and disconnect diagnostic helper tuned for 2GB RAM Android devices.
 * Never estimates distance (meters/feet) and never fabricates unavailable RSSI.
 */
object SignalAnalyzer {

    const val STRONG_MIN_DBM = -65
    const val FAIR_MIN_DBM = -77
    const val WEAK_MAX_DBM = -78

    private const val SCORE_MIN_DBM = -100
    private const val SCORE_MAX_DBM = -40
    private const val TREND_DELTA_THRESHOLD_DBM = 3

    const val REASON_WEAK_DROP = "weak_signal_drop"
    const val REASON_ABRUPT_DROP = "abrupt_drop"
    const val REASON_INTERRUPTED = "interrupted_recovery"
    const val REASON_UNKNOWN = "unknown"

    const val TREND_CLOSER = "Getting closer"
    const val TREND_AWAY = "Moving away"
    const val TREND_STEADY = "Steady"
    const val TREND_UNAVAILABLE = "Signal data not available"

    const val WIRED_NO_RF_LABEL = "Wired connection (no RF signal)"

    fun scoreFromRssi(rssiDbm: Int): Int {
        val clamped = rssiDbm.coerceIn(SCORE_MIN_DBM, SCORE_MAX_DBM)
        return (((clamped - SCORE_MIN_DBM) * 100f) / (SCORE_MAX_DBM - SCORE_MIN_DBM)).toInt()
            .coerceIn(0, 100)
    }

    fun bucketFromRssi(rssiDbm: Int): SignalBucket {
        return when {
            rssiDbm >= STRONG_MIN_DBM -> SignalBucket.STRONG
            rssiDbm >= FAIR_MIN_DBM -> SignalBucket.FAIR
            else -> SignalBucket.WEAK
        }
    }

    fun analyze(rssiDbm: Int): SignalSnapshot {
        val bucket = bucketFromRssi(rssiDbm)
        return SignalSnapshot(
            rssiDbm = rssiDbm,
            scorePct = scoreFromRssi(rssiDbm),
            bucket = bucket,
            isWeak = rssiDbm <= WEAK_MAX_DBM
        )
    }

    /**
     * Computes proximity trend strictly from recent real RSSI samples.
     * Never calculates or implies meters/feet distance.
     */
    fun computeProximityTrend(recentSamples: List<Int>): String {
        if (recentSamples.isEmpty()) return TREND_UNAVAILABLE
        if (recentSamples.size == 1) return TREND_STEADY
        val latest = recentSamples.last()
        val earlier = recentSamples.dropLast(1)
        val earlierAvg = earlier.average()
        val delta = latest - earlierAvg
        return when {
            delta >= TREND_DELTA_THRESHOLD_DBM -> TREND_CLOSER
            delta <= -TREND_DELTA_THRESHOLD_DBM -> TREND_AWAY
            else -> TREND_STEADY
        }
    }

    fun classifyDisconnectReason(lastRssiDbm: Int?, weakSignalEvents: Int): String {
        if (lastRssiDbm == null) return REASON_UNKNOWN
        return if (lastRssiDbm <= WEAK_MAX_DBM || (weakSignalEvents > 0 && lastRssiDbm <= -72)) {
            REASON_WEAK_DROP
        } else {
            REASON_ABRUPT_DROP
        }
    }

    fun formatSignalLabel(rssiDbm: Int?): String {
        if (rssiDbm == null) return TREND_UNAVAILABLE
        val snap = analyze(rssiDbm)
        return "Signal: ${snap.bucket.label} (${snap.scorePct}%)"
    }

    fun formatSignalWithTrend(rssiDbm: Int?, trend: String?): String {
        if (rssiDbm == null) return TREND_UNAVAILABLE
        val base = formatSignalLabel(rssiDbm)
        val cleanTrend = trend?.takeIf { it.isNotBlank() && it != TREND_UNAVAILABLE }
        return if (cleanTrend != null) "$base · $cleanTrend" else base
    }

    fun formatDropReasonLabel(reason: String?): String {
        return when (reason) {
            REASON_WEAK_DROP -> "Weak before drop"
            REASON_ABRUPT_DROP -> "Sudden disconnect"
            REASON_INTERRUPTED -> "Ended on restart"
            else -> TREND_UNAVAILABLE
        }
    }

    /**
     * Safely checks for real RSSI in an incoming Intent or via lightweight reflection
     * without starting aggressive discovery scans. Returns null when unsupported.
     */
    fun readRssiFromIntent(intent: Intent?): Int? {
        if (intent == null || !intent.hasExtra(BluetoothDevice.EXTRA_RSSI)) return null
        val shortVal = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
        if (shortVal == Short.MIN_VALUE) return null
        val dbm = shortVal.toInt()
        return dbm.takeIf { it in -120..10 }
    }

    fun tryReadDeviceRssi(device: BluetoothDevice?): Int? {
        if (device == null) return null
        return try {
            val method = device.javaClass.getMethod("getRssi")
            val result = method.invoke(device) as? Number ?: return null
            val dbm = result.toInt()
            dbm.takeIf { it in -120..10 }
        } catch (_: Exception) {
            null
        }
    }
}
