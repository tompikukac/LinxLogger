# LinxLogger — Project Context for Claude Code

## Goal
Build an Android app that reads glucose data from a Linx CGM in **parallel** with the official Linx app, then sends the data to a custom server. The official app must remain completely unaffected.

## Stack
- Language: Kotlin
- UI: Jetpack Compose
- Min SDK: 26 (Android 8)
- Package: `com.example.linxlogger`

## BLE Research Findings (from nRF Connect investigation)
- **Parallel BLE connection confirmed** — both the Linx app and a second app can connect simultaneously on Android
- **Bonding required** — the CGM disconnects unknown clients immediately; it only accepts bonded devices
- **Bond is system-wide** — Android stores bond keys per-device, not per-app; our app inherits the existing bond the Linx app established automatically
- **Protocol: standard Bluetooth SIG CGM profile** (not proprietary)

### Key UUIDs
| Name | UUID |
|---|---|
| CGM Service | `0000181f-0000-1000-8000-00805f9b34fb` |
| CGM Measurement (NOTIFY) | `00002aa7-0000-1000-8000-00805f9b34fb` |
| CGM Feature | `00002aa8-0000-1000-8000-00805f9b34fb` |
| CGM Status | `00002aa9-0000-1000-8000-00805f9b34fb` |
| CGM Session Start Time | `00002aaa-0000-1000-8000-00805f9b34fb` |
| CGM Specific Ops Control Point (WRITE) | `00002aac-0000-1000-8000-00805f9b34fb` |
| Record Access Control Point (WRITE) | `00002a52-0000-1000-8000-00805f9b34fb` |
| CCCD Descriptor | `00002902-0000-1000-8000-00805f9b34fb` |

### BLE chip
Nordic Semiconductor (company ID `0x0059`) — BLE 4.1

### Notifications
- `0x2AA7` has NOTIFY property
- CCCD (`0x2902`) already shows "notification enabled" (set by the Linx app)
- Our app must do its own CCCD write independently to receive notifications

## Secrets handling
- Device MAC address lives in `local.properties` (git-ignored)
- Injected into code via `BuildConfig.LINX_DEVICE_MAC` (defined in `app/build.gradle.kts`)
- `local.properties.example` is committed as a template for teammates
- **Never hardcode the MAC in source files**

## Project Structure
```
LinxLogger/
├── local.properties.example       # committed template
├── local.properties               # git-ignored, contains real MAC
├── build.gradle.kts               # root, plugin declarations only
├── app/
│   ├── build.gradle.kts           # app config + BuildConfig injection
│   └── src/main/
│       ├── AndroidManifest.xml    # BLE permissions
│       └── java/com/example/linxlogger/
│           ├── MainActivity.kt    # permission handling, setContent
│           ├── MainViewModel.kt   # exposes BleManager flows
│           ├── ble/
│           │   ├── BleConstants.kt  # all UUIDs as constants
│           │   └── BleManager.kt    # GATT connection, notifications, state flows
│           └── ui/
│               └── MainScreen.kt  # Compose UI: status, raw hex log, event log
```

## Milestones

### ✅ M1 — Raw BLE Reader (current)
Hardcoded MAC + UUIDs, connect, subscribe to 0x2AA7 notifications, display raw hex bytes on screen. Foreground only.
**Done when:** Raw glucose notification bytes appear in the app while Linx app stays connected.

### M2 — Protocol Research & Decoding
Capture a full BLE session, decode the byte format of CGM Measurement notifications.
- Byte order, glucose value encoding (uint16? fixed-point?)
- Timestamp format
- Trend/direction encoding
- Any required handshake before notifications flow
**Risk:** CGM may require a "start session" write to CGM Specific Ops CP before sending data.

### M3 — Data Parsing & Display
Parse raw bytes into: glucose value, timestamp, trend arrow, units (mmol/L or mg/dL).
Compose UI: glucose reading card, trend indicator, reading history list.

### M4 — BLE Scanner + Device Persistence
Replace hardcoded MAC with BLE scan filtered by service UUID.
Device choice persisted to DataStore. Auto-reconnect on disconnect.

### M5 — Reliability & Reconnection
Exponential backoff reconnect, gap detection, BLE stack reset handling.
Distinguish temporary loss vs CGM session expiry.

### M6 — Background Foreground Service
Persistent notification showing latest reading + trend.
Survive backgrounding, screen lock. Boot restart.

### M7 — Power Optimization
Doze mode, manufacturer battery whitelist prompts (Xiaomi, Samsung, Huawei).
Wake lock strategy.

### M8 — Local Database (Room)
Persist all readings. Survive app crash and phone reboot.

### M9 — Data Sending Layer
Pluggable transport (HTTP/MQTT/WebSocket), retry queue, configurable endpoint, API key support.

### M10 — Data Integrity & Sync
Sequence numbers, server-side deduplication, sync status UI.

### Mβ — Settings & Observability
Units toggle (mmol/L ↔ mg/dL), alert thresholds, debug screen, CSV export.

## Current Status
M1 scaffold is complete and **compiles**. Not yet tested on a real device.
Next step: run on phone with Linx app active, tap Connect, verify notifications arrive.
