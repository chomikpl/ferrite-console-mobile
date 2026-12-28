package com.rt950pro.app

/** Localized copy for the shared navigation and common application workflows. */
fun AppLanguage.tr(pl: String, en: String, ru: String): String = en

/** Backwards-compatible helper for callers that do not yet provide Russian copy. */
fun AppLanguage.tr(pl: String, en: String): String = en

object AppStrings {
    fun navHome(l: AppLanguage) = l.tr("Start", "Home", "Главная")
    fun navLive(l: AppLanguage) = l.tr("Na żywo", "Live", "Эфир")
    fun navChannels(l: AppLanguage) = l.tr("Kanały", "Channels", "Каналы")
    fun navZones(l: AppLanguage) = l.tr("Strefy", "Zones", "Зоны")
    fun navBackups(l: AppLanguage) = l.tr("Kopie zapasowe", "Backups", "Резервные копии")
    fun navTools(l: AppLanguage) = l.tr("Narzędzia", "Tools", "Инструменты")
    fun navSettings(l: AppLanguage) = l.tr("Ustawienia", "Settings", "Настройки")
    fun navMore(l: AppLanguage) = l.tr("Więcej", "More", "Ещё")
    fun redo(l: AppLanguage) = l.tr("Ponów", "Redo", "Повторить")
    fun compare(l: AppLanguage) = l.tr("Porównaj", "Compare", "Сравнить")
    fun bulkEdit(l: AppLanguage) = l.tr("Edycja zbiorcza", "Bulk edit", "Групповое изменение")
    fun duplicate(l: AppLanguage) = l.tr("Duplikuj", "Duplicate", "Создать копию")
    fun createBackup(l: AppLanguage) = l.tr("Utwórz kopię", "Create backup", "Создать резервную копию")
    fun restore(l: AppLanguage) = l.tr("Przywróć", "Restore", "Восстановить")
    fun rename(l: AppLanguage) = l.tr("Zmień nazwę", "Rename", "Переименовать")
    fun delete(l: AppLanguage) = l.tr("Usuń", "Delete", "Удалить")

    fun tabDevice(l: AppLanguage) = l.tr("Urządzenie", "Device", "Устройство")
    fun tabConnection(l: AppLanguage) = l.tr("Połączenie", "Connection", "Подключение")
    fun tabSettings(l: AppLanguage) = l.tr("Ustawienia", "Settings", "Настройки")
    fun tabLogs(l: AppLanguage) = l.tr("Dzienniki", "Logs", "Журналы")
    fun tabAbout(l: AppLanguage) = l.tr("O aplikacji", "About", "О приложении")
    fun tabSat(l: AppLanguage) = l.tr("Satelity", "Satellites", "Спутники")
    fun tabRf(l: AppLanguage) = l.tr("Narzędzia RF", "RF tools", "Радиочастотные инструменты")

    fun connect(l: AppLanguage) = l.tr("Połącz", "Connect", "Подключить")
    fun disconnect(l: AppLanguage) = l.tr("Rozłącz", "Disconnect", "Отключить")
    fun refresh(l: AppLanguage) = l.tr("Odśwież", "Refresh", "Обновить")
    fun pause(l: AppLanguage) = l.tr("Wstrzymaj", "Pause", "Приостановить")
    fun resume(l: AppLanguage) = l.tr("Wznów", "Resume", "Продолжить")
    fun clear(l: AppLanguage) = l.tr("Wyczyść", "Clear", "Очистить")
    fun export(l: AppLanguage) = l.tr("Eksportuj", "Export", "Экспортировать")
    fun cancel(l: AppLanguage) = l.tr("Anuluj", "Cancel", "Отмена")
    fun undo(l: AppLanguage) = l.tr("Cofnij", "Undo", "Отменить")
    fun search(l: AppLanguage) = l.tr("Szukaj", "Search", "Поиск")

    fun connected(l: AppLanguage) = l.tr("Połączono z radiem", "Radio connected", "Радиостанция подключена")
    fun disconnected(l: AppLanguage) = l.tr("Rozłączono", "Disconnected", "Отключено")
    fun reconnecting(l: AppLanguage) = l.tr("Ponowne łączenie…", "Reconnecting…", "Повторное подключение…")
    fun pinRequired(l: AppLanguage) = l.tr("Wymagany PIN (AUTH)", "PIN required (AUTH)", "Требуется PIN (AUTH)")
    fun linkOpen(l: AppLanguage) = l.tr("Połączenie otwarte", "Link open", "Соединение открыто")

    fun dark(l: AppLanguage) = l.tr("Ciemny", "Dark", "Тёмная")
    fun light(l: AppLanguage) = l.tr("Jasny", "Light", "Светлая")
    fun comfortable(l: AppLanguage) = l.tr("Wygodny", "Comfortable", "Комфортный")
    fun compact(l: AppLanguage) = l.tr("Kompaktowy", "Compact", "Компактный")
    fun autoReconnect(l: AppLanguage) = l.tr("Automatyczne ponowne łączenie BLE", "Auto-reconnect BLE", "Автоподключение BLE")
    fun tutorial(l: AppLanguage) = l.tr("Samouczek", "Tutorial", "Обучение")
    fun resetPrefs(l: AppLanguage) = l.tr("Resetuj ustawienia", "Reset preferences", "Сбросить настройки")
    fun devToolsSubtitle(l: AppLanguage) = l.tr(
        "Monitor komunikacji, podgląd Live View, wydajność i raporty",
        "Communication monitor, Live View debugger, performance and reports",
        "Монитор связи, отладка Live View, производительность и отчёты",
    )
    fun appearanceTitle(l: AppLanguage) = l.tr("Wygląd i zachowanie", "Appearance and behavior", "Внешний вид и поведение")
    fun settingsTitle(l: AppLanguage) = l.tr("Ustawienia aplikacji i kopie zapasowe", "App settings and backups", "Настройки приложения и резервные копии")
    fun searchSettings(l: AppLanguage) = l.tr("Szukaj w ustawieniach", "Search settings", "Поиск в настройках")

    fun quickActions(l: AppLanguage) = l.tr("Szybkie działania", "Quick actions", "Быстрые действия")
    fun recentActivity(l: AppLanguage) = l.tr("Ostatnia aktywność", "Recent activity", "Последние события")
    fun viewLogs(l: AppLanguage) = l.tr("Otwórz dzienniki →", "View logs →", "Открыть журналы →")
    fun noEvents(l: AppLanguage) = l.tr("Brak zdarzeń w bieżącej sesji.", "No events in this session yet.", "В этой сессии событий пока нет.")
    fun getStarted(l: AppLanguage) = l.tr("Rozpocznij", "Get started", "Начать")
    fun onboardingTitle(l: AppLanguage) = l.tr("Ferrite Console Mobile", "Ferrite Console Mobile", "Ferrite Console Mobile")
    fun onboardingStep1(l: AppLanguage) = l.tr(
        "1. Połącz radio: otwórz Więcej → Połączenie, uruchom skanowanie BLE i wybierz Radtel RT-950 Pro (FFE0/FFE1).",
        "1. Connect: open More → Connection, scan BLE, and select your Radtel RT-950 Pro (FFE0/FFE1).",
        "1. Подключите радиостанцию: откройте Ещё → Подключение, запустите поиск BLE и выберите Radtel RT-950 Pro (FFE0/FFE1).",
    )
    fun onboardingStep2(l: AppLanguage) = l.tr(
        "2. Live View: aplikacja odświeża subskrypcję ekranu co 5 s; starsze oprogramowanie korzysta z odczytu interfejsu.",
        "2. Live View: the app renews the screen subscription every 5 s and falls back to UI readback on older firmware.",
        "2. Live View: приложение обновляет подписку на экран каждые 5 с; на старой прошивке используется чтение интерфейса.",
    )
    fun onboardingStep3(l: AppLanguage) = l.tr(
        "3. Dev Tools: monitor komunikacji, debugger i dzienniki HEX znajdziesz w Więcej → Ustawienia → Dev Tools.",
        "3. Dev Tools: find the communication monitor, debugger, and raw HEX logs under More → Settings → Dev Tools.",
        "3. Dev Tools: монитор связи, отладчик и журналы HEX находятся в Ещё → Настройки → Dev Tools.",
    )

    fun liveTitle(l: AppLanguage) = l.tr("RT-950 Pro · Ekran", "RT-950 Pro · Screen", "RT-950 Pro · Экран")
    fun liveStreaming(l: AppLanguage) = l.tr("Podgląd na żywo · aktywny", "Live stream · active", "Трансляция · активна")
    fun liveFallback(l: AppLanguage) = l.tr("Podgląd na żywo · tryb interfejsu", "Live view · UI fallback", "Просмотр · режим интерфейса")
    fun liveConnecting(l: AppLanguage) = l.tr("Łączenie ze strumieniem ekranu…", "Connecting to screen stream…", "Подключение к трансляции экрана…")
    fun liveReconnecting(l: AppLanguage) = l.tr("Ponowne łączenie ze strumieniem…", "Reconnecting to screen stream…", "Повторное подключение к трансляции…")
    fun livePaused(l: AppLanguage) = l.tr("Podgląd wstrzymany", "Live view paused", "Просмотр приостановлен")
    fun liveWaiting(l: AppLanguage) = l.tr("Oczekiwanie na ekran radia…", "Waiting for radio screen…", "Ожидание экрана радиостанции…")
    fun liveNotConnected(l: AppLanguage) = l.tr("Radio nie jest połączone", "Radio not connected", "Радиостанция не подключена")
    fun liveNote(l: AppLanguage) = l.tr(
        "Odsłuch audio przez Bluetooth jest wyłączony. PTT ma limit 30 s i zwalnia się po rozłączeniu.",
        "Bluetooth RX audio is disabled. PTT has a 30 s watchdog and releases automatically on disconnect.",
        "Приём аудио через Bluetooth отключён. PTT ограничен 30 с и автоматически отпускается при отключении.",
    )

    fun channelsTitle(l: AppLanguage) = l.tr("Kanały i strefy", "Channels and zones", "Каналы и зоны")
    fun readFromRadio(l: AppLanguage) = l.tr("Odczytaj z radia", "Read from radio", "Прочитать из радиостанции")
    fun writeAndVerify(l: AppLanguage) = l.tr("Zapisz i zweryfikuj", "Write and verify", "Записать и проверить")
    fun backToSettings(l: AppLanguage) = l.tr("← Ustawienia", "← Settings", "← Настройки")
    fun aboutTitle(l: AppLanguage) = l.tr("O aplikacji", "About", "О приложении")
    fun logsTitle(l: AppLanguage) = l.tr("Dzienniki sesji", "Session logs", "Журналы сессии")
    fun deviceTitle(l: AppLanguage) = l.tr("Urządzenie", "Device", "Устройство")
    fun searchLogs(l: AppLanguage) = l.tr("Szukaj w dziennikach", "Search logs", "Поиск в журналах")
    fun all(l: AppLanguage) = l.tr("Wszystkie", "All", "Все")
    fun noMatchingLogs(l: AppLanguage) = l.tr("Brak wpisów pasujących do kryteriów.", "No matching log entries.", "Подходящих записей не найдено.")
}
