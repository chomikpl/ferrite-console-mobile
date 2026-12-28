package com.rt950pro.app

/**
 * Centralized 3-language localization helper (Polish / English / Russian).
 * Keeps UI copy consistent across navigation, screens, dialogs, and notifications.
 */
fun AppLanguage.tr(pl: String, en: String, ru: String): String = when (this) {
    AppLanguage.PL -> pl
    AppLanguage.EN -> en
    AppLanguage.RU -> ru
}

/** Backwards-compatible 2-arg helper kept for callers not yet passed Russian text. */
fun AppLanguage.tr(pl: String, en: String): String = when (this) {
    AppLanguage.PL -> pl
    AppLanguage.EN -> en
    AppLanguage.RU -> en
}

object AppStrings {
    fun navHome(l: AppLanguage) = l.tr("Start", "Home", "Главная")
    fun navLive(l: AppLanguage) = when (l) {
        AppLanguage.PL -> "Live"
        AppLanguage.EN -> "Live"
        AppLanguage.RU -> "Live"
    }
    fun navChannels(l: AppLanguage) = l.tr("Kanały", "Channels", "Каналы")
    fun navZones(l: AppLanguage) = l.tr("Strefy", "Zones", "Зоны")
    fun navBackups(l: AppLanguage) = l.tr("Kopie", "Backups", "Копии")
    fun navTools(l: AppLanguage) = l.tr("Narzędzia", "Tools", "Инстр.")
    fun navSettings(l: AppLanguage) = l.tr("Ustawienia", "Settings", "Настройки")
    fun navMore(l: AppLanguage) = l.tr("Więcej", "More", "Ещё")
    fun redo(l: AppLanguage) = l.tr("Ponów", "Redo", "Повторить")
    fun compare(l: AppLanguage) = l.tr("Porównaj", "Compare", "Сравнить")
    fun bulkEdit(l: AppLanguage) = l.tr("Masowo", "Bulk edit", "Массово")
    fun duplicate(l: AppLanguage) = l.tr("Duplikuj", "Duplicate", "Дубл.")
    fun createBackup(l: AppLanguage) = l.tr("Utwórz kopię", "Create backup", "Создать копию")
    fun restore(l: AppLanguage) = l.tr("Przywróć", "Restore", "Восст.")
    fun rename(l: AppLanguage) = l.tr("Zmień nazwę", "Rename", "Переим.")
    fun delete(l: AppLanguage) = l.tr("Usuń", "Delete", "Удалить")

    fun tabDevice(l: AppLanguage) = l.tr("Urządzenie", "Device", "Устройство")
    fun tabConnection(l: AppLanguage) = l.tr("Połączenie", "Connection", "Подключение")
    fun tabSettings(l: AppLanguage) = l.tr("Ustawienia", "Settings", "Настройки")
    fun tabLogs(l: AppLanguage) = l.tr("Logi", "Logs", "Журнал")
    fun tabAbout(l: AppLanguage) = l.tr("O aplikacji", "About", "О приложении")

    fun tabSat(l: AppLanguage) = l.tr("Satelity", "Satellites", "Спутники")
    fun tabRf(l: AppLanguage) = l.tr("RF Tools", "RF Tools", "RF инстр.")

    fun connect(l: AppLanguage) = l.tr("Połącz", "Connect", "Подключить")
    fun disconnect(l: AppLanguage) = l.tr("Rozłącz", "Disconnect", "Отключить")
    fun refresh(l: AppLanguage) = l.tr("Odśwież", "Refresh", "Обновить")
    fun pause(l: AppLanguage) = l.tr("Pauza", "Pause", "Пауза")
    fun resume(l: AppLanguage) = l.tr("Wznów", "Resume", "Продолжить")
    fun clear(l: AppLanguage) = l.tr("Wyczyść", "Clear", "Очистить")
    fun export(l: AppLanguage) = l.tr("Eksport", "Export", "Экспорт")
    fun cancel(l: AppLanguage) = l.tr("Anuluj", "Cancel", "Отмена")
    fun undo(l: AppLanguage) = l.tr("Cofnij", "Undo", "Отменить")
    fun search(l: AppLanguage) = l.tr("Szukaj", "Search", "Поиск")

    fun connected(l: AppLanguage) = l.tr("Połączono z radiem", "Radio connected", "Радио подключено")
    fun disconnected(l: AppLanguage) = l.tr("Niepołączono", "Disconnected", "Не подключено")
    fun reconnecting(l: AppLanguage) = l.tr("Ponowne łączenie…", "Reconnecting…", "Переподключение…")
    fun pinRequired(l: AppLanguage) = l.tr("Wymagany PIN (AUTH)", "PIN required (AUTH)", "Требуется PIN (AUTH)")
    fun linkOpen(l: AppLanguage) = l.tr("Połączenie otwarte", "Link open", "Канал открыт")

    fun dark(l: AppLanguage) = l.tr("Ciemny", "Dark", "Тёмная")
    fun light(l: AppLanguage) = l.tr("Jasny", "Light", "Светлая")
    fun comfortable(l: AppLanguage) = l.tr("Wygodny", "Comfortable", "Удобный")
    fun compact(l: AppLanguage) = l.tr("Kompaktowy", "Compact", "Компактный")
    fun autoReconnect(l: AppLanguage) = l.tr("Automatyczne ponowne łączenie BLE", "Auto-reconnect BLE", "Автопереподключение BLE")
    fun tutorial(l: AppLanguage) = l.tr("Samouczek", "Tutorial", "Обучение")
    fun resetPrefs(l: AppLanguage) = l.tr("Reset ustawień", "Reset prefs", "Сброс настроек")
    fun devToolsSubtitle(l: AppLanguage) = l.tr(
        "Monitor komunikacji, debugger Live View, wydajność i raporty",
        "Communication monitor, Live View debugger, performance & reports",
        "Монитор связи, отладчик Live View, производительность и отчёты",
    )
    fun appearanceTitle(l: AppLanguage) = l.tr("Wygląd i zachowanie", "Appearance & behavior", "Внешний вид и поведение")
    fun settingsTitle(l: AppLanguage) = l.tr("Ustawienia aplikacji i backup", "App settings & backup", "Настройки и резервные копии")
    fun searchSettings(l: AppLanguage) = l.tr("Szukaj w ustawieniach", "Search settings", "Поиск в настройках")

    fun quickActions(l: AppLanguage) = l.tr("Szybkie akcje", "Quick actions", "Быстрые действия")
    fun recentActivity(l: AppLanguage) = l.tr("Ostatnia aktywność", "Recent activity", "Последняя активность")
    fun viewLogs(l: AppLanguage) = l.tr("Zobacz logi →", "View logs →", "Открыть журнал →")
    fun noEvents(l: AppLanguage) = l.tr("Brak zdarzeń w bieżącej sesji.", "No events in this session yet.", "В этой сессии пока нет событий.")
    fun getStarted(l: AppLanguage) = l.tr("Zaczynamy", "Get started", "Начать")
    fun onboardingTitle(l: AppLanguage) = l.tr("Ferrite Console Mobile", "Ferrite Console Mobile", "Ferrite Console Mobile")
    fun onboardingStep1(l: AppLanguage) = l.tr(
        "1. Połącz radio: przejdź do Więcej → Połączenie, włącz skan BLE i wybierz Radtel RT-950 Pro (FFE0/FFE1).",
        "1. Connect: open More → Connection, scan BLE, and pick your Radtel RT-950 Pro (FFE0/FFE1).",
        "1. Подключите радио: Ещё → Подключение, сканируйте BLE и выберите Radtel RT-950 Pro (FFE0/FFE1).",
    )
    fun onboardingStep2(l: AppLanguage) = l.tr(
        "2. Live View: aplikacja odnawia subskrypcję ekranu co 5 s i przełącza na odczyt UI na starszym firmware.",
        "2. Live View: renews screen subscription every 5 s and falls back to UI readback on older firmware.",
        "2. Live View: обновляет подписку каждые 5 с и переключается на чтение UI на старой прошивке.",
    )
    fun onboardingStep3(l: AppLanguage) = l.tr(
        "3. Dev Tools: monitor komunikacji, debugger i surowe logi HEX są osobno w Więcej → Ustawienia → Dev Tools.",
        "3. Dev Tools: communication monitor, debugger, and raw HEX logs live separately under More → Settings → Dev Tools.",
        "3. Dev Tools: монитор связи, отладчик и HEX-журналы находятся в Ещё → Настройки → Dev Tools.",
    )

    fun liveTitle(l: AppLanguage) = l.tr("RT-950 Pro · Ekran", "RT-950 Pro · Screen", "RT-950 Pro · Экран")
    fun liveStreaming(l: AppLanguage) = l.tr("Podgląd na żywo · aktywny", "Live stream · active", "Live-поток · активен")
    fun liveFallback(l: AppLanguage) = l.tr("Podgląd na żywo · tryb UI", "Live view · UI fallback", "Live view · режим UI")
    fun liveConnecting(l: AppLanguage) = l.tr("Łączenie ze strumieniem ekranu…", "Connecting screen stream…", "Подключение потока экрана…")
    fun liveReconnecting(l: AppLanguage) = l.tr("Ponowne łączenie ze strumieniem…", "Reconnecting screen stream…", "Переподключение потока…")
    fun livePaused(l: AppLanguage) = l.tr("Podgląd wstrzymany", "Live view paused", "Просмотр на паузе")
    fun liveWaiting(l: AppLanguage) = l.tr("Oczekiwanie na ekran radia…", "Waiting for radio screen…", "Ожидание экрана радио…")
    fun liveNotConnected(l: AppLanguage) = l.tr("Radio niepołączone", "Radio not connected", "Радио не подключено")
    fun liveNote(l: AppLanguage) = l.tr(
        "Odsłuch audio po Bluetooth jest wyłączony. Przycisk PTT ma zabezpieczenie 30 s i automatyczne zwolnienie po rozłączeniu.",
        "Bluetooth RX audio is disabled. PTT has a 30 s watchdog and auto-releases on disconnect.",
        "Приём аудио по Bluetooth отключён. PTT имеет таймер безопасности 30 с и автосброс при обрыве.",
    )

    fun channelsTitle(l: AppLanguage) = l.tr("Kanały i strefy", "Channels & zones", "Каналы и зоны")
    fun readFromRadio(l: AppLanguage) = l.tr("Odczytaj z radia", "Read from radio", "Считать с радио")
    fun writeAndVerify(l: AppLanguage) = l.tr("Zapisz + verify", "Write + verify", "Записать + verify")
    fun backToSettings(l: AppLanguage) = l.tr("← Ustawienia", "← Settings", "← Настройки")
    fun aboutTitle(l: AppLanguage) = l.tr("O aplikacji", "About", "О приложении")
    fun logsTitle(l: AppLanguage) = l.tr("Logi sesji", "Session logs", "Журнал сессии")
    fun deviceTitle(l: AppLanguage) = l.tr("Urządzenie", "Device", "Устройство")
    fun searchLogs(l: AppLanguage) = l.tr("Szukaj w logach", "Search logs", "Поиск в журнале")
    fun all(l: AppLanguage) = l.tr("Wszystkie", "All", "Все")
    fun noMatchingLogs(l: AppLanguage) = l.tr("Brak wpisów spełniających kryteria.", "No matching log entries.", "Нет подходящих записей.")
}
