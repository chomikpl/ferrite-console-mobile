package com.rt950pro.app

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.location.LocationManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rt950pro.aprs.AprsClient
import com.rt950pro.aprs.AprsMessage
import com.rt950pro.aprs.AprsSortMode
import com.rt950pro.aprs.HeardStation
import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.repo.AprsProfileBackup
import com.rt950pro.repo.BackupDiff
import com.rt950pro.repo.BandProfiles
import com.rt950pro.repo.ChannelGenerator
import com.rt950pro.repo.ChannelRecord
import com.rt950pro.repo.ChannelValidator
import com.rt950pro.repo.CodeplugIo
import com.rt950pro.repo.FullRadioBackup
import com.rt950pro.repo.ImportConflictStrategy
import com.rt950pro.repo.ImportRowError
import com.rt950pro.repo.LiveViewApplyResult
import com.rt950pro.repo.LiveViewClient
import com.rt950pro.repo.LiveViewCodec
import com.rt950pro.repo.LiveViewDecoder
import com.rt950pro.repo.LiveViewParser
import com.rt950pro.repo.LiveViewSnapshot
import com.rt950pro.repo.Modulation
import com.rt950pro.repo.PowerLevel
import com.rt950pro.repo.RadioBackupIo
import com.rt950pro.repo.RadioClockInfo
import com.rt950pro.repo.RadioCodeplug
import com.rt950pro.repo.RadioControlClient
import com.rt950pro.repo.RadioControlCodec
import com.rt950pro.repo.RadioInfo
import com.rt950pro.repo.RadioRepository
import com.rt950pro.repo.RadioSettingsProfile
import com.rt950pro.repo.RadioStateSnapshot
import com.rt950pro.repo.ReadManyException
import com.rt950pro.repo.SquelchTone
import com.rt950pro.repo.TransactionProgress
import com.rt950pro.repo.TransferStats
import com.rt950pro.repo.TxStage
import com.rt950pro.repo.VerifyReport
import com.rt950pro.repo.ZoneCap
import com.rt950pro.repo.ZoneRecord
import com.rt950pro.sat.ObserverLocation
import com.rt950pro.sat.OfflineSatCatalog
import com.rt950pro.sat.SatCalculator
import com.rt950pro.sat.SatPassPrediction
import com.rt950pro.sat.TleElement
import com.rt950pro.sat.TleParser
import com.rt950pro.session.FerriteSession
import com.rt950pro.session.HelloResult
import com.rt950pro.session.LinkTimeoutException
import com.rt950pro.session.SessionConfig
import com.rt950pro.session.SessionMetrics
import com.rt950pro.session.SessionState
import com.rt950pro.sstv.SstvAudioCodec
import com.rt950pro.sstv.SstvFrame
import com.rt950pro.sstv.SstvMode
import java.io.File
import com.rt950pro.transport.RadioTransport
import com.rt950pro.transport.ble.BleConfig
import com.rt950pro.transport.ble.BleDeviceInfo
import com.rt950pro.transport.ble.BleGattTransport
import com.rt950pro.transport.ble.BleLinkState
import com.rt950pro.transport.ble.BleScanner
import com.rt950pro.transport.ble.hasBlePermissions
import com.rt950pro.transport.mock.MockTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

enum class TransportMode { MOCK, BLE }

enum class BleReadCheckStatus { IDLE, RUNNING, OK, DEGRADED, FAILED }

enum class AppRoute { CHANNELS, ZONES, BACKUPS, TOOLS_HUB, MORE }

enum class ToolsTab { RADIO_SETTINGS, SAT, RF, BANDS, APRS, SSTV }

enum class MoreTab { SETTINGS, CONNECTION, DEVICE, LOGS, DEV_TOOLS, ABOUT }

enum class ChannelSortMode { INDEX, NAME, FREQ }

enum class ChannelColumn(val label: String) {
    TX_FREQ("TX Freq"),
    MODE("Mode"),
    TONES("CTCSS/DCS"),
    POWER("Power"),
    ZONE("Zone"),
    SCAN("Scan"),
    NOTES("Notes"),
}

enum class ChannelFilterFlag { ALL, RX_ONLY, SCAN_SKIP, DUPLICATES, FM_ONLY, NFM_ONLY, AM_ONLY, HIGH_POWER }

data class HistoryEntry(
    val label: String,
    val timestampMs: Long,
    val snapshot: RadioCodeplug,
)

data class AutoBackupEntry(
    val id: Long,
    val timestampMs: Long,
    val reason: String,
    val channelCount: Int,
    val zoneCount: Int,
    val json: String,
)

data class CommMetrics(
    val txBytes: Long = 0L,
    val rxBytes: Long = 0L,
    val txFrames: Long = 0L,
    val rxFrames: Long = 0L,
    val errorCount: Long = 0L,
    val lastWriteAtMs: Long = 0L,
    val lastReadAtMs: Long = 0L,
    val currentBlePaceMs: Long? = null,
    val negotiatedMtu: Int? = null,
    val currentChunkSize: Int? = null,
    val highPriorityActive: Boolean = false,
    val lastReadDurationMs: Long = 0L,
    val lastWriteDurationMs: Long = 0L,
    val lastImportDurationMs: Long = 0L,
    val lastExportDurationMs: Long = 0L,
    val lastReadStats: TransferStats? = null,
    val lastWriteStats: TransferStats? = null,
    val sessionMetrics: SessionMetrics = SessionMetrics(),
)

enum class LiveViewStatus {
    DISCONNECTED, CONNECTING, STREAMING, FALLBACK_POLL, RECONNECTING, PAUSED, ERROR
}

data class ConnectionUiState(
    val updateRelease: UpdateRelease? = null,
    val showUpdateDialog: Boolean = false,
    val updateReadyFile: String? = null,
    val updateProgress: String? = null,
    val updateCheckDone: Boolean = false,
    val updateChannel: UpdateChannel = UpdateChannel.BETA,
    val dismissedUpdateTag: String? = null,
    val updateCheckError: String? = null,
    val route: AppRoute = AppRoute.CHANNELS,
    val toolsTab: ToolsTab = ToolsTab.RADIO_SETTINGS,
    val mode: TransportMode = TransportMode.BLE,
    val hasBlePermission: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val isScanning: Boolean = false,
    val showAllBleDevices: Boolean = false,
    val devices: List<BleDeviceInfo> = emptyList(),
    val selectedAddress: String? = null,
    val selectedRssi: Int? = null,
    val bleLinkState: BleLinkState = BleLinkState.DISCONNECTED,
    val sessionState: SessionState = SessionState.IDLE,
    val isConnected: Boolean = false,
    val isBusy: Boolean = false,
    val bleReadCheckStatus: BleReadCheckStatus = BleReadCheckStatus.IDLE,
    val bleReadCheckMessage: String? = null,
    val currentRate: Int = Link.BT_BAUD_DEFAULT,
    val enableFf31Unlock: Boolean = false,
    val mockRequirePin: Boolean = true,
    val mockSimulateMismatch: Boolean = false,
    val lastHello: HelloResult? = null,
    val radioInfo: RadioInfo? = null,
    val lastAuthStatus: Status? = null,
    val pinInput: String = "",
    val statusBanner: String? = null,
    val toastMessage: String? = null,
    val logs: List<RawLogEntry> = emptyList(),
    // Preferences & remembered device
    val prefs: AppPreferencesState = AppPreferencesState(),
    val showOnboarding: Boolean = false,
    // Channels & zones state
    val channels: List<ChannelRecord> = emptyList(),
    val zones: List<ZoneRecord> = emptyList(),
    val selectedZoneId: Int? = null, // null = All
    val searchQuery: String = "",
    val channelSortMode: ChannelSortMode = ChannelSortMode.INDEX,
    val channelFilter: ChannelFilterFlag = ChannelFilterFlag.ALL,
    val selectedChannelIndices: Set<Int> = emptySet(),
    val showDenseColumns: Boolean = true,
    val visibleColumns: Set<ChannelColumn> = setOf(
        ChannelColumn.TX_FREQ,
        ChannelColumn.MODE,
        ChannelColumn.POWER,
        ChannelColumn.TONES,
        ChannelColumn.ZONE,
        ChannelColumn.SCAN,
    ),
    val copiedChannelSettings: ChannelRecord? = null,
    val lastWrittenConfirmedCount: Int = 0,
    val lastWriteFailedCount: Int = 0,
    val unsavedChannelChanges: Int = 0,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoHistoryLabels: List<String> = emptyList(),
    val autoBackups: List<AutoBackupEntry> = emptyList(),
    val savedBackups: List<SavedBackupMeta> = emptyList(),
    val txProgress: TransactionProgress? = null,
    val lastVerifyReport: VerifyReport? = null,
    val showVerifyModal: Boolean = false,
    val lastImportErrors: List<ImportRowError> = emptyList(),
    val channelsBanner: String? = null,
    val lastReadErrorParams: String? = null,
    val lastProbeLines: List<String> = emptyList(),
    // APRS state
    val aprsHeard: List<HeardStation> = emptyList(),
    val aprsMessages: List<AprsMessage> = emptyList(),
    val aprsFilterQuery: String = "",
    val aprsSortMode: AprsSortMode = AprsSortMode.RECENT,
    val aprsProfile: AprsProfileBackup = AprsProfileBackup(),
    val aprsSendPhonePosInBeacon: Boolean = false,
    val aprsBanner: String? = null,
    // SSTV state (offline / WAV)
    val sstvFrame: SstvFrame? = null,
    val sstvHistory: List<String> = emptyList(),
    val sstvBanner: String? = null,
    // Satellites state (offline TLE + pass predictor)
    val tleText: String = OfflineSatCatalog.FALLBACK_TLE_TEXT,
    val tleElements: List<TleElement> = OfflineSatCatalog.fallbackTles(),
    val satPasses: List<SatPassPrediction> = emptyList(),
    val satBanner: String? = null,
    // Settings / State / Full backup
    val settings: RadioSettingsProfile = RadioSettingsProfile(),
    val radioState: RadioStateSnapshot? = null,
    val radioClock: RadioClockInfo? = null,
    val pendingBackupImport: FullRadioBackup? = null,
    val pendingBackupDiff: BackupDiff? = null,
    val settingsBanner: String? = null,
    // Live View & More tab
    val moreTab: MoreTab = MoreTab.SETTINGS,
    val devToolsEnabled: Boolean = false,
    val livePollingEnabled: Boolean = true,
    val liveIntervalMs: Long = 1_000L,
    val liveViewStatus: LiveViewStatus = LiveViewStatus.DISCONNECTED,
    val liveViewSubscribed: Boolean = false,
    val liveViewSnapshot: LiveViewSnapshot? = null,
    val liveViewUpdates: Int = 0,
    val liveViewResyncs: Int = 0,
    val liveViewLastUpdateMs: Long = 0L,
    val liveViewError: String? = null,
    val commMetrics: CommMetrics = CommMetrics(),
    val devMonitorPaused: Boolean = false,
    val lastConfigValidation: String? = null,
    val remotePttActive: Boolean = false,
    val remotePttElapsedSec: Int = 0,
    val lastPressedKey: String? = null,
    val liveBanner: String? = null,
) {
    val isWeakRssi: Boolean get() = mode == TransportMode.BLE && (selectedRssi ?: 0) <= -82
}

private const val MAX_LOGS = 300

class ConnectionViewModel(app: Application) : AndroidViewModel(app) {
    private val appPrefs = AppPrefs(app.applicationContext)
    private val backupStore = PersistentBackupStore(app.applicationContext)
    private val initialPrefs = appPrefs.load()
    private val scanner = BleScanner(app.applicationContext)
    private val mockResponder = MockFerriteResponder(
        pinProvider = { "1234" },
        lockEnabledProvider = { _ui.value.mockRequirePin },
        simulateMismatchProvider = { _ui.value.mockSimulateMismatch },
    )
    private val logSeq = AtomicLong(0)
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val _ui = MutableStateFlow(
        ConnectionUiState(
            dismissedUpdateTag = app.getSharedPreferences("update", Context.MODE_PRIVATE).getString("dismissed", null),
            hasBlePermission = app.applicationContext.hasBlePermissions(),
            bluetoothEnabled = scanner.isBluetoothEnabled(),
            selectedAddress = initialPrefs.lastDeviceAddress,
            prefs = initialPrefs,
            updateChannel = initialPrefs.updateChannel,
            devToolsEnabled = initialPrefs.devToolsEnabled,
            showOnboarding = !initialPrefs.onboardingDone,
            savedBackups = backupStore.list(),
        ),
    )
    val ui: StateFlow<ConnectionUiState> = _ui.asStateFlow()

    private var activeTransport: RadioTransport? = null
    private var activeBleTransport: BleGattTransport? = null
    private var activeSession: FerriteSession? = null
    private var activeRepo: RadioRepository? = null
    private var activeAprs: AprsClient? = null
    private var activeControl: RadioControlClient? = null
    private var activeLiveView: LiveViewClient? = null
    private val liveViewDecoder = LiveViewDecoder()
    private val undoStack = ArrayDeque<HistoryEntry>()
    private val redoStack = ArrayDeque<HistoryEntry>()
    private var savedBaseline: RadioCodeplug? = null
    private var lastRawStateBytes: ByteArray? = null
    private var activeTxJob: Job? = null
    private var pttKeepaliveJob: Job? = null
    private var stateSyncJob: Job? = null
    private var bleStateJob: Job? = null
    private var liveViewLoopJob: Job? = null
    private var toastJob: Job? = null
    private var updateDownloadJob: Job? = null
    @Volatile private var lastResyncAtMs: Long = 0L
    @Volatile private var lastUiEventAtMs: Long = 0L
    @Volatile private var appInForeground: Boolean = true
    @Volatile private var hadConnectedSession: Boolean = false

    init {
        appendLog(LogTag.SYS, "Ready. BLE MVP mode (wantLz=false, no USB/SPP/WebSerial).")
        checkForUpdate(manual = false)
    }

    fun checkForUpdate(manual: Boolean = true) {
        if (getApplication<Application>().packageName.endsWith(".debug")) {
            _ui.update {
                it.copy(
                    updateRelease = null,
                    showUpdateDialog = false,
                    updateCheckDone = true,
                    updateCheckError = "Release updates are unavailable in the parallel debug install.",
                )
            }
            if (manual) showToast("Use the signed release app for in-app updates.")
            return
        }
        if (_ui.value.updateRelease != null && !manual) return
        if (manual) _ui.update { it.copy(updateRelease = null, updateCheckError = null) }
        viewModelScope.launch {
            runCatching { UpdateChecker.latest(getApplication(), _ui.value.updateChannel) }
                .onSuccess { release ->
                    _ui.update { it.copy(updateRelease = release, updateCheckDone = true, updateCheckError = null) }
                    if (release != null && release.tag != _ui.value.dismissedUpdateTag) _ui.update { it.copy(showUpdateDialog = true) }
                    else if (manual) showToast(if (release == null) "You're up to date." else "Update available: ${release.version}")
                }
                .onFailure { e -> _ui.update { it.copy(updateCheckDone = true, updateCheckError = e.message ?: "Update check failed") }; if (manual) showToast("Update check failed: ${e.message}") }
        }
    }

    fun setUpdateChannel(channel: UpdateChannel) {
        appPrefs.saveUpdateChannel(channel)
        _ui.update { it.copy(updateChannel = channel, updateRelease = null, showUpdateDialog = false) }
        checkForUpdate(manual = true)
    }

    fun dismissUpdate() {
        val tag = _ui.value.updateRelease?.tag
        if (tag != null) getApplication<Application>().getSharedPreferences("update", Context.MODE_PRIVATE).edit().putString("dismissed", tag).apply()
        _ui.update { it.copy(showUpdateDialog = false, dismissedUpdateTag = tag) }
    }

    fun consentToUpdate() {
        val release = _ui.value.updateRelease ?: return
        val asset = release.apkUrl ?: run { showToast("No compatible APK found in this release."); return }
        _ui.update { it.copy(showUpdateDialog = false) }
        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            UpdateInstaller(getApplication()).downloadAndOffer(asset, release.sha256,
                report = { message -> _ui.update { it.copy(updateProgress = message) } },
                ready = { file -> _ui.update { it.copy(updateReadyFile = file.absolutePath, updateProgress = null) } },
            )
        }
    }

    fun cancelUpdateDownload() { updateDownloadJob?.cancel(); updateDownloadJob = null; getApplication<Application>().cacheDir.resolve("updates/rt950pro-update.apk").delete(); _ui.update { it.copy(updateProgress = null, updateReadyFile = null) } }
    fun proceedToInstall() {
        val file = _ui.value.updateReadyFile?.let(::File) ?: return
        val uri = androidx.core.content.FileProvider.getUriForFile(getApplication(), "${getApplication<Application>().packageName}.updates", file)
        val intent = android.content.Intent(android.content.Intent.ACTION_INSTALL_PACKAGE).setData(uri)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        getApplication<Application>().startActivity(intent)
        _ui.update { it.copy(updateReadyFile = null) }
    }

    fun navigateTo(route: AppRoute) {
        _ui.update { it.copy(route = route) }
    }

    fun openConnectionScreen() {
        _ui.update { it.copy(route = AppRoute.MORE, moreTab = MoreTab.CONNECTION) }
    }

    fun selectToolsTab(tab: ToolsTab) {
        _ui.update { it.copy(toolsTab = tab, route = AppRoute.TOOLS_HUB) }
    }

    fun selectMoreTab(tab: MoreTab) {
        _ui.update { it.copy(moreTab = tab, route = AppRoute.MORE) }
    }

    fun setDevToolsEnabled(enabled: Boolean) {
        appPrefs.setDevToolsEnabled(enabled)
        _ui.update { it.copy(devToolsEnabled = enabled, prefs = appPrefs.load()) }
        appendLog(LogTag.SYS, "Dev Tools logi RAW: ${if (enabled) "WŁĄCZONE" else "UKRYTE"}")
    }

    fun toggleDevMonitorPaused() {
        _ui.update { it.copy(devMonitorPaused = !it.devMonitorPaused) }
    }

    fun validateCurrentConfiguration() {
        val st = _ui.value
        val report = ChannelValidator.validateForWrite(st.channels, st.zones)
        val msg = when {
            report.isValid && report.warnings.isEmpty() ->
                "OK — ${st.channels.size} channel(s) and ${st.zones.size} zone(s) valid for Ferrite v1 write."
            report.isValid ->
                "Valid with ${report.warnings.size} warning(s): ${report.summary(5)}"
            else ->
                "${report.errors.size} error(s), ${report.warnings.size} warning(s): ${report.summary(5)}"
        }
        _ui.update { it.copy(lastConfigValidation = msg) }
        showToast(if (report.isValid) "Configuration valid" else "Found ${report.errors.size} validation error(s)")
    }

    fun buildDeviceSummaryText(): String {
        val st = _ui.value
        val ctx = getApplication<Application>()
        val pkgInfo = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)
        return buildString {
            appendLine("Ferrite Console Mobile (Android BLE)")
            appendLine("App: ${pkgInfo?.versionName ?: "0.1.0"} (${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE} / API ${android.os.Build.VERSION.SDK_INT})")
            appendLine("Transport: ${st.mode} · BLE=${st.bleLinkState} · Session=${st.sessionState}")
            appendLine("Permissions: BLE=${st.hasBlePermission} · BT=${st.bluetoothEnabled}")
            appendLine("Firmware: ${st.radioInfo?.version ?: st.lastHello?.version ?: "n/a"} · build=${st.radioInfo?.buildName ?: "n/a"}")
            appendLine("Callsign: ${st.radioInfo?.callsign?.ifBlank { "n/a" } ?: "n/a"}")
            appendLine("LiveView: status=${st.liveViewStatus} updates=${st.liveViewUpdates} resyncs=${st.liveViewResyncs}")
            appendLine("Comms: tx=${st.commMetrics.txBytes}B/${st.commMetrics.txFrames}f rx=${st.commMetrics.rxBytes}B/${st.commMetrics.rxFrames}f err=${st.commMetrics.errorCount}")
            appendLine("Memory: ${usedMb}MB / ${maxMb}MB heap")
            appendLine("wantLz=false (BLE MVP)")
        }
    }

    fun buildDebugReportText(): String = buildString {
        appendLine(buildDeviceSummaryText())
        appendLine("--- Ostatnie logi (${_ui.value.logs.size}) ---")
        _ui.value.logs.takeLast(120).forEach { e ->
            appendLine("${e.timestamp} [${e.tag}] ${e.message}")
        }
    }

    fun exportDebugReportToUri(uri: Uri) {
        val text = buildDebugReportText()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(text)
                    } != null
                }.getOrDefault(false)
            }
            showToast(if (ok) "Wyeksportowano raport diagnostyczny" else "Błąd zapisu raportu")
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        appPrefs.setThemeMode(mode)
        _ui.update { it.copy(prefs = appPrefs.load()) }
    }

    fun setDensity(density: AppDensity) {
        appPrefs.setDensity(density)
        _ui.update { it.copy(prefs = appPrefs.load()) }
    }

    fun setLanguage(lang: AppLanguage) {
        appPrefs.setLanguage(lang)
        _ui.update { it.copy(prefs = appPrefs.load()) }
    }

    fun setAutoReconnectEnabled(enabled: Boolean) {
        appPrefs.setAutoReconnect(enabled)
        _ui.update { it.copy(prefs = appPrefs.load()) }
        showToast(if (enabled) "Auto-reconnect włączony" else "Auto-reconnect wyłączony")
    }

    fun completeOnboarding() {
        appPrefs.setOnboardingDone(true)
        _ui.update { it.copy(showOnboarding = false, prefs = appPrefs.load()) }
    }

    fun replayOnboarding() {
        _ui.update { it.copy(showOnboarding = true) }
    }

    fun clearConnectionHistory() {
        appPrefs.clearHistory()
        _ui.update { it.copy(prefs = appPrefs.load()) }
        showToast("Wyczyszczono historię połączeń")
    }

    fun resetAppPreferences() {
        appPrefs.resetAll()
        val fresh = appPrefs.load()
        _ui.update { it.copy(prefs = fresh, devToolsEnabled = false, showOnboarding = false) }
        showToast("Zresetowano ustawienia aplikacji")
    }

    fun showToast(message: String, durationMs: Long = 3_000L) {
        toastJob?.cancel()
        _ui.update { it.copy(toastMessage = message) }
        toastJob = viewModelScope.launch {
            kotlinx.coroutines.delay(durationMs)
            _ui.update { st -> if (st.toastMessage == message) st.copy(toastMessage = null) else st }
        }
    }

    fun dismissToast() {
        toastJob?.cancel()
        _ui.update { it.copy(toastMessage = null) }
    }

    fun onAppPaused() {
        appInForeground = false
        if (_ui.value.remotePttActive) {
            stopRemotePtt("Aplikacja w tle — PTT automatycznie zwolnione.")
        }
        stopLiveViewStream()
    }

    fun onAppResumed() {
        appInForeground = true
        refreshEnvironment()
    }

    fun connectLastDevice() {
        val addr = _ui.value.prefs.lastDeviceAddress ?: run {
            showToast("Brak zapamiętanego urządzenia BLE")
            openConnectionScreen()
            return
        }
        _ui.update { it.copy(mode = TransportMode.BLE, selectedAddress = addr) }
        connect()
    }

    fun refreshDeviceInfo() {
        val ctrl = activeControl ?: return
        viewModelScope.launch {
            runCatching { ctrl.readInfo() }
                .onSuccess { info ->
                    _ui.update { it.copy(radioInfo = info) }
                    appendLog(LogTag.SYS, "INFO OK ver=${info.version} ch=${info.channelCount} z=${info.zoneCount} call=${info.callsign}")
                }
                .onFailure { t ->
                    appendLog(LogTag.ERR, "INFO błąd: ${t.message}")
                }
        }
    }

    /** Read-only BLE preflight that exercises the same READ_MANY path as the channel screen. */
    fun runBleReadCheck() {
        val repo = activeRepo ?: return
        val session = activeSession ?: return
        val beforeState = _ui.value
        if (beforeState.isBusy || !beforeState.isConnected || beforeState.sessionState != SessionState.READY) return

        viewModelScope.launch {
            val before = session.snapshotMetrics()
            val startedNs = System.nanoTime()
            _ui.update {
                it.copy(
                    isBusy = true,
                    bleReadCheckStatus = BleReadCheckStatus.RUNNING,
                    bleReadCheckMessage = "Reading one channel slot (read-only)…",
                )
            }
            try {
                val channels = repo.readChannels(
                    startWireIndex = 0,
                    maxCount = 1,
                    useUsedBitmap = false,
                    onProgress = { progress ->
                        _ui.update { it.copy(bleReadCheckMessage = progress.message) }
                    },
                )
                val after = session.snapshotMetrics()
                val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
                val retries = after.retryCount - before.retryCount
                val timeouts = after.timeoutCount - before.timeoutCount
                val status = if (retries > 0 || timeouts > 0) BleReadCheckStatus.DEGRADED else BleReadCheckStatus.OK
                val channelText = if (channels.isEmpty()) "Channel 1 is empty; radio replied" else "Read channel ${channels.first().index}"
                val message = "$channelText in ${elapsedMs}ms; retries=$retries, timeouts=$timeouts"
                _ui.update { it.copy(bleReadCheckStatus = status, bleReadCheckMessage = message) }
                appendLog(LogTag.SYS, "BLE read check: $status — $message")
            } catch (t: Throwable) {
                val after = session.snapshotMetrics()
                val retries = after.retryCount - before.retryCount
                val timeouts = after.timeoutCount - before.timeoutCount
                val message = "Read check failed: ${t.message ?: t::class.simpleName}; retries=$retries, timeouts=$timeouts"
                _ui.update { it.copy(bleReadCheckStatus = BleReadCheckStatus.FAILED, bleReadCheckMessage = message) }
                appendLog(LogTag.ERR, "BLE read check: $message")
            } finally {
                _ui.update { it.copy(isBusy = false) }
            }
        }
    }

    // --- Live View & Remote Control ---

    /**
     * Manages Live View subscription lifecycle matching Ferrite Console (`radio.svelte.ts`):
     * - Single active job (no duplicate listeners/subscriptions).
     * - Renews `SUBSCRIBE` every 5 s with `RENEW=1` (Ferrite drops silent subs after 10 s!).
     * - Triggers full resync if silent > 12 s while subscribed.
     * - Falls back to `UI (0x33)` + `MORE (0x32)` polling if firmware doesn't support `SUBSCRIBE`.
     */
    fun startLiveViewStream() {
        val lv = activeLiveView ?: return
        if (!appInForeground || _ui.value.sessionState != SessionState.READY || !_ui.value.isConnected) {
            _ui.update {
                it.copy(
                    liveViewSubscribed = false,
                    liveViewStatus = if (!_ui.value.isConnected) LiveViewStatus.DISCONNECTED else LiveViewStatus.PAUSED,
                )
            }
            return
        }
        if (liveViewLoopJob?.isActive == true) return
        liveViewLoopJob = viewModelScope.launch {
            _ui.update { it.copy(liveViewStatus = LiveViewStatus.CONNECTING, liveViewError = null) }
            var useFallbackPoll = false
            var renewAtMs = 0L

            try {
                liveViewDecoder.reset()
                val res = lv.subscribe(
                    mask = Link.Event.SUB_UI or Link.Event.SUB_STATE,
                    gap100ms = 5,
                    flags = Link.Event.TEXTS,
                    renew = false,
                )
                if (res.dictVersion != LiveViewCodec.DICT_VERSION) {
                    appendLog(LogTag.SYS, "LiveView dict mismatch (${res.dictVersion}) — używam fallbacku UI")
                    useFallbackPoll = true
                    lv.unsubscribe()
                } else {
                    lastUiEventAtMs = System.currentTimeMillis()
                    renewAtMs = lastUiEventAtMs + LiveViewClient.RENEW_INTERVAL_MS
                    appendLog(LogTag.SYS, "SUBSCRIBE OK mask=0x${res.mask.toString(16)} dict=${res.dictVersion}")
                    _ui.update {
                        it.copy(
                            liveViewSubscribed = true,
                            liveViewStatus = LiveViewStatus.STREAMING,
                            liveViewError = null,
                        )
                    }
                    // If radio doesn't push initial frame right away, request one-shot UI readback
                    if (_ui.value.liveViewSnapshot == null) {
                        fetchUiFallbackOnce(lv)
                    }
                }
            } catch (t: Throwable) {
                appendLog(LogTag.ERR, "SUBSCRIBE nieudany (${t.message}) — przełączam na odczyt UI")
                useFallbackPoll = true
                _ui.update {
                    it.copy(
                        liveViewSubscribed = false,
                        liveViewStatus = LiveViewStatus.FALLBACK_POLL,
                        liveViewError = null,
                    )
                }
            }

            while (appInForeground && _ui.value.isConnected && _ui.value.sessionState == SessionState.READY && _ui.value.livePollingEnabled) {
                if (useFallbackPoll) {
                    val ok = fetchUiFallbackOnce(lv)
                    _ui.update {
                        it.copy(
                            liveViewStatus = if (ok) LiveViewStatus.FALLBACK_POLL else LiveViewStatus.ERROR,
                        )
                    }
                    kotlinx.coroutines.delay(_ui.value.liveIntervalMs.coerceIn(700L, 5_000L))
                } else {
                    val now = System.currentTimeMillis()
                    // Silent watchdog: request full state if radio stopped sending UI events
                    if (now - lastUiEventAtMs > LiveViewClient.UI_SILENT_TIMEOUT_MS) {
                        appendLog(LogTag.SYS, "LiveView silent >12 s — pełny resync SUBSCRIBE")
                        runCatching {
                            liveViewDecoder.reset()
                            lv.subscribe(
                                mask = Link.Event.SUB_UI or Link.Event.SUB_STATE,
                                gap100ms = 5,
                                flags = Link.Event.TEXTS,
                                renew = false,
                            )
                        }.onSuccess {
                            lastUiEventAtMs = System.currentTimeMillis()
                            renewAtMs = lastUiEventAtMs + LiveViewClient.RENEW_INTERVAL_MS
                            _ui.update { st ->
                                st.copy(
                                    liveViewStatus = LiveViewStatus.STREAMING,
                                    liveViewResyncs = st.liveViewResyncs + 1,
                                    liveViewError = null,
                                )
                            }
                        }.onFailure { err ->
                            _ui.update { st ->
                                st.copy(
                                    liveViewStatus = LiveViewStatus.RECONNECTING,
                                    liveViewError = err.message,
                                )
                            }
                        }
                    } else if (now >= renewAtMs) {
                        // Keep Ferrite subscription alive before 10 s expiration (LINK-46)
                        runCatching {
                            lv.subscribe(
                                mask = Link.Event.SUB_UI or Link.Event.SUB_STATE,
                                gap100ms = 5,
                                flags = Link.Event.TEXTS,
                                renew = true,
                            )
                        }.onSuccess {
                            renewAtMs = System.currentTimeMillis() + LiveViewClient.RENEW_INTERVAL_MS
                        }.onFailure { err ->
                            appendLog(LogTag.ERR, "SUBSCRIBE renew błąd: ${err.message}")
                            _ui.update { st ->
                                st.copy(
                                    liveViewStatus = LiveViewStatus.RECONNECTING,
                                    liveViewError = err.message,
                                )
                            }
                        }
                    }
                    kotlinx.coroutines.delay(1_000L)
                }
            }
        }
    }

    private suspend fun fetchUiFallbackOnce(lv: LiveViewClient): Boolean {
        return runCatching { lv.readUiReadback(what = 3) }
            .onSuccess { lines ->
                if (lines.isNotEmpty()) {
                    val snap = LiveViewParser.parse(lines)
                    val now = System.currentTimeMillis()
                    lastUiEventAtMs = now
                    _ui.update {
                        it.copy(
                            liveViewSnapshot = snap,
                            liveViewLastUpdateMs = now,
                            liveViewUpdates = it.liveViewUpdates + 1,
                            liveViewError = null,
                            liveBanner = null,
                        )
                    }
                }
            }
            .onFailure { t ->
                appendLog(LogTag.ERR, "UI readback fallback błąd: ${t.message}")
                _ui.update { it.copy(liveViewError = "Nie udało się odczytać ekranu: ${t.message}") }
            }
            .isSuccess
    }

    private fun triggerDebouncedResync() {
        val now = System.currentTimeMillis()
        if (now - lastResyncAtMs < LiveViewClient.RESYNC_DEBOUNCE_MS) return
        lastResyncAtMs = now
        val lv = activeLiveView ?: return
        if (!_ui.value.isConnected || _ui.value.sessionState != SessionState.READY) return
        viewModelScope.launch {
            runCatching {
                liveViewDecoder.reset()
                lv.subscribe(
                    mask = Link.Event.SUB_UI or Link.Event.SUB_STATE,
                    gap100ms = 5,
                    flags = Link.Event.TEXTS,
                    renew = false,
                )
            }.onSuccess {
                lastUiEventAtMs = System.currentTimeMillis()
                _ui.update {
                    it.copy(
                        liveViewResyncs = it.liveViewResyncs + 1,
                        liveViewStatus = LiveViewStatus.STREAMING,
                        liveViewError = null,
                    )
                }
            }
        }
    }

    fun stopLiveViewStream() {
        liveViewLoopJob?.cancel()
        liveViewLoopJob = null
        val lv = activeLiveView
        val wasSubscribed = _ui.value.liveViewSubscribed
        _ui.update {
            it.copy(
                liveViewSubscribed = false,
                liveViewStatus = when {
                    !it.isConnected -> LiveViewStatus.DISCONNECTED
                    !it.livePollingEnabled -> LiveViewStatus.PAUSED
                    else -> LiveViewStatus.PAUSED
                },
            )
        }
        if (lv != null && wasSubscribed && _ui.value.isConnected) {
            viewModelScope.launch { lv.unsubscribe() }
        }
    }

    fun refreshLiveViewFallback() {
        val lv = activeLiveView ?: return
        viewModelScope.launch { fetchUiFallbackOnce(lv) }
    }

    fun toggleLivePolling() {
        _ui.update { it.copy(livePollingEnabled = !it.livePollingEnabled) }
    }

    fun setLiveInterval(ms: Long) {
        _ui.update { it.copy(liveIntervalMs = ms.coerceIn(500L, 5_000L)) }
    }

    fun pollLiveStateOnce() {
        val ctrl = activeControl ?: return
        viewModelScope.launch {
            runCatching { ctrl.readState() }
                .onSuccess { snap -> _ui.update { it.copy(radioState = snap) } }
                .onFailure { t -> _ui.update { it.copy(liveBanner = "STATE błąd: ${t.message}") } }
        }
    }

    fun switchActiveSlot(slotIndex: Int) {
        val ctrl = activeControl ?: return
        viewModelScope.launch {
            runCatching {
                ctrl.setSlotActive(slotIndex)
                ctrl.readState()
            }.onSuccess { snap ->
                _ui.update { it.copy(radioState = snap, liveBanner = "Aktywny slot: ${listOf("A", "B", "C").getOrElse(slotIndex) { "?" }}") }
            }.onFailure { t ->
                _ui.update { it.copy(liveBanner = "SLOT błąd: ${t.message}") }
            }
        }
    }

    fun stepActiveSlot(steps: Int) {
        val ctrl = activeControl ?: return
        val slot = _ui.value.radioState?.activeSlot ?: 0
        viewModelScope.launch {
            runCatching {
                ctrl.stepSlot(slot, steps)
                ctrl.readState()
            }.onSuccess { snap ->
                _ui.update { it.copy(radioState = snap, liveBanner = "Krok $steps OK") }
            }.onFailure { t ->
                _ui.update { it.copy(liveBanner = "TUNE STEP błąd: ${t.message}") }
            }
        }
    }

    fun toggleSlotScan(enable: Boolean) {
        val ctrl = activeControl ?: return
        val slot = _ui.value.radioState?.activeSlot ?: 0
        viewModelScope.launch {
            runCatching { ctrl.setScan(slot, enable) }
                .onSuccess { _ui.update { it.copy(liveBanner = if (enable) "Skan uruchomiony." else "Skan zatrzymany.") } }
                .onFailure { t -> _ui.update { it.copy(liveBanner = "Skan błąd: ${t.message}") } }
        }
    }

    fun setActiveSlotFreq(freqHz: Long) {
        val ctrl = activeControl ?: return
        val slot = _ui.value.radioState?.activeSlot ?: 0
        viewModelScope.launch {
            runCatching {
                ctrl.setSlotFreq(slot, freqHz)
                ctrl.readState()
            }.onSuccess { snap ->
                _ui.update { it.copy(radioState = snap, liveBanner = "Ustawiono ${freqHz / 1_000_000.0} MHz") }
            }.onFailure { t ->
                _ui.update { it.copy(liveBanner = "SLOT FREQ błąd: ${t.message}") }
            }
        }
    }

    fun tuneActiveSlotChannel(uiChannelIndex: Int) {
        val ctrl = activeControl ?: return
        val slot = _ui.value.radioState?.activeSlot ?: 0
        viewModelScope.launch {
            runCatching {
                ctrl.tuneChannel(slot, uiChannelIndex)
                ctrl.readState()
            }.onSuccess { snap ->
                _ui.update { it.copy(radioState = snap, liveBanner = "Przełączono na kanał #$uiChannelIndex") }
            }.onFailure { t ->
                _ui.update { it.copy(liveBanner = "TUNE CH błąd: ${t.message}") }
            }
        }
    }

    fun setActiveSlotPower(power: PowerLevel) {
        val ctrl = activeControl ?: return
        val slot = _ui.value.radioState?.activeSlot ?: 0
        viewModelScope.launch {
            runCatching {
                ctrl.setSlotPower(slot, power)
                ctrl.readState()
            }.onSuccess { snap ->
                _ui.update { it.copy(radioState = snap, liveBanner = "Moc: ${power.name}") }
            }.onFailure { t ->
                _ui.update { it.copy(liveBanner = "POWER błąd: ${t.message}") }
            }
        }
    }

    fun setActiveSlotMode(mode: Modulation) {
        val ctrl = activeControl ?: return
        val slot = _ui.value.radioState?.activeSlot ?: 0
        viewModelScope.launch {
            runCatching {
                ctrl.setSlotMode(slot, mode)
                ctrl.readState()
            }.onSuccess { snap ->
                _ui.update { it.copy(radioState = snap, liveBanner = "Tryb: ${mode.name}") }
            }.onFailure { t ->
                _ui.update { it.copy(liveBanner = "MODE błąd: ${t.message}") }
            }
        }
    }

    fun toggleRemotePtt() {
        if (_ui.value.remotePttActive) {
            stopRemotePtt("PTT zwolnione.")
        } else {
            val ctrl = activeControl ?: run {
                _ui.update { it.copy(liveBanner = "Najpierw połącz się i wykonaj HELLO.") }
                return
            }
            val txCapable = (_ui.value.lastHello?.build?.and(0x03) ?: 0) != 0
            if (!txCapable) {
                _ui.update { it.copy(liveBanner = "Nadawanie PTT zablokowane: firmware nie zgłasza trybu TX.") }
                return
            }
            val slot = _ui.value.radioState?.activeSlot ?: 0
            viewModelScope.launch {
                runCatching { ctrl.pttOn(slot) }
                    .onSuccess {
                        val startedAt = System.currentTimeMillis()
                        _ui.update { it.copy(remotePttActive = true, remotePttElapsedSec = 0, liveBanner = "TX AKTYWNE (watchdog 30 s, keepalive 0.5 s)") }
                        pttKeepaliveJob?.cancel()
                        pttKeepaliveJob = viewModelScope.launch {
                            while (_ui.value.remotePttActive) {
                                kotlinx.coroutines.delay(RadioControlCodec.KeyPtt.KEEPALIVE_MS)
                                if (!_ui.value.remotePttActive) break
                                val elapsedMs = System.currentTimeMillis() - startedAt
                                if (elapsedMs >= RadioControlCodec.KeyPtt.MAX_TX_WATCHDOG_MS) {
                                    stopRemotePtt("Watchdog 30 s: automatyczne puszczenie PTT!")
                                    appendLog(LogTag.ERR, "PTT watchdog 30 s — auto OFF")
                                    break
                                }
                                _ui.update { it.copy(remotePttElapsedSec = (elapsedMs / 1000L).toInt()) }
                                runCatching { ctrl.pttAlive() }.onFailure { err ->
                                    stopRemotePtt("PTT zakończone przez radio: ${err.message}")
                                }
                            }
                        }
                    }
                    .onFailure { t ->
                        _ui.update { it.copy(remotePttActive = false, remotePttElapsedSec = 0, liveBanner = "PTT odmówione: ${t.message}") }
                    }
            }
        }
    }

    fun stopRemotePtt(reason: String = "PTT zwolnione.") {
        pttKeepaliveJob?.cancel()
        pttKeepaliveJob = null
        val ctrl = activeControl
        _ui.update { it.copy(remotePttActive = false, remotePttElapsedSec = 0, liveBanner = reason) }
        if (ctrl != null) {
            viewModelScope.launch { runCatching { ctrl.pttOff() } }
        }
    }

    fun pressRadioKey(
        key: RadioControlCodec.RadioKey,
        action: RadioControlCodec.KeyAction = RadioControlCodec.KeyAction.SHORT,
    ) {
        val ctrl = activeControl ?: run {
            _ui.update { it.copy(liveBanner = "Najpierw połącz się z radiem.") }
            return
        }
        viewModelScope.launch {
            runCatching {
                ctrl.pressKey(key, action)
                if (!_ui.value.liveViewSubscribed) ctrl.readState() else null
            }.onSuccess { snap ->
                appendLog(LogTag.SYS, "KEY ${key.label} (${action.name}) OK")
                _ui.update {
                    it.copy(
                        radioState = snap ?: it.radioState,
                        lastPressedKey = "${key.label} (${action.name})",
                        liveBanner = null,
                    )
                }
            }.onFailure { t ->
                appendLog(LogTag.ERR, "KEY ${key.label} błąd: ${t.message}")
                _ui.update { it.copy(liveBanner = "Klawisz ${key.label}: ${t.message}") }
            }
        }
    }

    fun turnRadioKnob(steps: Int) {
        val ctrl = activeControl ?: return
        viewModelScope.launch {
            runCatching {
                ctrl.turnKnob(steps)
                if (!_ui.value.liveViewSubscribed) ctrl.readState() else null
            }.onSuccess { snap ->
                _ui.update { it.copy(radioState = snap ?: it.radioState, lastPressedKey = "Pokrętło ${if (steps > 0) "+" else ""}$steps") }
            }.onFailure { t ->
                _ui.update { it.copy(liveBanner = "Pokrętło: ${t.message}") }
            }
        }
    }

    fun setActiveSlotQuiet(mode: Int) {
        val ctrl = activeControl ?: return
        val slot = _ui.value.radioState?.activeSlot ?: 0
        viewModelScope.launch {
            runCatching {
                ctrl.setSlotQuiet(slot, mode)
                ctrl.readState()
            }.onSuccess { snap ->
                val label = when (mode) { 0 -> "ON"; 1 -> "MUTE"; else -> "OFF" }
                _ui.update { it.copy(radioState = snap, liveBanner = "Slot: $label") }
            }.onFailure { t ->
                _ui.update { it.copy(liveBanner = "Mute/Quiet: ${t.message}") }
            }
        }
    }

    fun startRangeQuickScan(startHz: Long, endHz: Long, stepHz: Long) {
        val ctrl = activeControl ?: return
        val slot = _ui.value.radioState?.activeSlot ?: 0
        viewModelScope.launch {
            runCatching {
                ctrl.setSlotFreq(slot, startHz)
                ctrl.setScan(slot, true)
            }.onSuccess {
                appendLog(LogTag.SYS, "Szybki skaner zakresu start: ${startHz / 1e6}-${endHz / 1e6} MHz (step ${stepHz / 1000} kHz)")
                _ui.update { it.copy(liveBanner = "Skan zakresu uruchomiony od ${startHz / 1e6} MHz.") }
            }.onFailure { t ->
                _ui.update { it.copy(liveBanner = "Błąd skanera: ${t.message}") }
            }
        }
    }

    fun refreshEnvironment() {
        val ctx = getApplication<Application>().applicationContext
        _ui.update {
            it.copy(
                hasBlePermission = ctx.hasBlePermissions(),
                bluetoothEnabled = scanner.isBluetoothEnabled(),
            )
        }
    }

    fun setMode(mode: TransportMode) {
        if (_ui.value.mode == mode) return
        stopScan()
        if (_ui.value.isConnected || activeSession != null) {
            disconnect()
        }
        _ui.update {
            it.copy(
                mode = mode,
                selectedRssi = if (mode == TransportMode.MOCK) null else it.selectedRssi,
                statusBanner = if (mode == TransportMode.MOCK) {
                    "Tryb Mock aktywny (PIN mock: 1234)"
                } else {
                    "Tryb BLE aktywny (GATT FFE0/FFE1)"
                },
            )
        }
        appendLog(LogTag.SYS, "Zmieniono transport na $mode")
    }

    fun setFf31Unlock(enabled: Boolean) {
        _ui.update { it.copy(enableFf31Unlock = enabled) }
        appendLog(
            LogTag.BLE,
            "Flaga FF31 unlock = $enabled (wymaga ponownego połączenia BLE, by zadziałała).",
        )
    }

    fun setShowAllBleDevices(showAll: Boolean) {
        _ui.update { it.copy(showAllBleDevices = showAll) }
        appendLog(LogTag.BLE, "Filtr skanu BLE: ${if (showAll) "pokazuj wszystkie" else "tylko radia / FFE0/FFE1"}")
    }

    fun setMockRequirePin(required: Boolean) {
        _ui.update { it.copy(mockRequirePin = required) }
        mockResponder.reset()
        appendLog(LogTag.SYS, "Mock PIN lock = $required (PIN=1234)")
    }

    fun setMockSimulateMismatch(enabled: Boolean) {
        _ui.update { it.copy(mockSimulateMismatch = enabled) }
        appendLog(LogTag.SYS, "Mock symulacja rozbieżności read-back verify = $enabled")
    }

    fun setPinInput(value: String) {
        val filtered = value.filter { it in '0'..'9' }.take(6)
        _ui.update { it.copy(pinInput = filtered) }
    }

    fun selectDevice(address: String) {
        val rssi = _ui.value.devices.firstOrNull { it.address == address }?.rssi
        _ui.update { it.copy(selectedAddress = address, selectedRssi = rssi) }
        appendLog(LogTag.BLE, "Wybrano urządzenie: $address (RSSI=${rssi ?: "?"} dBm)")
    }

    fun startScan() {
        refreshEnvironment()
        val ctx = getApplication<Application>().applicationContext
        if (!ctx.hasBlePermissions()) {
            appendLog(LogTag.ERR, "Brak uprawnień BLUETOOTH_SCAN / BLUETOOTH_CONNECT.")
            _ui.update { it.copy(statusBanner = "Wymagane uprawnienia Bluetooth (Android 12+).") }
            return
        }
        if (!scanner.isBluetoothEnabled()) {
            appendLog(LogTag.ERR, "Bluetooth jest wyłączony.")
            _ui.update { it.copy(statusBanner = "Włącz Bluetooth na urządzeniu.") }
            return
        }
        _ui.update { it.copy(devices = emptyList(), isScanning = true, statusBanner = "Skanowanie BLE...") }
        val started = scanner.startScan(
            onUpdate = { list ->
                _ui.update { st ->
                    val updatedRssi = st.selectedAddress?.let { sel -> list.firstOrNull { it.address == sel }?.rssi }
                        ?: st.selectedRssi
                    st.copy(devices = list, selectedRssi = updatedRssi)
                }
            },
            onError = { code ->
                appendLog(LogTag.ERR, "onScanFailed errorCode=$code")
                _ui.update { it.copy(isScanning = false, statusBanner = "Błąd skanu BLE (kod $code).") }
            },
        )
        if (!started) {
            appendLog(LogTag.ERR, "Nie udało się uruchomić skanu BLE.")
            _ui.update { it.copy(isScanning = false, statusBanner = "Nie można uruchomić skanu BLE.") }
        } else {
            appendLog(LogTag.BLE, "Skan BLE uruchomiony (LOW_LATENCY)")
        }
    }

    fun stopScan() {
        if (!_ui.value.isScanning) return
        scanner.stopScan()
        _ui.update { it.copy(isScanning = false) }
        appendLog(LogTag.BLE, "Skan BLE zatrzymany")
    }

    fun connect() {
        val snapshot = _ui.value
        if (snapshot.isBusy) return
        stopScan()
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true, statusBanner = "Łączenie...") }
            closeCurrentSession()
            try {
                val baseTransport: RadioTransport = when (snapshot.mode) {
                    TransportMode.MOCK -> {
                        mockResponder.reset()
                        val mock = MockTransport(responder = { bytes -> mockResponder.handle(bytes) })
                        mockResponder.onPushEvent = { bytes -> mock.emitIncoming(bytes) }
                        mock
                    }
                    TransportMode.BLE -> {
                        val addr = snapshot.selectedAddress
                            ?: error("Wybierz najpierw urządzenie BLE z listy.")
                        val device = scanner.getRemoteDevice(addr)
                            ?: error("Nie można uzyskać obiektu BluetoothDevice dla $addr.")
                        val ble = BleGattTransport(
                            context = getApplication<Application>().applicationContext,
                            device = device,
                            config = BleConfig(
                                chunkSize = Link.BLE_CHUNK,
                                paceMs = Link.BLE_PACE_MS,
                                enableFf31Unlock = snapshot.enableFf31Unlock,
                                autoReconnect = snapshot.prefs.autoReconnectEnabled,
                            ),
                            onLog = { msg -> appendLog(LogTag.BLE, msg) },
                        )
                        activeBleTransport = ble
                        bleStateJob = viewModelScope.launch {
                            var prevState = BleLinkState.DISCONNECTED
                            ble.linkState.collect { st ->
                                val connected = st == BleLinkState.CONNECTED
                                if (!connected && _ui.value.remotePttActive) {
                                    stopRemotePtt("Rozłączono BLE — PTT automatycznie zwolnione.")
                                }
                                if (st == BleLinkState.RECONNECTING) {
                                    liveViewLoopJob?.cancel()
                                    liveViewLoopJob = null
                                    showToast("Połączenie przerwane — ponowne łączenie…")
                                    _ui.update {
                                        it.copy(
                                            liveViewSubscribed = false,
                                            liveViewStatus = LiveViewStatus.RECONNECTING,
                                        )
                                    }
                                }
                                val sess = activeSession
                                _ui.update {
                                    it.copy(
                                        bleLinkState = st,
                                        isConnected = connected,
                                        liveViewSubscribed = if (connected) it.liveViewSubscribed else false,
                                        currentRate = ble.currentRate,
                                        sessionState = sess?.state ?: it.sessionState,
                                    )
                                }
                                // Auto re-HELLO after GATT auto-reconnect (fixes stuck IDLE session!)
                                if (prevState == BleLinkState.RECONNECTING && connected && hadConnectedSession) {
                                    showToast("Połączono ponownie — odnawianie sesji…")
                                    sendHello(autoAfterConnect = true)
                                }
                                prevState = st
                            }
                        }
                        ble
                    }
                }

                val loggingTransport = LoggingTransport(
                    delegate = baseTransport,
                    onLog = { tag, msg -> appendLog(tag, msg) },
                    onBytesTx = { count ->
                        val now = System.currentTimeMillis()
                        val pace = activeBleTransport?.currentPaceMs
                        _ui.update {
                            it.copy(
                                commMetrics = it.commMetrics.copy(
                                    txBytes = it.commMetrics.txBytes + count,
                                    txFrames = it.commMetrics.txFrames + 1,
                                    lastWriteAtMs = now,
                                    currentBlePaceMs = pace,
                                ),
                            )
                        }
                    },
                    onBytesRx = { count ->
                        val now = System.currentTimeMillis()
                        _ui.update {
                            it.copy(
                                commMetrics = it.commMetrics.copy(
                                    rxBytes = it.commMetrics.rxBytes + count,
                                    rxFrames = it.commMetrics.rxFrames + 1,
                                    lastReadAtMs = now,
                                ),
                            )
                        }
                    },
                    onError = {
                        _ui.update {
                            it.copy(commMetrics = it.commMetrics.copy(errorCount = it.commMetrics.errorCount + 1))
                        }
                    },
                )
                val session = FerriteSession(
                    transport = loggingTransport,
                    scope = viewModelScope,
                    config = SessionConfig(
                        // Reliable BLE deadlines with automatic retries for steady reads/writes.
                        defaultTimeoutMs = if (snapshot.mode == TransportMode.BLE) 10_000 else 2_500,
                        maxRetries = if (snapshot.mode == TransportMode.BLE) 3 else 2,
                        busyBackoffMs = 200,
                        pendingBackoffMs = 300,
                    ),
                )
                val repo = RadioRepository(
                    session = session,
                    isBle = true, // MVP BLE-only guards active even in Mock so UI behavior matches hardware
                    helloInfoProvider = { _ui.value.lastHello },
                    onDiagnosticLog = { msg -> appendLog(LogTag.SYS, msg) },
                )
                activeTransport = loggingTransport
                activeSession = session
                activeRepo = repo
                activeAprs = AprsClient(session)
                activeControl = RadioControlClient(session)
                activeLiveView = LiveViewClient(session)
                liveViewDecoder.reset()
                session.start()
                loggingTransport.connect()

                _ui.update {
                    it.copy(
                        isConnected = true,
                        isBusy = false,
                        bleLinkState = if (snapshot.mode == TransportMode.MOCK) {
                            BleLinkState.CONNECTED
                        } else {
                            activeBleTransport?.linkState?.value ?: BleLinkState.CONNECTED
                        },
                        sessionState = session.state,
                        currentRate = activeBleTransport?.currentRate ?: Link.BT_BAUD_DEFAULT,
                        lastHello = null,
                        radioInfo = null,
                        radioState = null,
                        radioClock = null,
                        liveViewSnapshot = null,
                        liveViewError = null,
                        lastAuthStatus = null,
                        statusBanner = "Połączono (${snapshot.mode}). Inicjalizacja sesji HELLO…",
                    )
                }
                hadConnectedSession = true
                startSessionWatcher(session)
                // Automatic HELLO + INFO handshake right after link opens
                sendHello(autoAfterConnect = true)
            } catch (t: Throwable) {
                appendLog(LogTag.ERR, "Błąd połączenia: ${t.message ?: t::class.simpleName}")
                closeCurrentSession()
                _ui.update {
                    it.copy(
                        isBusy = false,
                        isConnected = false,
                        bleLinkState = BleLinkState.DISCONNECTED,
                        sessionState = SessionState.CLOSED,
                        statusBanner = "Błąd połączenia: ${t.message}",
                    )
                }
            }
        }
    }

    private fun startSessionWatcher(session: FerriteSession) {
        stateSyncJob?.cancel()
        stateSyncJob = viewModelScope.launch {
            session.events.collect { ev ->
                val kind = ev.payload.getOrNull(0)?.toInt()?.and(0xFF)
                when {
                    kind == Link.Event.UI && ev.payload.size > 1 -> {
                        val body = ev.payload.copyOfRange(1, ev.payload.size)
                        when (val res = liveViewDecoder.applyEvent(body)) {
                            is LiveViewApplyResult.Applied -> {
                                val now = System.currentTimeMillis()
                                lastUiEventAtMs = now
                                val snap = LiveViewParser.parse(res.lines, seq = res.seq)
                                _ui.update {
                                    it.copy(
                                        liveViewSnapshot = snap,
                                        liveViewStatus = LiveViewStatus.STREAMING,
                                        liveViewLastUpdateMs = now,
                                        liveViewUpdates = it.liveViewUpdates + 1,
                                        liveViewError = null,
                                    )
                                }
                            }
                            is LiveViewApplyResult.Resync -> {
                                appendLog(LogTag.SYS, "LiveView resync (${res.reason})")
                            }
                        }
                    }
                    kind == Link.Event.STATE && ev.payload.size > 1 -> {
                        val deltaBody = ev.payload.copyOfRange(1, ev.payload.size)
                        val merged = RadioControlCodec.mergeStateDelta(lastRawStateBytes, deltaBody)
                        if (merged != null) {
                            lastRawStateBytes = merged
                            runCatching { RadioControlCodec.decodeState(merged) }
                                .onSuccess { snap -> _ui.update { it.copy(radioState = snap) } }
                        } else {
                            // Need full STATE record (no baseline yet or truncated delta)
                            pollLiveStateOnce()
                        }
                    }
                    else -> {
                        appendLog(LogTag.RX, "EVENT type=0x${ev.type.toString(16)} seq=${ev.seq} len=${ev.payload.size}")
                    }
                }
            }
        }
    }

    fun disconnect() {
        activeTxJob?.cancel()
        activeTxJob = null
        hadConnectedSession = false
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true) }
            closeCurrentSession()
            _ui.update {
                it.copy(
                    isBusy = false,
                    isConnected = false,
                    bleLinkState = BleLinkState.DISCONNECTED,
                    sessionState = SessionState.CLOSED,
                    currentRate = Link.BT_BAUD_DEFAULT,
                    lastHello = null,
                    radioInfo = null,
                    radioState = null,
                    radioClock = null,
                    liveViewSnapshot = null,
                    liveViewStatus = LiveViewStatus.DISCONNECTED,
                    liveViewSubscribed = false,
                    liveViewError = null,
                    lastAuthStatus = null,
                    statusBanner = "Rozłączono.",
                )
            }
            showToast("Rozłączono z radiem")
        }
    }

    fun sendHello(autoAfterConnect: Boolean = false) {
        val session = activeSession ?: run {
            appendLog(LogTag.ERR, "Najpierw połącz się z radiem lub Mock.")
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true, statusBanner = "Wysyłanie HELLO (wantLz=false)...") }
            try {
                val res = session.hello(clientName = "rt950pro-android", wantLz = false)
                val info = buildString {
                    append("HELLO ${res.status}")
                    res.version?.let { append(" ver=$it") }
                    res.build?.let { append(" build=0x${it.toString(16)}") }
                    append(" caps=0x${res.caps.toString(16)}")
                    res.authorised?.let { append(" auth=$it") }
                    if (res.layoutOwn != null || res.layoutFound != null) {
                        append(" layout=${res.layoutOwn ?: "?"}/${res.layoutFound ?: "?"}")
                    }
                    res.listsGen?.let { append(" listsGen=$it") }
                }
                appendLog(LogTag.SYS, info)
                val banner = when (session.state) {
                    SessionState.NEEDS_AUTH -> "Wymagany PIN (AUTH). Wpisz 4–6 cyfr."
                    SessionState.READY -> "Połączono i gotowe (READY)."
                    else -> "HELLO -> ${res.status}"
                }
                val snap = _ui.value
                val devName = if (snap.mode == TransportMode.BLE) {
                    snap.devices.firstOrNull { it.address == snap.selectedAddress }?.name
                        ?: snap.prefs.lastDeviceName
                } else "Ferrite Mock"
                appPrefs.saveLastDevice(
                    address = if (snap.mode == TransportMode.BLE) snap.selectedAddress.orEmpty() else "MOCK",
                    name = devName,
                    rssi = snap.selectedRssi,
                    firmware = res.version,
                    mode = snap.mode.name,
                )
                _ui.update {
                    it.copy(
                        isBusy = false,
                        lastHello = res,
                        sessionState = session.state,
                        statusBanner = banner,
                        prefs = appPrefs.load(),
                    )
                }
                if (session.state == SessionState.READY) {
                    val ble = activeBleTransport
                    if (snap.mode == TransportMode.BLE && snap.enableFf31Unlock && ble?.hasFf31 == true) {
                        val fast = runCatching { session.negotiateBaud(Link.BT_BAUD_FAST) }.getOrDefault(false)
                        val rate = ble.currentRate
                        _ui.update { it.copy(currentRate = rate) }
                        appendLog(LogTag.BLE, if (fast) "Automatic BLE baud: 115200 bps (FF31 available)." else "FF31 high-speed negotiation failed; using 9600 bps.")
                    }
                    if (autoAfterConnect) {
                        showToast("Session ready (${res.version ?: "Ferrite"}) — reading radio data")
                    }
                    readAllOnConnect()
                } else if (session.state == SessionState.NEEDS_AUTH && autoAfterConnect) {
                    showToast("Radio requires PIN (AUTH)")
                }
            } catch (t: Throwable) {
                val detail = t.message ?: t::class.simpleName ?: "Unknown error"
                val hint = when {
                    detail.contains("FFE1 not ready", ignoreCase = true) || detail.contains("BLE link not connected", ignoreCase = true) ->
                        "BLE setup ended before FFE1 was ready. Reconnect and check the radio's BLE/Ferrite firmware."
                    t is LinkTimeoutException ->
                        "No Ferrite Link HELLO reply. Confirm Ferrite firmware and BLE data mode."
                    else -> "HELLO failed: $detail"
                }
                appendLog(LogTag.ERR, hint)
                _ui.update {
                    it.copy(
                        isBusy = false,
                        sessionState = session.state,
                        statusBanner = hint,
                    )
                }
            }
        }
    }

    fun sendAuth() {
        val session = activeSession ?: return
        val pin = _ui.value.pinInput
        if (pin.length !in 4..6) {
            appendLog(LogTag.ERR, "PIN must be 4-6 ASCII digits.")
            _ui.update { it.copy(statusBanner = "PIN must be 4-6 digits.") }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true, pinInput = "", statusBanner = "Autoryzacja PIN...") }
            try {
                val frame = session.auth(pin)
                val st = frame.status ?: Status.BAD_FRAME
                appendLog(LogTag.SYS, "AUTH -> $st (state=${session.state})")
                _ui.update {
                    it.copy(
                        isBusy = false,
                        lastAuthStatus = st,
                        sessionState = session.state,
                        statusBanner = if (st == Status.OK) {
                            "Autoryzacja OK (READY)."
                        } else {
                            when (st) {
                                Status.REFUSED -> "Nieprawidłowy PIN (błędne próby liczą się do blokady radia)."
                                Status.BUSY -> "Radio chwilowo zablokowane po błędnych próbach PIN."
                                else -> "AUTH odrzucone: $st"
                            }
                        },
                    )
                }
                if (st == Status.OK) {
                    refreshDeviceInfo()
                    showToast("PIN accepted — session READY")
                }
            } catch (t: Throwable) {
                appendLog(LogTag.ERR, "AUTH błąd: ${t.message ?: t::class.simpleName}")
                _ui.update {
                    it.copy(
                        isBusy = false,
                        sessionState = session.state,
                        statusBanner = "Błąd AUTH: ${t.message}",
                    )
                }
            }
        }
    }

    fun requestBaud(rate: Int) {
        val session = activeSession ?: return
        if (rate !in Link.BT_RATES) {
            appendLog(LogTag.ERR, "Unsupported BT baud rate: $rate")
            return
        }
        if (rate == Link.BT_BAUD_FAST && !_ui.value.enableFf31Unlock) {
            val msg = "115200 bps requires enabling the FF31 unlock flag (off by default)."
            appendLog(LogTag.ERR, msg)
            _ui.update { it.copy(statusBanner = msg) }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true, statusBanner = "Negotiating $rate bps (BAUD -> transport)...") }
            val ok = runCatching { session.negotiateBaud(rate) }.getOrElse {
                appendLog(LogTag.ERR, "negotiateBaud($rate) error: ${it.message}")
                false
            }
            val current = activeBleTransport?.currentRate ?: Link.BT_BAUD_DEFAULT
            val mtu = activeBleTransport?.negotiatedMtu
            val chunk = activeBleTransport?.currentChunkSize
            _ui.update {
                it.copy(
                    isBusy = false,
                    currentRate = current,
                    commMetrics = it.commMetrics.copy(negotiatedMtu = mtu, currentChunkSize = chunk),
                    statusBanner = if (ok) "BT baud rate active: $current bps" else "Failed to switch to $rate bps; staying at $current bps.",
                )
            }
            showToast(if (ok) "Baud rate: $current bps" else "Baud switch failed (reverted)")
        }
    }

    fun notifyUnsupportedBtFeature(feature: String) {
        val msg = runCatching {
            val repo = activeRepo
            if (repo != null) {
                when (feature) {
                    "AUDIO" -> repo.requestAudioOverBt()
                    "STOCK_RESTORE" -> repo.requestStockRestoreOverBt()
                    else -> error("$feature niedostępne na BT w MVP.")
                }
            } else {
                when (feature) {
                    "AUDIO" -> "AUDIO (0x56–0x58) jest zablokowane na Bluetooth LE (limit przepustowości BT513 / poza MVP BLE)."
                    "STOCK_RESTORE" -> "STOCK_RESTORE (0x60) jest zablokowane na Bluetooth LE ze względów bezpieczeństwa (wymaga połączenia kablowego)."
                    else -> "$feature niedostępne na BT w MVP."
                }
            }
        }.exceptionOrNull()?.message ?: "$feature zablokowane."
        appendLog(LogTag.ERR, msg)
        _ui.update { it.copy(statusBanner = msg, channelsBanner = msg) }
    }

    // --- Channels & Zones management ---

    fun selectZone(zoneId: Int?) {
        _ui.update { it.copy(selectedZoneId = zoneId) }
    }

    fun setSearchQuery(query: String) {
        _ui.update { it.copy(searchQuery = query) }
    }

    fun setChannelSortMode(mode: ChannelSortMode) {
        _ui.update { it.copy(channelSortMode = mode) }
    }

    private fun pushUndoSnapshot(label: String = "Edit") {
        val cur = _ui.value
        if (undoStack.size >= 40) undoStack.removeFirst()
        undoStack.addLast(HistoryEntry(label, System.currentTimeMillis(), RadioCodeplug(cur.channels, cur.zones)))
        redoStack.clear()
    }

    private fun refreshHistoryLabels(st: ConnectionUiState): ConnectionUiState =
        st.copy(
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            undoHistoryLabels = undoStack.takeLast(12).asReversed().map { it.label },
        )

    fun setChannelFilter(filter: ChannelFilterFlag) {
        _ui.update { it.copy(channelFilter = filter) }
    }

    fun toggleVisibleColumn(col: ChannelColumn) {
        _ui.update { st ->
            val next = if (col in st.visibleColumns) st.visibleColumns - col else st.visibleColumns + col
            st.copy(visibleColumns = next)
        }
    }

    fun copyChannelSettings(index: Int) {
        val ch = _ui.value.channels.firstOrNull { it.index == index } ?: return
        _ui.update { it.copy(copiedChannelSettings = ch) }
        showToast("Copied settings from #$index (${ch.name})")
    }

    fun pasteSettingsToSelected() {
        val src = _ui.value.copiedChannelSettings ?: run {
            showToast("Copy a channel's settings first")
            return
        }
        val sel = _ui.value.selectedChannelIndices
        if (sel.isEmpty()) return
        pushUndoSnapshot("Paste settings (${sel.size} ch)")
        _ui.update { st ->
            val updated = st.channels.map { ch ->
                if (ch.index in sel) {
                    ch.copy(
                        power = src.power,
                        modulation = src.modulation,
                        rxTone = src.rxTone,
                        txTone = src.txTone,
                        step = src.step,
                        squelch = src.squelch,
                        busyLockout = src.busyLockout,
                        scanSkip = src.scanSkip,
                    ).normalized()
                } else ch
            }
            refreshHistoryLabels(
                st.copy(
                    channels = updated,
                    unsavedChannelChanges = countUnsaved(updated, st.zones),
                    channelsBanner = "Pasted settings from #${src.index} onto ${sel.size} channel(s).",
                ),
            )
        }
        showToast("Pasted settings to ${sel.size} ch")
    }

    fun bulkUpdateScanSkip(skip: Boolean) {
        val sel = _ui.value.selectedChannelIndices
        if (sel.isEmpty()) return
        pushUndoSnapshot("Bulk scan-skip (${sel.size} ch)")
        _ui.update { st ->
            val updated = st.channels.map { if (it.index in sel) it.copy(scanSkip = skip) else it }
            refreshHistoryLabels(
                st.copy(
                    channels = updated,
                    unsavedChannelChanges = countUnsaved(updated, st.zones),
                    channelsBanner = "Set scanSkip=$skip for ${sel.size} channel(s).",
                ),
            )
        }
    }

    fun bulkUpdateTones(rxTone: SquelchTone, txTone: SquelchTone) {
        val sel = _ui.value.selectedChannelIndices
        if (sel.isEmpty()) return
        pushUndoSnapshot("Bulk tone (${sel.size} ch)")
        _ui.update { st ->
            val updated = st.channels.map { if (it.index in sel) it.copy(rxTone = rxTone, txTone = txTone) else it }
            refreshHistoryLabels(
                st.copy(
                    channels = updated,
                    unsavedChannelChanges = countUnsaved(updated, st.zones),
                    channelsBanner = "Updated CTCSS/DCS tones for ${sel.size} channel(s).",
                ),
            )
        }
    }

    fun generateChannels(spec: ChannelGenerator.Spec): String {
        val res = ChannelGenerator.generate(spec, _ui.value.channels)
        if (res.error != null) return res.error!!
        if (res.generated.isEmpty()) return "No new channels generated (${res.skippedDuplicates} duplicates skipped)."
        val currentTotal = _ui.value.channels.size
        val remainingSlots = (ChannelRecord.MAX_INDEX - currentTotal).coerceAtLeast(0)
        if (remainingSlots == 0) {
            val msg = "Hard limit reached: max ${ChannelRecord.MAX_INDEX} channels."
            showToast(msg)
            return msg
        }
        val accepted = res.generated.take(remainingSlots)
        val dropped = res.generated.size - accepted.size
        pushUndoSnapshot("Generate ${accepted.size} channels")
        _ui.update { st ->
            val merged = (st.channels + accepted).sortedBy { it.index }
            val hydrated = RadioRepository.hydrateZoneMembership(merged, st.zones)
            refreshHistoryLabels(
                st.copy(
                    channels = hydrated.channels,
                    zones = hydrated.zones,
                    unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                    channelsBanner = "Generated ${accepted.size} channel(s)" +
                        (if (dropped > 0) " ($dropped dropped: ${ChannelRecord.MAX_INDEX} ch limit)" else "") +
                        " (${res.skippedDuplicates} duplicates skipped).",
                ),
            )
        }
        showToast("Generated ${accepted.size} channels")
        return "Generated ${accepted.size} channels" +
            (if (dropped > 0) " ($dropped capped at ${ChannelRecord.MAX_INDEX})" else "") +
            " (${res.skippedDuplicates} duplicates skipped)."
    }

    fun bulkRemoveChannelsFromZone(indices: Set<Int>, zoneId: Int) {
        if (indices.isEmpty()) return
        pushUndoSnapshot("Unassign ${indices.size} ch from Z$zoneId")
        _ui.update { st ->
            val updated = st.channels.map { ch ->
                if (ch.index in indices) ch.copy(zoneIds = ch.zoneIds - zoneId) else ch
            }
            val hydrated = RadioRepository.hydrateZoneMembership(updated, st.zones)
            refreshHistoryLabels(
                st.copy(
                    channels = hydrated.channels,
                    zones = hydrated.zones,
                    unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                ),
            )
        }
        showToast("Removed ${indices.size} channel(s) from Zone $zoneId")
    }

    fun exportSelectedCsvString(): String =
        CodeplugIo.exportSelectedCsv(RadioCodeplug(_ui.value.channels, _ui.value.zones), _ui.value.selectedChannelIndices)

    fun exportSelectedJsonString(): String =
        CodeplugIo.exportSelectedJson(RadioCodeplug(_ui.value.channels, _ui.value.zones), _ui.value.selectedChannelIndices)

    fun importFromTextWithStrategy(raw: String, isJson: Boolean, strategy: ImportConflictStrategy?) {
        val t0 = System.currentTimeMillis()
        val result = if (isJson) CodeplugIo.importJson(raw) else CodeplugIo.importCsv(raw)
        val durMs = System.currentTimeMillis() - t0
        val rawCp = result.codeplug
        val cappedChannels = rawCp.channels.take(ChannelRecord.MAX_INDEX)
        val cappedZones = rawCp.zones.take(ZoneRecord.MAX_ID)
        val cp = if (cappedChannels.size < rawCp.channels.size || cappedZones.size < rawCp.zones.size) {
            RadioRepository.hydrateZoneMembership(cappedChannels, cappedZones)
        } else rawCp
        val wasCapped = cappedChannels.size < rawCp.channels.size || cappedZones.size < rawCp.zones.size
        if (cp.channels.isEmpty() && result.hasErrors) {
            _ui.update {
                it.copy(
                    lastImportErrors = result.errors,
                    channelsBanner = "Import failed with ${result.errors.size} error(s).",
                )
            }
            return
        }
        recordAutoBackup("Before import (${cp.channels.size} ch)")
        pushUndoSnapshot("Import ${if (isJson) "JSON" else "CSV"} (${cp.channels.size} ch)")
        if (strategy == null) {
            _ui.update {
                refreshHistoryLabels(
                    it.copy(
                        channels = cp.channels,
                        zones = if (cp.zones.isNotEmpty()) cp.zones else it.zones,
                        selectedZoneId = null,
                        lastImportErrors = result.errors,
                        commMetrics = it.commMetrics.copy(lastImportDurationMs = durMs),
                        unsavedChannelChanges = countUnsaved(cp.channels, if (cp.zones.isNotEmpty()) cp.zones else it.zones),
                        channelsBanner = "Imported ${cp.channels.size} channels (${durMs} ms, errors=${result.errors.size})" +
                            (if (wasCapped) " [hard-capped at ${ChannelRecord.MAX_INDEX} ch / ${ZoneRecord.MAX_ID} z]" else "") + ".",
                    ),
                )
            }
        } else {
            val existing = RadioCodeplug(_ui.value.channels, _ui.value.zones)
            val report = CodeplugIo.mergeCodeplugs(existing, cp, strategy)
            val mergedCh = report.codeplug.channels.take(ChannelRecord.MAX_INDEX)
            val mergedZ = report.codeplug.zones.take(ZoneRecord.MAX_ID)
            _ui.update {
                refreshHistoryLabels(
                    it.copy(
                        channels = mergedCh,
                        zones = mergedZ,
                        lastImportErrors = result.errors,
                        commMetrics = it.commMetrics.copy(lastImportDurationMs = durMs),
                        unsavedChannelChanges = countUnsaved(mergedCh, mergedZ),
                        channelsBanner = "Merged: +${report.added} added, ~${report.overwritten} overwritten, ${report.skipped} skipped, ${report.renumbered} renumbered (${durMs} ms).",
                    ),
                )
            }
        }
        appendLog(
            if (result.hasErrors) LogTag.ERR else LogTag.SYS,
            "Import ${if (isJson) "JSON" else "CSV"}: ch=${cp.channels.size}, zones=${cp.zones.size}, errors=${result.errors.size}, ${durMs}ms",
        )
    }

    private fun countUnsaved(channels: List<ChannelRecord>, zones: List<ZoneRecord>): Int {
        val base = savedBaseline ?: return if (channels.isEmpty() && zones.isEmpty()) 0 else channels.size
        val baseCh = base.channels.associateBy { it.index }
        val curCh = channels.associateBy { it.index }
        val added = (curCh.keys - baseCh.keys).size
        val removed = (baseCh.keys - curCh.keys).size
        val modified = (curCh.keys intersect baseCh.keys).count { idx ->
            val b = baseCh[idx]?.normalized() ?: return@count false
            val c = curCh[idx]?.normalized() ?: return@count false
            RadioRepository.diffChannels(b, c).isNotEmpty()
        }
        val zoneDiff = if (base.zones.map { it.id to it.name } != zones.map { it.id to it.name }) 1 else 0
        return added + removed + modified + zoneDiff
    }

    private fun recordAutoBackup(reason: String) {
        val st = _ui.value
        if (st.channels.isEmpty() && st.zones.isEmpty()) return
        val json = RadioBackupIo.exportJson(currentBackup())
        val entry = AutoBackupEntry(
            id = System.currentTimeMillis(),
            timestampMs = System.currentTimeMillis(),
            reason = reason,
            channelCount = st.channels.size,
            zoneCount = st.zones.size,
            json = json,
        )
        backupStore.save(reason, json, st.channels.size, st.zones.size, isAuto = true)
        _ui.update {
            it.copy(
                autoBackups = (listOf(entry) + it.autoBackups).take(10),
                savedBackups = backupStore.list(),
            )
        }
    }

    fun createNamedBackup(name: String, notes: String = "") {
        val st = _ui.value
        val json = RadioBackupIo.exportJson(currentBackup())
        backupStore.save(
            name = name,
            jsonPayload = json,
            channelCount = st.channels.size,
            zoneCount = st.zones.size,
            isAuto = false,
            aprsCallsign = st.aprsProfile.callsign,
            notes = notes,
        )
        _ui.update { it.copy(savedBackups = backupStore.list()) }
        showToast("Backup saved: $name")
    }

    fun renameSavedBackup(id: String, newName: String) {
        _ui.update { it.copy(savedBackups = backupStore.rename(id, newName)) }
    }

    fun updateSavedBackupNotes(id: String, notes: String) {
        _ui.update { it.copy(savedBackups = backupStore.updateNotes(id, notes)) }
    }

    fun togglePinSavedBackup(id: String) {
        _ui.update { it.copy(savedBackups = backupStore.togglePin(id)) }
    }

    fun duplicateSavedBackup(id: String) {
        val copy = backupStore.duplicate(id)
        if (copy != null) {
            _ui.update { it.copy(savedBackups = backupStore.list()) }
            showToast("Backup duplicated: ${copy.name}")
        }
    }

    fun previewSavedBackupDiff(id: String) {
        val raw = backupStore.readPayload(id) ?: run {
            showToast("Backup file not found")
            return
        }
        RadioBackupIo.importJson(raw)
            .onSuccess { incoming ->
                val diff = RadioBackupIo.computeBackupDiff(currentBackup(), incoming)
                _ui.update {
                    it.copy(
                        pendingBackupImport = incoming,
                        pendingBackupDiff = diff,
                    )
                }
            }
            .onFailure { showToast("Backup parse error: ${it.message}") }
    }

    fun exportSavedBackupToUri(id: String, uri: Uri) {
        val raw = backupStore.readPayload(id) ?: run {
            showToast("Backup file not found")
            return
        }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(raw)
                    } != null
                }.getOrDefault(false)
            }
            showToast(if (ok) "Backup exported to JSON" else "Failed to export backup")
        }
    }

    fun deleteSavedBackup(id: String) {
        _ui.update { it.copy(savedBackups = backupStore.delete(id)) }
        showToast("Backup deleted")
    }

    fun restoreSavedBackup(id: String) {
        val raw = backupStore.readPayload(id) ?: run {
            showToast("Backup file not found")
            return
        }
        val meta = _ui.value.savedBackups.firstOrNull { it.id == id }
        RadioBackupIo.importJson(raw)
            .onSuccess { b ->
                recordAutoBackup("Before restore: ${meta?.name ?: id}")
                pushUndoSnapshot("Restore backup: ${meta?.name ?: id}")
                val (tles, _) = TleParser.parse(b.tleText, isFallback = false)
                _ui.update {
                    it.copy(
                        channels = b.codeplug.channels.take(ChannelRecord.MAX_INDEX),
                        zones = b.codeplug.zones.take(ZoneRecord.MAX_ID),
                        aprsProfile = b.aprs,
                        settings = b.settings,
                        tleText = if (tles.isNotEmpty()) b.tleText else it.tleText,
                        tleElements = if (tles.isNotEmpty()) tles else it.tleElements,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                        unsavedChannelChanges = countUnsaved(b.codeplug.channels, b.codeplug.zones),
                        channelsBanner = "Restored backup (${b.codeplug.channels.size} ch). Safety backup created.",
                    )
                }
                showToast("Restored ${b.codeplug.channels.size} channels")
            }
            .onFailure { showToast("Backup parse error: ${it.message}") }
    }

    fun undoLastChannelChange() {
        val prev = undoStack.removeLastOrNull() ?: return
        val cur = _ui.value
        redoStack.addLast(HistoryEntry(prev.label, System.currentTimeMillis(), RadioCodeplug(cur.channels, cur.zones)))
        _ui.update {
            refreshHistoryLabels(
                it.copy(
                    channels = prev.snapshot.channels,
                    zones = prev.snapshot.zones,
                    selectedChannelIndices = emptySet(),
                    unsavedChannelChanges = countUnsaved(prev.snapshot.channels, prev.snapshot.zones),
                    channelsBanner = "Undone: ${prev.label}",
                ),
            )
        }
        showToast("Undo: ${prev.label}")
    }

    fun redoLastChannelChange() {
        val next = redoStack.removeLastOrNull() ?: return
        val cur = _ui.value
        undoStack.addLast(HistoryEntry(next.label, System.currentTimeMillis(), RadioCodeplug(cur.channels, cur.zones)))
        _ui.update {
            refreshHistoryLabels(
                it.copy(
                    channels = next.snapshot.channels,
                    zones = next.snapshot.zones,
                    selectedChannelIndices = emptySet(),
                    unsavedChannelChanges = countUnsaved(next.snapshot.channels, next.snapshot.zones),
                    channelsBanner = "Redone: ${next.label}",
                ),
            )
        }
        showToast("Redo: ${next.label}")
    }

    fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
        _ui.update { it.copy(canUndo = false, canRedo = false, undoHistoryLabels = emptyList()) }
    }

    fun toggleDenseColumns() {
        _ui.update { it.copy(showDenseColumns = !it.showDenseColumns) }
    }

    fun toggleChannelSelection(index: Int) {
        _ui.update { st ->
            val next = if (index in st.selectedChannelIndices) st.selectedChannelIndices - index else st.selectedChannelIndices + index
            st.copy(selectedChannelIndices = next)
        }
    }

    fun selectAllChannels(indices: Collection<Int>) {
        _ui.update { it.copy(selectedChannelIndices = indices.toSet()) }
    }

    fun clearChannelSelection() {
        _ui.update { it.copy(selectedChannelIndices = emptySet()) }
    }

    fun duplicateChannel(index: Int) {
        val src = _ui.value.channels.firstOrNull { it.index == index } ?: return
        val used = _ui.value.channels.map { it.index }.toSet()
        val nextIdx = (1..ChannelRecord.MAX_INDEX).firstOrNull { it !in used } ?: run {
            showToast("All ${ChannelRecord.MAX_INDEX} channel slots are used")
            return
        }
        addOrUpdateChannel(src.copy(index = nextIdx, name = (src.name.take(13) + " CP").take(ChannelRecord.MAX_NAME_LEN)))
        showToast("Duplicated #$index -> #$nextIdx")
    }

    fun swapChannelIndices(firstIdx: Int, secondIdx: Int) {
        if (firstIdx == secondIdx) return
        val st = _ui.value
        val a = st.channels.firstOrNull { it.index == firstIdx } ?: return
        val b = st.channels.firstOrNull { it.index == secondIdx } ?: return
        pushUndoSnapshot()
        val updated = st.channels.map { ch ->
            when (ch.index) {
                firstIdx -> a.copy(index = secondIdx)
                secondIdx -> b.copy(index = firstIdx)
                else -> ch
            }
        }.sortedBy { it.index }
        val hydrated = RadioRepository.hydrateZoneMembership(updated, st.zones)
        _ui.update {
            it.copy(
                channels = hydrated.channels,
                zones = hydrated.zones,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
            )
        }
    }

    fun bulkDeleteSelected() {
        val sel = _ui.value.selectedChannelIndices
        if (sel.isEmpty()) return
        recordAutoBackup("Before bulk delete (${sel.size} ch)")
        pushUndoSnapshot()
        _ui.update { st ->
            val rem = st.channels.filterNot { it.index in sel }
            val hydrated = RadioRepository.hydrateZoneMembership(rem, st.zones)
            st.copy(
                channels = hydrated.channels,
                zones = hydrated.zones,
                selectedChannelIndices = emptySet(),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                channelsBanner = "Deleted ${sel.size} channels.",
            )
        }
        showToast("Deleted ${sel.size} channels (Undo available)")
    }

    fun bulkUpdatePower(power: PowerLevel) {
        val sel = _ui.value.selectedChannelIndices
        if (sel.isEmpty()) return
        pushUndoSnapshot()
        _ui.update { st ->
            val updated = st.channels.map { if (it.index in sel) it.copy(power = power) else it }
            st.copy(
                channels = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(updated, st.zones),
                channelsBanner = "Updated power to ${power.name} for ${sel.size} channels.",
            )
        }
    }

    fun bulkUpdateModulation(mod: Modulation) {
        val sel = _ui.value.selectedChannelIndices
        if (sel.isEmpty()) return
        pushUndoSnapshot()
        _ui.update { st ->
            val updated = st.channels.map { if (it.index in sel) it.copy(modulation = mod) else it }
            st.copy(
                channels = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(updated, st.zones),
                channelsBanner = "Updated mode to ${mod.name} for ${sel.size} channels.",
            )
        }
    }

    fun bulkAssignZone(zoneId: Int?) {
        val sel = _ui.value.selectedChannelIndices
        if (sel.isEmpty()) return
        if (zoneId != null) {
            val existingInZone = _ui.value.channels.count { zoneId in it.zoneIds && it.index !in sel }
            if (existingInZone + sel.size > ZoneCap.MAX_CHANNELS_PER_ZONE) {
                showToast("Hard limit: max ${ZoneCap.MAX_CHANNELS_PER_ZONE} channels per zone (would be ${existingInZone + sel.size}).")
                return
            }
        }
        pushUndoSnapshot()
        _ui.update { st ->
            val updated = st.channels.map { ch ->
                if (ch.index in sel) ch.copy(zoneIds = if (zoneId != null) setOf(zoneId) else emptySet()) else ch
            }
            val hydrated = RadioRepository.hydrateZoneMembership(updated, st.zones)
            st.copy(
                channels = hydrated.channels,
                zones = hydrated.zones,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                channelsBanner = "Assigned ${sel.size} channels to zone ${zoneId ?: "None"}.",
            )
        }
    }

    fun renameZone(zoneId: Int, newName: String) {
        val clean = newName.trim().take(ZoneRecord.MAX_NAME_LEN)
        if (clean.isEmpty()) return
        pushUndoSnapshot()
        _ui.update { st ->
            val updated = st.zones.map { if (it.id == zoneId) it.copy(name = clean) else it }
            st.copy(
                zones = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(st.channels, updated),
            )
        }
        showToast("Zone #$zoneId renamed to $clean")
    }

    fun moveChannelBetweenZones(channelIndex: Int, targetZoneId: Int?) {
        if (targetZoneId != null) {
            val countInZone = _ui.value.channels.count { targetZoneId in it.zoneIds && it.index != channelIndex }
            if (countInZone >= ZoneCap.MAX_CHANNELS_PER_ZONE) {
                showToast("Hard limit: Zone #$targetZoneId already has ${ZoneCap.MAX_CHANNELS_PER_ZONE} channels.")
                return
            }
        }
        pushUndoSnapshot()
        _ui.update { st ->
            val updated = st.channels.map { ch ->
                if (ch.index == channelIndex) ch.copy(zoneIds = if (targetZoneId != null) setOf(targetZoneId) else emptySet()) else ch
            }
            val hydrated = RadioRepository.hydrateZoneMembership(updated, st.zones)
            st.copy(
                channels = hydrated.channels,
                zones = hydrated.zones,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
            )
        }
    }

    fun ensureTwoStandardZones() {
        val st = _ui.value
        val existingIds = st.zones.map { it.id }.toSet()
        val toAdd = mutableListOf<ZoneRecord>()
        if (1 !in existingIds) toAdd.add(ZoneRecord(1, "Zone 1"))
        if (2 !in existingIds) toAdd.add(ZoneRecord(2, "Zone 2"))
        if (toAdd.isEmpty()) return
        pushUndoSnapshot()
        val merged = (st.zones + toAdd).sortedBy { it.id }
        _ui.update { it.copy(zones = merged, canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
    }

    fun restoreAutoBackup(id: Long) {
        val entry = _ui.value.autoBackups.firstOrNull { it.id == id } ?: return
        val res = CodeplugIo.importJson(entry.json)
        if (res.codeplug.channels.isEmpty() && res.hasErrors) {
            showToast("Nie udało się przywrócić kopii")
            return
        }
        pushUndoSnapshot()
        _ui.update {
            it.copy(
                channels = res.codeplug.channels,
                zones = res.codeplug.zones,
                canUndo = undoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(res.codeplug.channels, res.codeplug.zones),
                channelsBanner = "Przywrócono automatyczną kopię (${res.codeplug.channels.size} kanałów).",
            )
        }
        showToast("Przywrócono kopię (${res.codeplug.channels.size} ch)")
    }

    fun splitOverCapZones() {
        val st = _ui.value
        val split = ZoneCap.splitFullZones(RadioCodeplug(st.channels, st.zones))
        if (split.notes.isEmpty()) {
            showToast("All zones fit within the ${ZoneCap.MAX_CHANNELS_PER_ZONE}-channel hard limit")
            return
        }
        pushUndoSnapshot()
        _ui.update {
            it.copy(
                channels = split.codeplug.channels,
                zones = split.codeplug.zones,
                canUndo = undoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(split.codeplug.channels, split.codeplug.zones),
                channelsBanner = split.notes.joinToString(" | "),
            )
        }
        showToast("Podzielono strefy (+${split.createdZones})")
    }

    fun compactChannelIndices() {
        val st = _ui.value
        if (st.channels.isEmpty()) {
            showToast("No channels to compact")
            return
        }
        recordAutoBackup("Before compacting indices")
        pushUndoSnapshot("Compact channel indices 1..${st.channels.size}")
        val sorted = st.channels.sortedBy { it.index }
        val compacted = sorted.mapIndexed { idx, ch -> ch.copy(index = idx + 1) }
        val hydrated = RadioRepository.hydrateZoneMembership(compacted, st.zones)
        _ui.update {
            refreshHistoryLabels(
                it.copy(
                    channels = hydrated.channels,
                    zones = hydrated.zones,
                    unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                    channelsBanner = "Compacted ${compacted.size} channels into slots 1..${compacted.size}.",
                ),
            )
        }
        showToast("Compacted ${compacted.size} channels")
    }

    fun sortChannelsByFrequency() {
        val st = _ui.value
        if (st.channels.size < 2) {
            showToast("Need at least 2 channels to sort")
            return
        }
        recordAutoBackup("Before sorting by frequency")
        pushUndoSnapshot("Sort channels by RX freq")
        val sorted = st.channels
            .sortedWith(compareBy<ChannelRecord> { it.rxHz }.thenBy { it.name.lowercase() })
            .mapIndexed { idx, ch -> ch.copy(index = idx + 1) }
        val hydrated = RadioRepository.hydrateZoneMembership(sorted, st.zones)
        _ui.update {
            refreshHistoryLabels(
                it.copy(
                    channels = hydrated.channels,
                    zones = hydrated.zones,
                    unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                    channelsBanner = "Sorted ${sorted.size} channels by RX frequency.",
                ),
            )
        }
        showToast("Sorted ${sorted.size} channels by frequency")
    }

    fun removeDuplicateFrequencies() {
        val st = _ui.value
        if (st.channels.size < 2) {
            showToast("No duplicates found")
            return
        }
        val seen = HashSet<String>()
        val unique = mutableListOf<ChannelRecord>()
        for (ch in st.channels.sortedBy { it.index }) {
            val key = "${ch.rxHz}|${ch.duplex}|${ch.offsetHz}|${ch.modulation}|${ch.rxTone}|${ch.txTone}"
            if (seen.add(key)) unique.add(ch)
        }
        val removed = st.channels.size - unique.size
        if (removed == 0) {
            showToast("No exact duplicate channels found")
            return
        }
        recordAutoBackup("Before removing $removed duplicates")
        pushUndoSnapshot("Remove $removed duplicate channels")
        val hydrated = RadioRepository.hydrateZoneMembership(unique, st.zones)
        _ui.update {
            refreshHistoryLabels(
                it.copy(
                    channels = hydrated.channels,
                    zones = hydrated.zones,
                    unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                    channelsBanner = "Removed $removed exact duplicate channel(s).",
                ),
            )
        }
        showToast("Removed $removed duplicate(s)")
    }

    fun addStandardTemplates() {
        val st = _ui.value
        val remaining = (ChannelRecord.MAX_INDEX - st.channels.size).coerceAtLeast(0)
        if (remaining == 0) {
            showToast("Hard limit reached: max ${ChannelRecord.MAX_INDEX} channels.")
            return
        }
        val nextStart = (st.channels.maxOfOrNull { it.index } ?: 0) + 1
        val templates = ZoneCap.standardTemplates(nextStart).take(remaining)
        pushUndoSnapshot()
        val merged = (st.channels + templates).sortedBy { it.index }
        val hydrated = RadioRepository.hydrateZoneMembership(merged, st.zones)
        _ui.update {
            it.copy(
                channels = hydrated.channels,
                zones = hydrated.zones,
                canUndo = undoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                channelsBanner = "Added ${templates.size} template channel(s) (VHF/UHF/APRS/PMR446).",
            )
        }
        showToast("Added ${templates.size} templates")
    }

    fun addOrUpdateChannel(record: ChannelRecord) {
        val normalized = record.normalized()
        val stNow = _ui.value
        val isNew = stNow.channels.none { it.index == normalized.index }
        if (isNew && stNow.channels.size >= ChannelRecord.MAX_INDEX) {
            showToast("Hard limit reached: max ${ChannelRecord.MAX_INDEX} channels.")
            return
        }
        for (zId in normalized.zoneIds) {
            val countInZone = stNow.channels.count { zId in it.zoneIds && it.index != normalized.index }
            if (countInZone >= ZoneCap.MAX_CHANNELS_PER_ZONE) {
                showToast("Hard limit: Zone #$zId already has ${ZoneCap.MAX_CHANNELS_PER_ZONE} channels.")
                return
            }
        }
        pushUndoSnapshot()
        _ui.update { st ->
            val updatedChannels = (st.channels.filterNot { it.index == normalized.index } + normalized)
                .sortedBy { it.index }
            val updatedZones = st.zones.map { z ->
                val list = z.channelIndices.toMutableSet()
                if (z.id in normalized.zoneIds) list.add(normalized.index) else list.remove(normalized.index)
                z.copy(channelIndices = list.sorted())
            }
            val hydrated = RadioRepository.hydrateZoneMembership(updatedChannels, updatedZones)
            st.copy(
                channels = hydrated.channels,
                zones = hydrated.zones,
                canUndo = undoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                channelsBanner = "Zaktualizowano kanał #${normalized.index} (${normalized.name}) — lokalnie.",
            )
        }
    }

    fun deleteChannel(index: Int) {
        pushUndoSnapshot()
        _ui.update { st ->
            val updatedChannels = st.channels.filterNot { it.index == index }
            val updatedZones = st.zones.map { z ->
                z.copy(channelIndices = z.channelIndices.filterNot { it == index })
            }
            st.copy(
                channels = updatedChannels,
                zones = updatedZones,
                canUndo = undoStack.isNotEmpty(),
                unsavedChannelChanges = countUnsaved(updatedChannels, updatedZones),
                channelsBanner = "Usunięto kanał #$index lokalnie.",
            )
        }
        showToast("Usunięto kanał #$index (możesz cofnąć)")
    }

    fun deleteStandardZone(zoneId: Int) {
        if (zoneId !in ZoneRecord.MIN_ID..ZoneRecord.MAX_ID) return
        pushUndoSnapshot("Delete zone #$zoneId")
        _ui.update { st ->
            val updatedZones = st.zones.filterNot { it.id == zoneId }
            val updatedCh = st.channels.map { it.copy(zoneIds = it.zoneIds - zoneId) }
            val hydrated = RadioRepository.hydrateZoneMembership(updatedCh, updatedZones)
            refreshHistoryLabels(
                st.copy(
                    zones = hydrated.zones,
                    channels = hydrated.channels,
                    selectedZoneId = if (st.selectedZoneId == zoneId) null else st.selectedZoneId,
                    unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                ),
            )
        }
        showToast("Zone #$zoneId deleted (channels preserved)")
    }

    fun recreateStandardZone(zoneId: Int) {
        if (zoneId !in ZoneRecord.MIN_ID..ZoneRecord.MAX_ID) return
        if (_ui.value.zones.any { it.id == zoneId }) return
        pushUndoSnapshot("Create zone #$zoneId")
        _ui.update { st ->
            val updated = (st.zones + ZoneRecord(zoneId, "Zone $zoneId")).sortedBy { it.id }
            refreshHistoryLabels(
                st.copy(
                    zones = updated,
                    unsavedChannelChanges = countUnsaved(st.channels, updated),
                ),
            )
        }
        showToast("Zone #$zoneId created")
    }

    fun assignMultipleChannelsToZone(indices: Set<Int>, zoneId: Int) {
        if (indices.isEmpty() || zoneId !in ZoneRecord.MIN_ID..ZoneRecord.MAX_ID) return
        val existingInZone = _ui.value.channels.count { zoneId in it.zoneIds && it.index !in indices }
        if (existingInZone + indices.size > ZoneCap.MAX_CHANNELS_PER_ZONE) {
            showToast("Hard limit: Zone #$zoneId can hold at most ${ZoneCap.MAX_CHANNELS_PER_ZONE} channels (would be ${existingInZone + indices.size}).")
            return
        }
        pushUndoSnapshot("Assign ${indices.size} ch to Z$zoneId")
        _ui.update { st ->
            val updated = st.channels.map { ch ->
                if (ch.index in indices) ch.copy(zoneIds = setOf(zoneId)) else ch
            }
            val hydrated = RadioRepository.hydrateZoneMembership(updated, st.zones)
            refreshHistoryLabels(
                st.copy(
                    channels = hydrated.channels,
                    zones = hydrated.zones,
                    unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                ),
            )
        }
        showToast("Assigned ${indices.size} channels to Zone #$zoneId")
    }

    fun addZone(name: String) {
        val clean = name.trim().take(ZoneRecord.MAX_NAME_LEN)
        if (clean.isEmpty()) return
        val existingIds = _ui.value.zones.map { it.id }.toHashSet()
        val nextId = (ZoneRecord.MIN_ID..ZoneRecord.MAX_ID).firstOrNull { it !in existingIds } ?: run {
            showToast("Maximum of ${ZoneRecord.MAX_ID} zones reached")
            return
        }
        pushUndoSnapshot("Add zone #$nextId ($clean)")
        _ui.update { st ->
            val updated = (st.zones + ZoneRecord(id = nextId, name = clean)).sortedBy { it.id }
            refreshHistoryLabels(
                st.copy(
                    zones = updated,
                    selectedZoneId = nextId,
                    unsavedChannelChanges = countUnsaved(st.channels, updated),
                    channelsBanner = "Created zone '$clean' (#$nextId).",
                ),
            )
        }
    }

    fun readFromRadio() {
        val repo = activeRepo ?: run {
            _ui.update { it.copy(channelsBanner = "Connect and send HELLO first.") }
            return
        }
        recordAutoBackup("Before reading from radio")
        val prevTx = activeTxJob
        prevTx?.cancel()
        activeTxJob = viewModelScope.launch {
            prevTx?.join()
            _ui.update {
                it.copy(
                    isBusy = true,
                    txProgress = TransactionProgress(TxStage.VERIFY_READ, 0, 1, "Reading channels and zones from radio..."),
                    channelsBanner = "Reading from radio...",
                    lastReadErrorParams = null,
                    lastProbeLines = emptyList(),
                )
            }
            try {
                val t0 = System.currentTimeMillis()
                val cp = try {
                    repo.readCodeplug { prog -> _ui.update { it.copy(txProgress = prog) } }
                } catch (failure: Throwable) {
                    if (failure is kotlinx.coroutines.CancellationException) throw failure
                    val session = activeSession
                    if (activeBleTransport?.currentRate != Link.BT_BAUD_FAST || session == null) throw failure
                    appendLog(LogTag.ERR, "Read failed at 115200 bps; retrying safely at 9600 bps: ${failure.message}")
                    val fallback = runCatching { session.negotiateBaud(Link.BT_BAUD_DEFAULT) }.getOrDefault(false)
                    if (!fallback) throw failure
                    _ui.update { it.copy(currentRate = Link.BT_BAUD_DEFAULT, channelsBanner = "Link slowed to 9600 bps. Retrying read…") }
                    repo.readCodeplug { prog -> _ui.update { it.copy(txProgress = prog) } }
                }
                val durMs = System.currentTimeMillis() - t0
                val readStats = repo.lastReadStats
                val sessMetrics = activeSession?.snapshotMetrics() ?: SessionMetrics()
                val mtu = activeBleTransport?.negotiatedMtu
                val chunk = activeBleTransport?.currentChunkSize
                val pace = activeBleTransport?.currentPaceMs
                val rateLabel = readStats?.let { "%.1f ch/s".format(Locale.US, it.avgChPerSec) } ?: "n/a"
                appendLog(LogTag.SYS, "Read OK: ${cp.channels.size} channels, ${cp.zones.size} zones (${durMs} ms, $rateLabel).")
                savedBaseline = cp
                undoStack.clear()
                redoStack.clear()
                _ui.update {
                    it.copy(
                        isBusy = false,
                        channels = cp.channels,
                        zones = cp.zones,
                        selectedZoneId = null,
                        unsavedChannelChanges = 0,
                        canUndo = false,
                        canRedo = false,
                        undoHistoryLabels = emptyList(),
                        commMetrics = it.commMetrics.copy(
                            lastReadDurationMs = durMs,
                            lastReadStats = readStats,
                            sessionMetrics = sessMetrics,
                            negotiatedMtu = mtu,
                            currentChunkSize = chunk,
                            currentBlePaceMs = pace,
                        ),
                        txProgress = TransactionProgress(TxStage.DONE, 1, 1, "Read ${cp.channels.size} ch & ${cp.zones.size} zones (${durMs} ms, $rateLabel)."),
                        channelsBanner = "Read ${cp.channels.size} channels, ${cp.zones.size} zones ($rateLabel).",
                        lastReadErrorParams = null,
                    )
                }
            } catch (e: ReadManyException) {
                val params = "${e.diagnostics.shortSummary()} | tx=[${e.diagnostics.payloadHex}]" +
                    if (e.diagnostics.responseHex.isNotEmpty()) " rx=[${e.diagnostics.responseHex}]" else ""
                appendLog(LogTag.ERR, "Read error: ${e.message} | $params")
                _ui.update {
                    it.copy(
                        isBusy = false,
                        txProgress = TransactionProgress(TxStage.FAILED, 0, 1, "Error: ${e.message}"),
                        channelsBanner = "Read error: ${e.message}",
                        lastReadErrorParams = params,
                    )
                }
            } catch (t: Throwable) {
                appendLog(LogTag.ERR, "Read error: ${t.message}")
                _ui.update {
                    it.copy(
                        isBusy = false,
                        txProgress = TransactionProgress(TxStage.FAILED, 0, 1, "Error: ${t.message}"),
                        channelsBanner = "Read error: ${t.message}",
                        lastReadErrorParams = null,
                    )
                }
            }
        }
    }

    fun runReadFormatProbe() {
        val repo = activeRepo ?: return
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true, channelsBanner = "Sonda formatów odczytu (tylko RX, bez zapisu)...") }
            val lines = try {
                repo.probeChannelReadFormats()
            } catch (t: Throwable) {
                listOf("PROBE ERR: ${t.message ?: t::class.simpleName}")
            }
            _ui.update {
                it.copy(
                    isBusy = false,
                    lastProbeLines = lines,
                    channelsBanner = "Sonda zakończona (${lines.size} linii). Wyniki też w logach RAW.",
                )
            }
        }
    }

    fun writeToRadioWithVerify() {
        val repo = activeRepo ?: run {
            _ui.update { it.copy(channelsBanner = "Connect and send HELLO first.") }
            return
        }
        val snapshot = _ui.value
        if (snapshot.channels.isEmpty() && snapshot.zones.isEmpty()) {
            _ui.update { it.copy(channelsBanner = "No channels or zones to write.") }
            return
        }
        recordAutoBackup("Before writing to radio")
        val prevTx = activeTxJob
        prevTx?.cancel()
        activeTxJob = viewModelScope.launch {
            prevTx?.join()
            _ui.update { it.copy(isBusy = true, channelsBanner = "Writing (BEGIN -> WRITE_MANY -> END + verify)...") }
            val result = repo.writeAndVerify(
                channels = snapshot.channels,
                zones = snapshot.zones,
                verifyAfterWrite = true,
                onProgress = { prog ->
                    _ui.update { it.copy(txProgress = prog) }
                    appendLog(LogTag.SYS, "[TX:${prog.stage}] ${prog.message}")
                },
            )
            val downgraded = if (!result.ok && activeBleTransport?.currentRate == Link.BT_BAUD_FAST) {
                runCatching { activeSession?.negotiateBaud(Link.BT_BAUD_DEFAULT) == true }.getOrDefault(false)
            } else false
            if (downgraded) {
                _ui.update { it.copy(currentRate = Link.BT_BAUD_DEFAULT) }
                appendLog(LogTag.ERR, "Write failed at 115200 bps; switched to 9600 bps. Read the radio before deciding whether to retry.")
            }
            val report = result.verifyReport
            val sessMetrics = activeSession?.snapshotMetrics() ?: SessionMetrics()
            if (result.ok) {
                savedBaseline = RadioCodeplug(snapshot.channels, snapshot.zones)
            }
            _ui.update {
                it.copy(
                    isBusy = false,
                    lastVerifyReport = report,
                    showVerifyModal = report != null,
                    lastWrittenConfirmedCount = result.writtenChannels,
                    lastWriteFailedCount = result.failedChannels,
                    unsavedChannelChanges = if (result.ok) 0 else it.unsavedChannelChanges,
                    commMetrics = it.commMetrics.copy(
                        lastWriteDurationMs = result.stats?.durationMs ?: 0L,
                        lastWriteStats = result.stats,
                        sessionMetrics = sessMetrics,
                        negotiatedMtu = activeBleTransport?.negotiatedMtu,
                        currentChunkSize = activeBleTransport?.currentChunkSize,
                    ),
                    channelsBanner = when {
                        result.ok -> "Write & verify OK (${result.writtenChannels} ch, ${result.writtenZones} zones)."
                        report != null -> "Found ${report.diffs.size} mismatch(es) during read-back verify."
                        else -> "Write interrupted (closed=${result.rolledBack}): ${result.errorMessage}" + if (downgraded) " Link switched to 9600 bps; read radio before retrying." else ""
                    },
                )
            }
        }
    }

    fun retryMismatchedRecords() {
        val repo = activeRepo ?: return
        val report = _ui.value.lastVerifyReport ?: return
        val snapshot = _ui.value
        recordAutoBackup("Before retry write")
        val prevTx = activeTxJob
        prevTx?.cancel()
        activeTxJob = viewModelScope.launch {
            prevTx?.join()
            _ui.update { it.copy(isBusy = true, showVerifyModal = false) }
            val result = repo.retryMismatched(
                targetChannels = snapshot.channels,
                targetZones = snapshot.zones,
                previousReport = report,
                onProgress = { prog ->
                    _ui.update { it.copy(txProgress = prog) }
                    appendLog(LogTag.SYS, "[RETRY:${prog.stage}] ${prog.message}")
                },
            )
            _ui.update {
                it.copy(
                    isBusy = false,
                    lastVerifyReport = result.verifyReport,
                    showVerifyModal = result.verifyReport != null,
                    channelsBanner = if (result.ok) {
                        "Retry write OK!"
                    } else {
                        "Retry write: ${result.errorMessage}"
                    },
                )
            }
        }
    }

    fun cancelActiveTransaction() {
        val job = activeTxJob
        job?.cancel()
        appendLog(LogTag.ERR, "Cancellation requested for active transaction (awaiting END cleanup)...")
    }

    fun openVerifyModal() {
        if (_ui.value.lastVerifyReport != null) {
            _ui.update { it.copy(showVerifyModal = true) }
        }
    }

    fun dismissVerifyModal() {
        _ui.update { it.copy(showVerifyModal = false) }
    }

    fun exportCsvString(): String = CodeplugIo.exportCsv(RadioCodeplug(_ui.value.channels, _ui.value.zones))

    fun exportJsonString(): String = CodeplugIo.exportJson(RadioCodeplug(_ui.value.channels, _ui.value.zones))

    fun importFromText(raw: String, isJson: Boolean) {
        val result = if (isJson) CodeplugIo.importJson(raw) else CodeplugIo.importCsv(raw)
        val cp = result.codeplug
        _ui.update {
            it.copy(
                channels = if (cp.channels.isNotEmpty() || !result.hasErrors) cp.channels else it.channels,
                zones = if (cp.zones.isNotEmpty() || !result.hasErrors) cp.zones else it.zones,
                selectedZoneId = null,
                lastImportErrors = result.errors,
                channelsBanner = if (result.hasErrors) {
                    "Import zakończony z ${result.errors.size} błędami wierszy (wczytano ${cp.channels.size} kanałów)."
                } else {
                    "Zaimportowano ${cp.channels.size} kanałów i ${cp.zones.size} stref (${if (isJson) "JSON" else "CSV"})."
                },
            )
        }
        appendLog(
            if (result.hasErrors) LogTag.ERR else LogTag.SYS,
            "Import ${if (isJson) "JSON" else "CSV"}: ch=${cp.channels.size}, zones=${cp.zones.size}, errors=${result.errors.size}",
        )
    }

    fun importFromUri(uri: Uri, isJson: Boolean) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }
            if (text == null) {
                _ui.update { it.copy(channelsBanner = "Nie udało się odczytać pliku.") }
            } else {
                importFromText(text, isJson)
            }
        }
    }

    fun exportToUri(uri: Uri, isJson: Boolean) {
        val content = if (isJson) exportJsonString() else exportCsvString()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(content)
                    } != null
                }.getOrDefault(false)
            }
            _ui.update {
                it.copy(
                    channelsBanner = if (ok) {
                        "Wyeksportowano ${if (isJson) "JSON" else "CSV"} (${_ui.value.channels.size} kanałów)."
                    } else {
                        "Nie udało się zapisać pliku."
                    },
                )
            }
        }
    }

    fun clearLogs() {
        _ui.update { it.copy(logs = emptyList()) }
    }

    // --- APRS (live over Ferrite BLE Link v1) ---

    fun setAprsFilter(q: String) {
        _ui.update { it.copy(aprsFilterQuery = q) }
    }

    fun setAprsSort(mode: AprsSortMode) {
        _ui.update { it.copy(aprsSortMode = mode) }
    }

    fun updateAprsProfile(profile: AprsProfileBackup) {
        _ui.update { it.copy(aprsProfile = profile) }
    }

    fun setAprsSendPhonePosInBeacon(enabled: Boolean) {
        _ui.update { it.copy(aprsSendPhonePosInBeacon = enabled) }
    }

    fun refreshAprsAll() {
        val aprs = activeAprs ?: run {
            _ui.update { it.copy(aprsBanner = "Połącz się i wyślij HELLO.") }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true, aprsBanner = "Pobieranie HEARD i MSGS...") }
            try {
                val heard = aprs.readHeard()
                val msgs = aprs.readMessages()
                appendLog(LogTag.SYS, "APRS refresh OK: heard=${heard.size}, msgs=${msgs.size}")
                _ui.update {
                    it.copy(
                        isBusy = false,
                        aprsHeard = heard,
                        aprsMessages = msgs,
                        aprsBanner = "HEARD: ${heard.size}, MSGS: ${msgs.size}",
                    )
                }
            } catch (t: Throwable) {
                appendLog(LogTag.ERR, "APRS refresh error: ${t.message}")
                _ui.update { it.copy(isBusy = false, aprsBanner = "Błąd APRS: ${t.message}") }
            }
        }
    }

    fun sendAprsMessage(to: String, text: String) {
        val aprs = activeAprs ?: return
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true, aprsBanner = "Wysyłanie MSG_SEND do $to...") }
            try {
                val aprsActive = aprs.sendMessage(to, text)
                val msgs = runCatching { aprs.readMessages() }.getOrDefault(_ui.value.aprsMessages)
                val note = if (aprsActive) "Wiadomość zakolejkowana do nadania ($to)." else "Zapisano w kolejce (włącz tryb APRS w radiu)."
                appendLog(LogTag.SYS, "MSG_SEND OK -> active=$aprsActive to=$to")
                _ui.update { it.copy(isBusy = false, aprsMessages = msgs, aprsBanner = note) }
            } catch (t: Throwable) {
                appendLog(LogTag.ERR, "MSG_SEND error: ${t.message}")
                _ui.update { it.copy(isBusy = false, aprsBanner = "Błąd MSG_SEND: ${t.message}") }
            }
        }
    }

    fun markAprsMessagesRead() {
        val aprs = activeAprs ?: return
        viewModelScope.launch {
            runCatching {
                val cnt = aprs.markAllRead()
                val msgs = aprs.readMessages()
                _ui.update { it.copy(aprsMessages = msgs, aprsBanner = "Oznaczono jako przeczytane: $cnt") }
            }.onFailure { t ->
                _ui.update { it.copy(aprsBanner = "Błąd MSG_READ: ${t.message}") }
            }
        }
    }

    fun triggerAprsBeacon() {
        val aprs = activeAprs ?: return
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true) }
            runCatching { aprs.triggerBeacon() }
                .onSuccess {
                    appendLog(LogTag.SYS, "BEACON wysłany (0x36 OK).")
                    _ui.update { it.copy(isBusy = false, aprsBanner = "Beacon wysłany do radia.") }
                }
                .onFailure { t ->
                    appendLog(LogTag.ERR, "BEACON błąd: ${t.message}")
                    _ui.update { it.copy(isBusy = false, aprsBanner = "Błąd BEACON: ${t.message}") }
                }
        }
    }

    @SuppressLint("MissingPermission")
    fun sendPhonePositionFromGps() {
        val aprs = activeAprs ?: return
        val ctx = getApplication<Application>().applicationContext
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val loc = runCatching {
            lm?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()
        val lat = loc?.latitude ?: _ui.value.settings.observerLat
        val lon = loc?.longitude ?: _ui.value.settings.observerLon
        val alt = loc?.altitude?.toInt()
        val acc = loc?.accuracy?.toInt() ?: 25
        val sourceNote = if (loc != null) "GPS telefonu" else "współrzędne ręczne (brak fixu GPS)"

        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true) }
            runCatching {
                aprs.sendPhonePosition(lat, lon, alt, acc, _ui.value.aprsSendPhonePosInBeacon)
            }.onSuccess {
                updateObserverLocation(lat, lon)
                appendLog(LogTag.SYS, "PHONE_POS OK ($sourceNote): $lat, $lon")
                _ui.update { it.copy(isBusy = false, aprsBanner = "PHONE_POS wysłany ($sourceNote).") }
            }.onFailure { t ->
                appendLog(LogTag.ERR, "PHONE_POS błąd: ${t.message}")
                _ui.update { it.copy(isBusy = false, aprsBanner = "Błąd PHONE_POS: ${t.message}") }
            }
        }
    }

    // --- SSTV (offline / WAV) ---

    fun setSstvDraftFrame(frame: SstvFrame) {
        _ui.update { it.copy(sstvFrame = frame, sstvBanner = "Gotowy obraz ${frame.width}×${frame.height} (${frame.mode.displayName}).") }
    }

    fun decodeSstvAudioBytes(bytes: ByteArray, mode: SstvMode): SstvFrame {
        val (pcm, sr) = SstvAudioCodec.wavToPcm(bytes)
        val frame = SstvAudioCodec.decodePcm(pcm, sr, mode)
        val stamp = timeFmt.format(Date())
        val entry = "$stamp RX ${mode.displayName} (${pcm.size} próbek @ ${sr} Hz)"
        saveSstvHistoryEntry(entry)
        _ui.update {
            it.copy(
                sstvFrame = frame,
                sstvBanner = "Zdekodowano offline ${mode.displayName} (${sr} Hz).",
            )
        }
        return frame
    }

    fun exportSstvWavToUri(uri: Uri, mode: SstvMode) {
        val frame = _ui.value.sstvFrame ?: return
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true, sstvBanner = "Generowanie WAV (${mode.displayName})...") }
            val wav = withContext(Dispatchers.Default) {
                val pcm = SstvAudioCodec.encodePcm(frame.copy(mode = mode))
                SstvAudioCodec.pcmToWav(pcm)
            }
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { it.write(wav) } != null
                }.getOrDefault(false)
            }
            if (ok) {
                val entry = "${timeFmt.format(Date())} TX WAV ${mode.displayName} (${wav.size / 1024} KB)"
                saveSstvHistoryEntry(entry)
            }
            _ui.update {
                it.copy(
                    isBusy = false,
                    sstvBanner = if (ok) "Zapisano WAV (${wav.size / 1024} KB). Brak audio TX po BT — odtwórz przez kabel/mikrofon." else "Błąd zapisu WAV.",
                )
            }
        }
    }

    private fun saveSstvHistoryEntry(entry: String) {
        val updated = (listOf(entry) + _ui.value.sstvHistory).take(30)
        _ui.update { it.copy(sstvHistory = updated) }
        runCatching {
            val dir = File(getApplication<Application>().filesDir, "sstv").apply { mkdirs() }
            File(dir, "history.txt").writeText(updated.joinToString("\n"))
        }
    }

    // --- Satellites (offline TLE + pass calculator) ---

    fun updateObserverLocation(lat: Double, lon: Double) {
        val clampedLat = lat.coerceIn(-90.0, 90.0)
        val clampedLon = lon.coerceIn(-180.0, 180.0)
        _ui.update { it.copy(settings = it.settings.copy(observerLat = clampedLat, observerLon = clampedLon)) }
    }

    fun importTleText(text: String) {
        val (tles, errors) = TleParser.parse(text, isFallback = false)
        if (tles.isEmpty()) {
            _ui.update { it.copy(satBanner = "Błąd importu TLE: ${errors.firstOrNull() ?: "brak poprawnych wpisów"}") }
            return
        }
        _ui.update {
            it.copy(
                tleText = TleParser.format(tles),
                tleElements = tles,
                satBanner = "Załadowano ${tles.size} TLE (błędów: ${errors.size}).",
            )
        }
        recomputeSatPasses()
    }

    fun loadFallbackTles() {
        val fb = OfflineSatCatalog.fallbackTles()
        _ui.update {
            it.copy(
                tleText = OfflineSatCatalog.FALLBACK_TLE_TEXT,
                tleElements = fb,
                satBanner = "Załadowano wbudowany zestaw offline (${fb.size} satelitów).",
            )
        }
        recomputeSatPasses()
    }

    fun recomputeSatPasses() {
        val obs = ObserverLocation(_ui.value.settings.observerLat, _ui.value.settings.observerLon)
        val tles = _ui.value.tleElements
        viewModelScope.launch {
            val passes = withContext(Dispatchers.Default) {
                tles.flatMap { SatCalculator.predictPasses(it, obs, hoursAhead = 24, minElevationDeg = 5.0) }
                    .sortedBy { it.aosMs }
            }
            _ui.update { it.copy(satPasses = passes, satBanner = "Obliczono ${passes.size} przelotów (najbliższe 24 h).") }
        }
    }

    fun notifySatPresetSelected(name: String, downlinkHz: Long) {
        _ui.update {
            it.copy(satBanner = "Podgląd $name: DL ${downlinkHz / 1_000_000.0} MHz (dodaj jako kanał na ekranie Kanały lub użyj VFO).")
        }
    }

    // --- Settings, State/Clock & Full Backup JSON with diff preview ---

    fun updateSettings(profile: RadioSettingsProfile) {
        _ui.update { it.copy(settings = profile) }
    }

    fun readAllOnConnect() {
        val ctrl = activeControl
        val repo = activeRepo
        if (ctrl == null && repo == null) return
        viewModelScope.launch {
            // Give the radio BT513 UART a moment to settle after HELLO before starting reads.
            kotlinx.coroutines.delay(150L)
            if (activeSession?.state != SessionState.READY) return@launch
            var infoOk = false
            if (ctrl != null) {
                runCatching { ctrl.readInfo() }
                    .onSuccess { info ->
                        infoOk = true
                        _ui.update { it.copy(radioInfo = info) }
                        appendLog(LogTag.SYS, "INFO OK ver=${info.version} ch=${info.channelCount} z=${info.zoneCount}")
                    }
                    .onFailure { t -> appendLog(LogTag.ERR, "Auto INFO read failed: ${t.message}") }
                if (infoOk) {
                    runCatching {
                        val snap = ctrl.readState()
                        val clk = runCatching { ctrl.readClock() }.getOrNull()
                        _ui.update { it.copy(radioState = snap, radioClock = clk) }
                    }.onFailure { t -> appendLog(LogTag.ERR, "Auto STATE read failed: ${t.message}") }
                }
            }
            if (infoOk && repo != null && !_ui.value.isBusy) {
                readFromRadio()
            }
        }
    }

    fun findAndReplaceChannelNames(find: String, replace: String, caseSensitive: Boolean = false) {
        if (find.isEmpty()) {
            showToast("Enter text to find")
            return
        }
        val st = _ui.value
        var hits = 0
        val updated = st.channels.map { ch ->
            val newName = ch.name.replace(find, replace, ignoreCase = !caseSensitive).take(ChannelRecord.MAX_NAME_LEN)
            if (newName != ch.name) {
                hits++
                ch.copy(name = newName)
            } else ch
        }
        if (hits == 0) {
            showToast("No matching channel names found")
            return
        }
        recordAutoBackup("Before find/replace ($find -> $replace)")
        pushUndoSnapshot("Replace '$find' -> '$replace' ($hits ch)")
        val hydrated = RadioRepository.hydrateZoneMembership(updated, st.zones)
        _ui.update {
            refreshHistoryLabels(
                it.copy(
                    channels = hydrated.channels,
                    zones = hydrated.zones,
                    unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                    channelsBanner = "Renamed $hits channel(s).",
                ),
            )
        }
        showToast("Updated $hits channel name(s)")
    }

    fun moveChannelRange(fromStart: Int, fromEnd: Int, destStart: Int) {
        val lo = minOf(fromStart, fromEnd).coerceIn(1, ChannelRecord.MAX_INDEX)
        val hi = maxOf(fromStart, fromEnd).coerceIn(1, ChannelRecord.MAX_INDEX)
        val span = hi - lo + 1
        val dst = destStart.coerceIn(1, (ChannelRecord.MAX_INDEX - span + 1).coerceAtLeast(1))
        val st = _ui.value
        val moving = st.channels.filter { it.index in lo..hi }.sortedBy { it.index }
        if (moving.isEmpty()) {
            showToast("No channels in range $lo..$hi")
            return
        }
        val targetSlots = (dst until (dst + span)).toSet()
        val collision = st.channels.any { it.index !in lo..hi && it.index in targetSlots }
        if (collision) {
            showToast("Destination range $dst..${dst + span - 1} is not empty")
            return
        }
        recordAutoBackup("Before moving range $lo..$hi -> $dst")
        pushUndoSnapshot("Move $lo..$hi -> $dst")
        val moved = moving.map { ch -> ch.copy(index = dst + (ch.index - lo)) }
        val others = st.channels.filterNot { it.index in lo..hi }
        val merged = (others + moved).sortedBy { it.index }
        val hydrated = RadioRepository.hydrateZoneMembership(merged, st.zones)
        _ui.update {
            refreshHistoryLabels(
                it.copy(
                    channels = hydrated.channels,
                    zones = hydrated.zones,
                    unsavedChannelChanges = countUnsaved(hydrated.channels, hydrated.zones),
                    channelsBanner = "Moved ${moving.size} channel(s) from $lo..$hi to $dst..${dst + span - 1}.",
                ),
            )
        }
        showToast("Moved ${moving.size} channel(s) to $dst+")
    }

    fun computeLocalVsBaselineDiff(): com.rt950pro.repo.BackupDiff {
        val base = savedBaseline ?: RadioCodeplug(emptyList(), emptyList())
        return RadioBackupIo.computeBackupDiff(
            current = FullRadioBackup(codeplug = base),
            incoming = currentBackup(),
        )
    }

    fun readRadioStateAndClock() {
        val ctrl = activeControl ?: run {
            _ui.update { it.copy(settingsBanner = "Najpierw połącz się i wyślij HELLO.") }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true) }
            try {
                val snap = ctrl.readState()
                val clk = runCatching { ctrl.readClock() }.getOrNull()
                appendLog(LogTag.SYS, "STATE OK: batt=${snap.batteryPct}%, gps=${snap.gpsLabel}, active=${snap.activeSlot}")
                _ui.update { it.copy(isBusy = false, radioState = snap, radioClock = clk, settingsBanner = "Odczytano STATE i CLOCK z radia.") }
            } catch (t: Throwable) {
                appendLog(LogTag.ERR, "STATE error: ${t.message}")
                _ui.update { it.copy(isBusy = false, settingsBanner = "Błąd STATE: ${t.message}") }
            }
        }
    }

    fun syncRadioClock() {
        val ctrl = activeControl ?: return
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true) }
            runCatching { ctrl.syncClockUtc() }
                .onSuccess { clk ->
                    appendLog(LogTag.SYS, "CLOCK sync OK: ${clk.utcSeconds}")
                    _ui.update { it.copy(isBusy = false, radioClock = clk, settingsBanner = "Zegar radia zsynchronizowany (UTC).") }
                }
                .onFailure { t ->
                    _ui.update { it.copy(isBusy = false, settingsBanner = "Błąd CLOCK: ${t.message}") }
                }
        }
    }

    private fun currentBackup(): FullRadioBackup = FullRadioBackup(
        codeplug = RadioCodeplug(_ui.value.channels, _ui.value.zones),
        aprs = _ui.value.aprsProfile,
        tleText = _ui.value.tleText,
        settings = _ui.value.settings.copy(
            btRate = _ui.value.currentRate,
            enableFf31Unlock = _ui.value.enableFf31Unlock,
        ),
    )

    fun exportFullBackupToUri(uri: Uri) {
        val json = RadioBackupIo.exportJson(currentBackup())
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(json)
                    } != null
                }.getOrDefault(false)
            }
            _ui.update { it.copy(settingsBanner = if (ok) "Wyeksportowano pełny backup JSON." else "Błąd zapisu backupu.") }
        }
    }

    fun previewBackupImportFromUri(uri: Uri) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }
            if (text == null) {
                _ui.update { it.copy(settingsBanner = "Nie udało się odczytać pliku backupu.") }
                return@launch
            }
            RadioBackupIo.importJson(text)
                .onSuccess { incoming ->
                    val diff = RadioBackupIo.computeBackupDiff(currentBackup(), incoming)
                    _ui.update {
                        it.copy(
                            pendingBackupImport = incoming,
                            pendingBackupDiff = diff,
                            settingsBanner = "Gotowy podgląd różnic backupu.",
                        )
                    }
                }
                .onFailure { e ->
                    _ui.update { it.copy(settingsBanner = "Błąd parsowania backupu: ${e.message}") }
                }
        }
    }

    fun applyPendingBackup() {
        val b = _ui.value.pendingBackupImport ?: return
        recordAutoBackup("Before applying backup")
        pushUndoSnapshot("Apply backup")
        val (tles, _) = TleParser.parse(b.tleText, isFallback = false)
        val cappedCh = b.codeplug.channels.take(ChannelRecord.MAX_INDEX)
        val cappedZ = b.codeplug.zones.take(ZoneRecord.MAX_ID)
        _ui.update {
            it.copy(
                channels = cappedCh,
                zones = cappedZ,
                aprsProfile = b.aprs,
                settings = b.settings,
                enableFf31Unlock = b.settings.enableFf31Unlock,
                tleText = if (tles.isNotEmpty()) b.tleText else it.tleText,
                tleElements = if (tles.isNotEmpty()) tles else it.tleElements,
                pendingBackupImport = null,
                pendingBackupDiff = null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                settingsBanner = "Applied backup locally (${cappedCh.size} ch, ${cappedZ.size} z). Safety backup saved.",
            )
        }
    }

    fun dismissBackupDiff() {
        _ui.update { it.copy(pendingBackupImport = null, pendingBackupDiff = null) }
    }

    fun exportLogsToUri(uri: Uri) {
        val text = _ui.value.logs.joinToString("\n") { "${it.timestamp} [${it.tag}] ${it.message}" }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(text)
                    } != null
                }.getOrDefault(false)
            }
            _ui.update { it.copy(settingsBanner = if (ok) "Wyeksportowano logi RAW (${_ui.value.logs.size} linii)." else "Błąd zapisu logów.") }
        }
    }

    private suspend fun closeCurrentSession() {
        liveViewLoopJob?.cancel()
        liveViewLoopJob = null
        pttKeepaliveJob?.cancel()
        pttKeepaliveJob = null
        stateSyncJob?.cancel()
        stateSyncJob = null
        bleStateJob?.cancel()
        bleStateJob = null
        activeBleTransport = null
        activeTransport = null
        activeRepo = null
        activeAprs = null
        activeControl = null
        activeLiveView = null
        liveViewDecoder.reset()
        lastRawStateBytes = null
        mockResponder.onPushEvent = null
        _ui.update {
            it.copy(
                remotePttActive = false,
                liveViewSubscribed = false,
                liveViewSnapshot = null,
                liveViewStatus = LiveViewStatus.DISCONNECTED,
                liveViewError = null,
                radioInfo = null,
                radioState = null,
                radioClock = null,
            )
        }
        val s = activeSession
        activeSession = null
        if (s != null) {
            runCatching { s.close() }
        }
    }

    private fun appendLog(tag: LogTag, message: String) {
        val entry = RawLogEntry(
            id = logSeq.incrementAndGet(),
            timestamp = timeFmt.format(Date()),
            tag = tag,
            message = message,
        )
        _ui.update { state ->
            val updated = (state.logs + entry).takeLast(MAX_LOGS)
            state.copy(logs = updated)
        }
    }

    override fun onCleared() {
        scanner.stopScan()
        liveViewLoopJob?.cancel()
        toastJob?.cancel()
        pttKeepaliveJob?.cancel()
        activeTxJob?.cancel()
        stateSyncJob?.cancel()
        bleStateJob?.cancel()
        val s = activeSession
        activeSession = null
        activeBleTransport = null
        activeTransport = null
        activeRepo = null
        if (s != null) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { s.close() }
            }
        }
        super.onCleared()
    }
}
