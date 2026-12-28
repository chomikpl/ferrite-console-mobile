# RT-950 Pro Programmer

Native Android companion app for programming and monitoring **Radtel RT-950 Pro** radios running [Ferrite firmware](https://github.com/FerriteFW/ferrite), communicating over **Ferrite Link Protocol v1** via Bluetooth LE GATT (`FFE0` / `FFE1`).

## Features

- **Channels (`1..1,000` hard limit):** Read/write with transactional `BEGIN → WRITE_MANY → END`, read-back verification, Undo/Redo, bulk editing, CTCSS/DCS, search/sort/filter, CSV & JSON import/export.
- **Zones (`1..100` hard limit, `256 ch/zone` hard limit):** Create, rename, delete, move channels between zones, auto-split over-capacity zones, and export individual zone CSVs.
- **Backups & Snapshots:** Persistent on-disk storage in `filesDir/backups/` (up to 50 unpinned snapshots; pinned snapshots never auto-evict), search & filters (`All`, `Manual`, `Auto`, `Pinned`), notes, disk usage summary, diff preview, individual JSON export, duplicate, and automatic safety backup before every restore or import.
- **Tools Hub (streamlined):**
  - **Radio Settings:** Full Ferrite Console internal settings (**Squelch mode `Chip` vs `Software`**, SQL level `0–9`, TOT, Mic Gain, BCL, Roger Beep, Voice Compander, Keypad Beep, VOX, Display Mode, Backlight, Scan Resume, Battery Save, Dual Watch) plus live state/clock sync.
  - **RF Tools:** Repeater offset calculator, channel spacing/generator helpers, BLE link health, and one-tap programming utilities (**Compact 1..N**, **Sort by Freq**, **Remove Dupes**, **+ Standard Templates**).
  - **APRS:** Live BLE `HEARD`, `MSGS`, `MSG_SEND`, `MSG_READ`, `BEACON`, `PHONE_POS`, and offline map view.
- **Auto-Read on Connect:** Automatically reads radio info (`INFO`), state/clock (`STATE`/`CLOCK`), zones, and channels as soon as the BLE session is ready.
- **Settings & Dev Tools:**
  - Full **English** UI.
  - **Dev Tools** (replaces legacy Device tab): live communication monitor, Live View debugger, performance stats, format probe, baud controls, and debug report export.
  - **Info tab** is **hidden by default** and enabled from **Dev Tools**.

## Hard Limits (Ferrite Firmware)

| Resource | Hard Limit |
| --- | --- |
| Channels | **1,000** |
| Zones | **100** |
| Channels per zone | **256** |

## BLE Speed & Baud Rate

- **Default baud rate:** `115200 bps` via FF31 unlock (`220 B` max chunk at `MTU 247`, adaptive pacing `1–4 ms` base).
- **Backup / fallback baud rate:** `9600 bps` automatically if `FF31` is unavailable, unlock fails, or a read/write error occurs at `115200 bps`.
- **Batching:** `READ_MANY` defaults to `10` channels/batch (`12` zones/batch) and halves automatically on timeout.
- **Limitations:** RX audio streaming (`0x56–0x58`) and `STOCK_RESTORE` (`0x60`) are blocked over BLE (USB required). `wantLz` remains `false`.

## Project Layout

| Module | Responsibility |
| --- | --- |
| `app` | Jetpack Compose UI, `ConnectionViewModel`, preferences, persistent backups, BLE permissions |
| `core-protocol` | Ferrite Link constants, COBS, CRC16, framing |
| `core-transport-api` | Transport interface and events |
| `core-transport-ble` | BLE scanning, GATT setup, MTU, FF31 unlock, adaptive pacing |
| `core-transport-mock` | Deterministic mock transport for testing without hardware |
| `core-session` | Request sequencing, retries, timeouts, session state |
| `core-radio-repo` | Channel/zone models, validation, codec, repository, backups, RF tools |
| `core-aprs` | APRS wire codecs and geographic helpers |

## Build & Test

Requires **Java 17** and **Android SDK 34**.

```powershell
# Run unit tests
.\gradlew.bat --no-daemon :core-radio-repo:test :core-aprs:test

# Build debug APK (unsigned release builds are also allowed when no keystore env vars are set)
.\gradlew.bat --no-daemon :app:assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk` (uses `.debug` suffix so it installs alongside a release build).

## Troubleshooting

- **Radio not found:** Enable Bluetooth, grant BLE permissions, make sure the radio advertises `WALKIE-TALKIE` (or toggle **Show all BLE** in Connection).
- **115200 bps fails on older hardware:** The app automatically falls back to `9600 bps`. You can also toggle FF31 off in Connection / Dev Tools.
- **Interrupted write:** Reconnect and read from the radio before retrying; safety backups are saved before writes, restores, and imports.

## Acknowledgements

Built for **Radtel RT-950 Pro** radios running **Ferrite** firmware ([FerriteFW/ferrite](https://github.com/FerriteFW/ferrite), [FerriteFW/console](https://github.com/FerriteFW/console)). Licensed under MIT for this repository's code.
