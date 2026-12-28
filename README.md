# Ferrite Console Mobile

Ferrite Console Mobile is a native Android companion for programming and monitoring Radtel RT-950 Pro radios running Ferrite firmware. The app uses the Ferrite Link v1 protocol over Bluetooth LE GATT; it does not use a browser or Web Serial.

> Screenshot placeholders: add current Dashboard, Channels, and Connection screen captures here when maintained screenshots are available.

## Supported radio and firmware

The app targets the Radtel RT-950 Pro using Ferrite firmware and Ferrite Link protocol version 1. Compatibility depends on the radio firmware's advertised capabilities. Other radios are not claimed as supported just because they expose a similar BLE service.

## Project layout

| Module | Responsibility |
| --- | --- |
| `app` | Jetpack Compose screens, app preferences, BLE permissions, update UI, backups and app lifecycle |
| `core-protocol` | Ferrite Link constants, frame encoding/decoding, COBS and CRC16 |
| `core-transport-api` | Transport interface, capabilities and transport events |
| `core-transport-ble` | BLE scanning, GATT setup, chunk pacing, MTU handling and reconnects |
| `core-transport-mock` | Deterministic transport used for development and tests |
| `core-session` | Request sequencing, response matching, timeout/retry policy and session state |
| `core-radio-repo` | Channel/zone models, radio reads/writes, validation, backups, control and RF tools |
| `core-aprs` | APRS message/packet codecs and geographic helpers |
| `core-sat` | TLE parsing and offline satellite pass prediction |
| `core-sstv` | SSTV image/audio frame conversion and WAV/PCM codecs |

The app currently wires these components in `ConnectionViewModel`. The ViewModel owns app UI state and orchestrates repositories and transports; protocol framing and most radio data logic remain in the core modules.

## Current capabilities

- Discover and connect to compatible radios over BLE; the mock transport supports workflows without hardware.
- BLE scan defaults to the exact advertised name `WALKIE-TALKIE`; **Show all BLE** remains available for manual selection of other devices.
- Run a read-only BLE check from the Connection screen to confirm a channel read and report retries/timeouts.
- Read and edit channels and zones, validate codeplugs, and write with read-back verification.
- Import/export codeplugs and create, inspect, compare, and restore app backups.
- Use live radio state, APRS, satellite prediction, SSTV file tools, and RF calculators where the radio or app supports the operation.
- Check GitHub releases. An update APK downloads only after the user presses **UPDATE**; Android handles the installation confirmation.
- English is the default language. Polish and Russian are available in app preferences.

## Navigation and mock mode

The app opens to the channel programming workflow. Use the navigation controls to open zones, backups, tools, and settings. The Connection screen has a **Mock** transport option. Mock mode can exercise supported UI and protocol workflows without a radio; its results are simulated and are not written to hardware.

## Hardware and firmware limits

- BLE is the only implemented physical transport. USB and serial/SPP transports are not implemented.
- BLE receive-audio streaming is unavailable with the current BT513 link.
- `STOCK_RESTORE` is blocked over BLE and requires a supported USB path, which this app does not currently provide.
- LZ compression negotiation is disabled (`wantLz=false`).
- A capability shown as unavailable must not be treated as working radio support. Check the device/capability screens and firmware documentation before relying on an operation.
- Mock mode simulates protocol exchanges; it does not prove that a physical radio or firmware supports a feature.
- FF31 115200 bps is optional and off by default. When enabled on compatible hardware, BLE uses larger MTU chunks and adaptive pacing. If reads fail, the app retries at 9600 bps; a failed write downgrades but is never replayed automatically. Actual channel throughput depends on radio firmware, phone BLE stack, and link quality; 50 channels/second is a performance target, not a guarantee.

## Build and test

Use Java 17 and Android SDK 34 or later.

PowerShell on Windows:

```powershell
.\gradlew.bat --no-daemon test
.\gradlew.bat --no-daemon :app:assembleDebug
```

Linux/macOS:

```sh
bash ./gradlew --no-daemon test
bash ./gradlew --no-daemon :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

On Windows, `install-debug.bat` builds that APK and installs it to an authorized USB-debugging device. The debug package uses a `.debug` application ID, so it can sit beside a signed release install without replacing its data. In-app release updates are disabled in this parallel debug build. The script reads `ANDROID_SDK_ROOT`, `ANDROID_HOME`, or `sdk.dir` from `local.properties` to locate `adb`.

## Local signed APK

On the maintainer's Windows setup, run `compile.bat` from the project root. It builds the release variant, locates the newest installed Android build-tools version for `apksigner`, and writes the verified APK and SHA-256 file into `.local-release-signing\output`. The signing directory is Git-ignored.

That script expects the private release keystore and `KEEP-PRIVATE-credentials.txt` in `.local-release-signing`. Keep both private and back them up securely. Do not commit the keystore, credential file, passwords, generated APKs, or checksum output. A signed APK can update an installed app only when Android considers the signing certificate compatible with the installed app's certificate. A debug-signed install therefore needs a one-time uninstall before switching to a separately signed release APK; uninstalling removes local app data.

## GitHub release pipeline

The **Android CI and Release** workflow runs tests and builds a debug APK for pushes to `main`. For a version tag, it validates the tag, runs tests, builds a signed release APK, calculates a SHA-256 checksum, and publishes both files to GitHub Releases.

The repository's GitHub Actions secrets must contain:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Create a release tag only after the corresponding code is on `main`. Supported formats are `vMAJOR.MINOR.PATCH` and `vMAJOR.MINOR.PATCH-beta`. For example:

```sh
git tag v0.2.1-beta
git push origin v0.2.1-beta
```

The workflow derives the APK version and Android `versionCode` from the tag. Do not reuse a version tag that already has a published release. The app's update checker filters stable/prerelease releases according to the selected update channel and requires the release APK asset to match that release version.

## Add a protocol command

1. Add the command ID and related wire constants in `core-protocol`.
2. Implement request/response encoding and decoding in the appropriate core client or repository.
3. Keep retry behavior explicit: only safe idempotent reads should retry automatically; writes must not be blindly repeated.
4. Add protocol fixtures and tests for success, malformed replies, timeout, and authorization behavior.
5. Add or update a mock response so UI flows can be exercised without hardware.

## Troubleshooting

- **Radio does not appear:** enable Bluetooth, grant the runtime BLE permissions shown by Android, keep the radio advertising, and scan again.
- **Connection drops during a write:** reconnect and read the codeplug again before retrying. Do not assume a timed-out write either succeeded or failed without checking the radio.
- **APK refuses to update:** verify the release APK's package, version code, and signing certificate. A different signing certificate requires uninstalling the old app before installing the new one.
- **Release workflow skips or fails:** inspect the run's `verify` job first. The signed release job runs only for a valid pushed version tag and requires all four signing secrets.

## Backup safety

Backups can contain private channel, contact, and radio configuration data. Store and share them carefully. Review the restore preview before applying imported data, and keep a separate copy before destructive radio writes.

## Import and export formats

The app supports its JSON codeplug/backup formats and CSV channel import/export flows. Import is parsed and validated before applying data; inspect the preview and warnings before committing it. A backup may include more private radio information than a channel CSV. The app currently does not document a stable cross-version project format or encrypted backup format, so do not assume either is supported.

## Roadmap

- Split the app coordinator into smaller lifecycle-aware components and expand ViewModel/UI tests.
- Improve BLE diagnostics and recovery for device-specific GATT failures.
- Continue expanding the local-versus-radio diff, selective restore, and large-screen editing workflows.
- Add additional transport implementations only after they can be validated against real hardware.

## Contributing

Keep changes focused, preserve existing protocol behavior, and add tests for behavior changes. Do not infer firmware support from mock behavior. Before changing command framing or retry semantics, inspect the protocol definitions and fixtures. Run `test` and `:app:assembleDebug` before submitting a change, and describe hardware assumptions and limitations in the pull request.

## Security

Never commit signing keystores, passwords, private radio backups, or generated APKs. Update installation remains user-consented and is handed to Android's installer. Treat imported files and diagnostic exports as untrusted/private data, and avoid including credentials or unnecessary radio contents in support reports.

## Acknowledgements

RT950 Pro firmware and the original console were created by **Alex Harvey (inf4my)**. This project builds on that firmware and original console work; it does not claim ownership of them. Please support the original creator at [buymeacoffee.com/infamy](https://buymeacoffee.com/infamy).

This repository includes an MIT license for this project's code. Preserve applicable attribution and license notices when redistributing. The firmware and original console remain their creator's work and are subject to their own terms.
