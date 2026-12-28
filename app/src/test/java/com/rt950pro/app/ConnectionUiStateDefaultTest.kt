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
        assertFalse(st.devToolsEnabled, "Dev tools must be hidden by default")
        assertFalse(st.enableFf31Unlock, "FF31 unlock must stay off by default")
        assertFalse(st.mockSimulateMismatch, "Mock mismatch injection must stay off by default")
        assertFalse(st.showAllBleDevices, "BLE scan must filter to radios by default")
        assertFalse(st.remotePttActive, "Remote PTT must start inactive")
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
    fun `localization returns distinct strings for EN, PL, and RU`() {
        assertEquals("Channels", AppStrings.navChannels(AppLanguage.EN))
        assertEquals("Kanały", AppStrings.navChannels(AppLanguage.PL))
        assertEquals("Каналы", AppStrings.navChannels(AppLanguage.RU))
        assertEquals("Zones", AppStrings.navZones(AppLanguage.EN))
        assertEquals("Strefy", AppStrings.navZones(AppLanguage.PL))
        assertEquals("Зоны", AppStrings.navZones(AppLanguage.RU))
        assertEquals("Redo", AppStrings.redo(AppLanguage.EN))
        assertEquals("Ponów", AppStrings.redo(AppLanguage.PL))
        assertEquals("Повторить", AppStrings.redo(AppLanguage.RU))
    }
}
