package com.rt950pro.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectionUiStateDefaultTest {
    @Test
    fun `default UI state is English-first programming suite with dev tools hidden`() {
        val st = ConnectionUiState()
        assertFalse(st.devToolsEnabled)
        assertTrue(st.enableFf31Unlock)
        assertFalse(st.mockSimulateMismatch)
        assertFalse(st.showAllBleDevices)
        assertFalse(st.remotePttActive)
        assertNull(st.liveViewSnapshot)
        assertEquals(AppRoute.CHANNELS, st.route)
        assertEquals(AppLanguage.EN, st.prefs.language)
        assertEquals(AppThemeMode.DARK, st.prefs.themeMode)
        assertTrue(st.prefs.autoReconnectEnabled)
        assertEquals(0L, st.commMetrics.txBytes)
        assertEquals(0L, st.commMetrics.rxBytes)
        assertFalse(st.devMonitorPaused)
        assertEquals(0, st.unsavedChannelChanges)
        assertFalse(st.canUndo)
        assertFalse(st.canRedo)
    }

    @Test
    fun `all language selections render English copy`() {
        AppLanguage.values().forEach { language ->
            assertEquals("Channels", AppStrings.navChannels(language))
            assertEquals("Zones", AppStrings.navZones(language))
            assertEquals("Redo", AppStrings.redo(language))
            assertEquals("Connect", AppStrings.connect(language))
            assertEquals("Settings", AppStrings.navSettings(language))
        }
    }
}
