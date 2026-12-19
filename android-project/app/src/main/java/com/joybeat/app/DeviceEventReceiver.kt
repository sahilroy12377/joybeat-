package com.joybeat.app

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Listens strictly to real Bluetooth ACL and overall battery broadcasts
 * and forwards them to AudioForegroundService along with optional real RSSI.
 */
class DeviceEventReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (
            action != BluetoothDevice.ACTION_ACL_CONNECTED &&
            action != BluetoothDevice.ACTION_ACL_DISCONNECTED &&
            action != ACTION_BATTERY_LEVEL_CHANGED
        ) {
            return
        }

        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

        val hasBtPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val name = if (hasBtPerm) {
            try { device?.name } catch (_: SecurityException) { null }
        } else null

        val mac = if (hasBtPerm) {
            try { device?.address } catch (_: SecurityException) { null }
        } else null

        val battery = readRealBatteryPct(intent, device, hasBtPerm)
        val rssi = SignalAnalyzer.readRssiFromIntent(intent)
            ?: if (hasBtPerm) SignalAnalyzer.tryReadDeviceRssi(device) else null

        val svcIntent = Intent(context, AudioForegroundService::class.java).apply {
            this.action = when (action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> AudioForegroundService.ACTION_BT_CONNECTED
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> AudioForegroundService.ACTION_BT_DISCONNECTED
                else -> AudioForegroundService.ACTION_BT_BATTERY
            }
            putExtra(AudioForegroundService.EXTRA_BT_NAME, name)
            putExtra(AudioForegroundService.EXTRA_BT_MAC, mac)
            if (device != null) {
                putExtra(AudioForegroundService.EXTRA_BT_DEVICE, device)
            }
            if (battery != null) {
                putExtra(AudioForegroundService.EXTRA_BATTERY_PCT, battery)
            }
            if (rssi != null) {
                putExtra(AudioForegroundService.EXTRA_RSSI_DBM, rssi)
            }
        }
        AudioForegroundService.dispatch(context, svcIntent)
    }

    private fun readRealBatteryPct(
        intent: Intent,
        device: BluetoothDevice?,
        hasBtPerm: Boolean
    ): Int? {
        val fromExtra = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
        if (fromExtra in 0..100) return fromExtra
        if (!hasBtPerm || device == null) return null
        return try {
            val method = device.javaClass.getMethod("getBatteryLevel")
            (method.invoke(device) as? Int)?.takeIf { it in 0..100 }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
    }
}
