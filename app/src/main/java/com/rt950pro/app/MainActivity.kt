package com.rt950pro.app

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rt950pro.session.SessionState
import com.rt950pro.transport.ble.BleLinkState

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            val vm: ConnectionViewModel = viewModel()
            val state by vm.ui.collectAsState()
            val lifecycleOwner = LocalLifecycleOwner.current

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_PAUSE -> vm.onAppPaused()
                        Lifecycle.Event.ON_RESUME -> vm.onAppResumed()
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            FerriteTheme(themeMode = state.prefs.themeMode) {
                val lang = state.prefs.language
                // Programming-first edge-to-edge shell (no redundant device preview tab):
                // Channels · Zones · Backups · Tools · Settings
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                            .imePadding(),
                    ) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when (state.route) {
                                AppRoute.CHANNELS -> ChannelsScreen(vm)
                                AppRoute.ZONES -> ZonesScreen(vm)
                                AppRoute.BACKUPS -> BackupsScreen(vm)
                                AppRoute.TOOLS_HUB -> ToolsHubScreen(state.toolsTab, vm)
                                AppRoute.MORE -> MoreContainerScreen(state.moreTab, vm)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                        AppBottomNav(
                            current = state.route,
                            lang = lang,
                            statusColor = when {
                                state.isConnected && state.sessionState == SessionState.READY -> FerriteColors.Green
                                state.bleLinkState == BleLinkState.RECONNECTING || state.sessionState == SessionState.NEEDS_AUTH -> FerriteColors.Amber
                                else -> Color.Transparent
                            },
                            onSelect = vm::navigateTo,
                        )
                    }

                    state.toastMessage?.let { msg ->
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .clickable { vm.dismissToast() },
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            tonalElevation = 6.dp,
                            shadowElevation = 6.dp,
                        ) {
                            Text(
                                text = msg,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                    if (state.showOnboarding) {
                        OnboardingDialog(lang = lang, onDone = vm::completeOnboarding)
                    }
                    state.updateRelease?.takeIf { state.showUpdateDialog }?.let { release ->
                        AlertDialog(
                            onDismissRequest = vm::dismissUpdate,
                            title = { Text("Update available: ${release.version}") },
                            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Installed: ${packageManager.getPackageInfo(packageName, 0).versionName}")
                                Text("${release.name}\nPublished: ${release.publishedAt}")
                                Text("Download options: ${release.options.joinToString().ifBlank { "No APK available" }}")
                                Text(release.notes.ifBlank { "No release notes." }, maxLines = 12, overflow = TextOverflow.Ellipsis)
                                Text("You can stay on this version or choose UPDATE. Nothing downloads until you press UPDATE.")
                            } },
                            confirmButton = { Button(onClick = vm::consentToUpdate, enabled = release.apkUrl != null) { Text("UPDATE") } },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = vm::dismissUpdate) { Text("STAY ON CURRENT VERSION") } },
                        )
                    }
                    state.updateProgress?.let { progress ->
                        AlertDialog(onDismissRequest = {}, title = { Text("Downloading update") }, text = { Text(progress) },
                            confirmButton = {}, dismissButton = { androidx.compose.material3.TextButton(onClick = vm::cancelUpdateDownload) { Text("CANCEL") } })
                    }
                    state.updateReadyFile?.let {
                        AlertDialog(onDismissRequest = vm::cancelUpdateDownload, title = { Text("Download verified") },
                            text = { Text("The APK passed package and version checks. Continue to Android's installation confirmation?") },
                            confirmButton = { Button(onClick = vm::proceedToInstall) { Text("CONTINUE TO INSTALL") } },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = vm::cancelUpdateDownload) { Text("CANCEL") } })
                    }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolsHubScreen(tab: ToolsTab, vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                ToolsTab.SAT to AppStrings.tabSat(lang),
                ToolsTab.RF to AppStrings.tabRf(lang),
                ToolsTab.BANDS to lang.tr("Pasma/Tryby", "Bands/Modes", "Диапазоны"),
                ToolsTab.APRS to "APRS",
                ToolsTab.SSTV to "SSTV TX",
            ).forEach { (t, label) ->
                PillTab(label = label, selected = tab == t) {
                    vm.selectToolsTab(t)
                }
            }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                ToolsTab.SAT -> SatScreen(vm)
                ToolsTab.RF -> ToolsScreen(vm)
                ToolsTab.BANDS -> BandsModesScreen()
                ToolsTab.APRS -> AprsScreen(vm)
                ToolsTab.SSTV -> SstvScreen(vm)
            }
        }
    }
}

@Composable
private fun MoreContainerScreen(tab: MoreTab, vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                MoreTab.SETTINGS to AppStrings.tabSettings(lang),
                MoreTab.CONNECTION to AppStrings.tabConnection(lang),
                MoreTab.DEVICE to AppStrings.tabDevice(lang),
                MoreTab.LOGS to AppStrings.tabLogs(lang),
                MoreTab.ABOUT to AppStrings.tabAbout(lang),
            ).forEach { (t, label) ->
                PillTab(label = label, selected = tab == t) {
                    vm.selectMoreTab(t)
                }
            }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                MoreTab.SETTINGS -> SettingsBackupScreen(vm)
                MoreTab.CONNECTION -> ConnectionScreen(vm)
                MoreTab.DEVICE -> DeviceScreen(vm)
                MoreTab.LOGS -> LogsScreen(vm)
                MoreTab.DEV_TOOLS -> DevToolsScreen(vm)
                MoreTab.ABOUT -> AboutScreen(vm)
            }
        }
    }
}

@Composable
private fun PillTab(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .background(
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun AppBottomNav(
    current: AppRoute,
    lang: AppLanguage,
    statusColor: Color,
    onSelect: (AppRoute) -> Unit,
) {
    val items = listOf(
        AppRoute.CHANNELS to AppStrings.navChannels(lang),
        AppRoute.ZONES to AppStrings.navZones(lang),
        AppRoute.BACKUPS to AppStrings.navBackups(lang),
        AppRoute.TOOLS_HUB to AppStrings.navTools(lang),
        AppRoute.MORE to AppStrings.navSettings(lang),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 4.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { (route, label) ->
            val selected = current == route
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable { onSelect(route) }
                    .padding(vertical = 8.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (route == AppRoute.MORE && statusColor != Color.Transparent) {
                        StatusDot(statusColor, sizeDp = 6)
                    }
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingDialog(lang: AppLanguage, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Ferrite Console Mobile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "1. Connect your Radtel RT-950 Pro over BLE under Settings → Connection (FFE0/FFE1).",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "2. Manage up to 4000 channels and 512 zones (max 256 ch/zone), with CTCSS/DCS, Undo/Redo, and bulk editing.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "3. Automatic backups are saved persistently before every write and bulk delete. Developer diagnostics live in Settings → Dev Tools.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = onDone) { Text(AppStrings.getStarted(lang)) }
        },
    )
}
