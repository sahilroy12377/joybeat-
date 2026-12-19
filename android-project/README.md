# Joybeat — Native Android App (Kotlin + XML Views)

Lightweight, 100% offline Native Android project named **Joybeat** (`com.joybeat.app`), tuned for **2GB RAM devices** (`minSdk 26`, `targetSdk 35`). No Jetpack Compose, no cloud APIs, no 3D/GLB libraries, no heavy third-party SDKs, and zero fake data.

## Device Artwork (`app/src/main/res/drawable/`)
| Device | Resource | File |
| --- | --- | --- |
| Zebronics Zeb-Thunder | `R.drawable.ic_device_zeb_thunder` | `app/src/main/res/drawable/ic_device_zeb_thunder.png` (512×512 RGBA transparent PNG) |
| OnePlus Nord Buds 3r | `R.drawable.ic_device_nord_buds` | `app/src/main/res/drawable/ic_device_nord_buds.png` (512×512 RGBA transparent PNG) |
| Makpower Earphone (Wired) | `R.drawable.ic_device_makpower_premium` | `app/src/main/res/drawable/ic_device_makpower_premium.xml` (clean vector icon) |
| Unknown Bluetooth Device | `R.drawable.ic_device_unknown_animated` | `app/src/main/res/drawable/ic_device_unknown_animated.xml` (animated alert ring vector) |

A fallback `ic_device_makpower.png` cutout and `tools/remove_bg.py` are also included if you want to convert and swap in your own product photos.

```bash
pip install pillow
python3 tools/remove_bg.py input.jpg app/src/main/res/drawable/ic_device_makpower.png --tolerance 18 --size 512
python3 tools/remove_bg.py app/src/main/res/drawable/ic_device_zeb_thunder.png --verify-only
```

## Key Features
- **100% Automatic Session Lifecycle**: Opens a real SQLite session automatically on Bluetooth connect (`ACTION_ACL_CONNECTED`) or wired headset plug (`ACTION_HEADSET_PLUG` state=1), and closes it automatically on disconnect/unplug with `duration_ms = max(0, end_ms - start_ms)`. Safely finalizes orphaned open sessions on startup with zero fabricated duration.
- **Name-First + MAC Fallback (with Auto-Bind)**: Matches Bluetooth events case-insensitively by name/alias first (`zeb-thunder` / `zebronics`, `buds 3 pro` / `nord buds 3r` / `oneplus`), then falls back to the stored MAC address so renaming in phone settings never breaks recognition. Auto-binds MAC in the persistent `devices` table so recognition survives the 48-hour log purge.
- **Unknown Device Overlay**: Unrecognized devices trigger the pure white half-screen overlay with `unknown_alert_pop.xml`, animated pulse rings, badge `Unknown Device`, and message `Srikn, this is not your device`, logged under `is_known = 0` (`device_key = "unknown"`) without affecting `Most used device`.
- **Real-First Battery**: Reads single overall battery % only when exposed by Android (`Battery: XX%`); otherwise displays `Battery not available` (never fabricates L/R/case splits or `0%`).
- **Signal Strength, Proximity Trend & Drop Diagnostics (`SignalAnalyzer.kt`)**: Lightly samples real Bluetooth RSSI every 8 seconds while connected and screen is on (skips wired Makpower with `Wired connection (no RF signal)`). Computes `Strong` (`>= -65 dBm`), `Fair` (`-66 to -77 dBm`), `Weak` (`<= -78 dBm`), `0–100%` score (`-100` to `-40 dBm`), proximity trend (`Getting closer`, `Moving away`, `Steady` — never meters/feet), peak/avg/low RSSI, and disconnect reason proxy (`Weak before drop` vs `Sudden disconnect`).
- **48-Hour Rolling Data Retention**: Purges only completed sessions older than 48 hours (`end_ms IS NOT NULL AND end_ms < now - 48h`) on service/app startup and after every session close. Active sessions and saved MAC bindings are never purged.

## Build Order & Key Files
1. **Project & Manifest**: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `app/build.gradle.kts`, `app/proguard-rules.pro`, `AndroidManifest.xml`
2. **MainActivity & Top Navigation**: `MainActivity.kt`, `activity_main.xml` (`Overview`, `Devices`, `Logs`, `Permissions`, signal bar, trend, drop summary, `Showing last 48 hours`)
3. **System-Wide Overlay**: `OverlayController.kt`, `view_device_overlay.xml`, `res/anim/overlay_pop_in.xml`, `res/anim/overlay_float.xml`, `res/anim/unknown_alert_pop.xml`, `ic_device_makpower_premium.xml`, `ic_device_unknown_animated.xml`, `bg_signal_bar.xml`
4. **Detection & Local SQLite Analytics**: `DeviceEventReceiver.kt`, `AudioForegroundService.kt`, `SignalAnalyzer.kt`, `AudioLogDb.kt` (DB v3)
5. **Cutout Script & Documentation**: `tools/remove_bg.py`, `README.md`
