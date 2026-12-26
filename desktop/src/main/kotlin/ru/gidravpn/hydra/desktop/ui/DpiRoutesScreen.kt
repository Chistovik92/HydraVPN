package ru.gidravpn.hydra.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import ru.gidravpn.hydra.desktop.Status
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.data.dpi.DpiArgs
import ru.gidravpn.hydra.data.dpi.DpiEngine
import ru.gidravpn.hydra.data.dpi.DpiProbe
import ru.gidravpn.hydra.data.dpi.DpiScanLevel
import ru.gidravpn.hydra.data.dpi.DpiSettings
import ru.gidravpn.hydra.data.dpi.DpiStrategies
import ru.gidravpn.hydra.desktop.core.DpiEngineChoice
import ru.gidravpn.hydra.desktop.core.Zapret1Preset
import ru.gidravpn.hydra.desktop.core.Zapret2Args
import ru.gidravpn.hydra.desktop.core.Zapret2Preset
import ru.gidravpn.hydra.desktop.core.packetPresets
import ru.gidravpn.hydra.data.geo.CustomGeoSource
import ru.gidravpn.hydra.data.geo.GeoKind
import ru.gidravpn.hydra.data.geo.GeoSources
import ru.gidravpn.hydra.data.model.Engine
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.routing.RouteConfig
import ru.gidravpn.hydra.data.routing.RouteGroup
import ru.gidravpn.hydra.data.tgws.TgWsPreset
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Icon
import ru.gidravpn.hydra.data.routing.RouteKind
import ru.gidravpn.hydra.data.routing.RouteRule
import ru.gidravpn.hydra.data.routing.RouteTarget
import ru.gidravpn.hydra.data.routing.viaOf
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.UiState
import java.text.DateFormat
import java.util.Date

private val kindNames = mapOf(
    RouteKind.APP to "Приложение (Android)", RouteKind.PROCESS to "Программа", RouteKind.DOMAIN to "Домен", RouteKind.SUFFIX to "Суффикс домена",
    RouteKind.KEYWORD to "Ключевое слово", RouteKind.REGEX to "Regex", RouteKind.CIDR to "Диапазон IP", RouteKind.SRC_CIDR to "IP клиента",
    RouteKind.PORT to "Порт", RouteKind.PROTOCOL to "Протокол (tls, http, quic…)", RouteKind.NETWORK to "Сеть (tcp/udp)",
    RouteKind.GEOIP to "Страна (IP)", RouteKind.GEOSITE to "Страна (домены)",
)

private fun targetName(t: String, servers: List<ServerProfile>, groups: List<RouteGroup>): String = when (t) {
    RouteTarget.PROXY -> "VPN"
    RouteTarget.DIRECT -> "Напрямую"
    RouteTarget.DPI -> "Обход DPI"
    RouteTarget.TGWS -> "Telegram по WebSocket"
    RouteTarget.BLOCK -> "Блок"
    else -> RouteTarget.nodeId(t)?.let { id -> servers.firstOrNull { it.id == id }?.name }
        ?: groups.firstOrNull { it.tag == t }?.let { "◎ ${it.name}" } ?: t
}

/** Разделы вкладок «Маршрутизации» (0.7.14): на каждую вкладку — свой набор. */
internal fun androidx.compose.foundation.lazy.LazyListScope.sitesRulesItems(c: AppController, ui: UiState) { item { RulesSection(c, ui, programs = false) } }
internal fun androidx.compose.foundation.lazy.LazyListScope.programRulesItems(c: AppController, ui: UiState) { item { RulesSection(c, ui, programs = true) } }
internal fun androidx.compose.foundation.lazy.LazyListScope.dpiItems(c: AppController, ui: UiState) {
    item { DpiWizardSection(c, ui) }
    item { DpiSection(c, ui) }
    item { DpiProbeSettingsSection(c, ui) }
    item { TgWsSection(c, ui) }
    item { TelegramProxySection(c, ui) }
}
internal fun androidx.compose.foundation.lazy.LazyListScope.exitsItems(c: AppController, ui: UiState) {
    item { GroupsSection(c, ui) }
    item { ChainsSection(c, ui) }
}
internal fun androidx.compose.foundation.lazy.LazyListScope.geoLayerItems(c: AppController, ui: UiState) { item { GeoLayerSection(c, ui) } }

private val dpiAvailable get() = Platform.bundledByeDpi() != null || Platform.bundledSpoofDpi() != null

/** Что открыто в списке «Движок» вкладки «Обход DPI» — см. [ru.gidravpn.hydra.desktop.core.DpiEngineChoice]. */
internal fun dpiEngineChoice(ui: UiState): DpiEngineChoice =
    ru.gidravpn.hydra.desktop.core.dpiEngineChoice(ui.data.settings.dpiEngine, ui.data.settings.routing.routes.dpi.engine)

@Composable
private fun DpiWizardSection(c: AppController, ui: UiState) {
    val probe by c.dpiProbe.collectAsState()
    val choice = dpiEngineChoice(ui)
    Section("Подобрать обход за меня") {
        val ps = ui.data.settings.routing.routes.dpi.probe
        when (choice) {
            is DpiEngineChoice.Proxy -> {
                val engine = choice.engine
                Text("Отметьте, что должно открываться. Hydra переберёт готовые стратегии движка $engine на вашем подключении и покажет лучшие.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (Platform.bundledDpi(engine) == null) {
                    Text("$engine не вошёл в эту сборку — подбор недоступен.", color = Warn, fontSize = 12.sp)
                    return@Section
                }
            }
            is DpiEngineChoice.Packet -> {
                val engine = choice.engine
                Text("Отметьте, что должно открываться. Hydra по очереди запустит стратегии движка ${engine.title} на этой системе и проверит сайты напрямую — так же, как ими пользуется браузер и остальные программы.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!c.packetAvailable(engine)) {
                    Text("${engine.title} не вошёл в эту сборку — подбор недоступен.", color = Warn, fontSize = 12.sp)
                    return@Section
                }
                if (!c.isElevated) Text("Для запуска ${engine.exe} нужны права администратора — перезапустите Hydra от его имени.", color = Warn, fontSize = 12.sp)
            }
        }
        var extra by remember { mutableStateOf("") }
        var listsDialog by remember { mutableStateOf(false) }
        var showAll by remember { mutableStateOf(false) }
        val chosen = ps.selectedSites().keys.map { groupNames[it] ?: it }.joinToString(", ").ifEmpty { "Ничего не выбрано" }
        Box {
            OutlinedTextField(chosen, {}, Modifier.fillMaxWidth(), readOnly = true, singleLine = true, label = { Text("Списки доменов") },
                trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
            Box(Modifier.matchParentSize().clickable { listsDialog = true })
        }
        if (listsDialog) SiteListsDialog(c, ui) { listsDialog = false }
        OutlinedTextField(extra, { extra = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Свой сайт (необязательно), например example.com") })
        // Уровень скана (0.8.6, blockcheck2 SCANLEVEL): быстро / стандартно / принудительно. Хранится в настройках подбора.
        Text("Глубина проверки", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChipRow {
            DpiScanLevel.entries.forEach { l ->
                val title = when (l) {
                    DpiScanLevel.QUICK -> "Быстро (первые стратегии, стоп на первой удаче)"
                    DpiScanLevel.STANDARD -> "Стандартно (все готовые стратегии)"
                    DpiScanLevel.FORCE -> "Принудительно (всё подряд, даже если сайты открываются без обхода)"
                }
                FilterChip(selected = ps.scan == l, onClick = { c.setProbe { it.copy(scan = l) } }, label = { Text(title) })
            }
        }
        // По какому протоколу обращаться к сайтам (blockcheck2: отдельные проверки https tls 1.2 / tls 1.3 / http3).
        Text("Как обращаться к сайтам", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChipRow {
            DpiProbe.Protocol.entries.forEach { p ->
                val title = when (p) {
                    DpiProbe.Protocol.AUTO -> "Как обычно (TLS 1.2 или 1.3)"
                    DpiProbe.Protocol.TLS12 -> "Только TLS 1.2"
                    DpiProbe.Protocol.TLS13 -> "Только TLS 1.3"
                    DpiProbe.Protocol.HTTP3 -> "Только HTTP/3 (QUIC)"
                }
                // Честно: чего платформа не умеет — помечаем, а не выдаём поддельный результат.
                FilterChip(selected = ps.protocol == p, onClick = { c.setProbe { it.copy(protocol = p) } },
                    label = { Text(if (DpiProbe.supports(p)) title else "$title — недоступно на этой платформе") })
            }
        }
        if (probe.running) OutlinedButton(onClick = { c.cancelProbe() }) { Text("Остановить") }
        else Button(onClick = {
            when (choice) {
                is DpiEngineChoice.Proxy -> c.probeDpi(extra, ps.scan, ps.protocol)
                is DpiEngineChoice.Packet -> c.probePacket(choice.engine, extra, ps.scan, ps.protocol)
            }
        }) { Text("Начать подбор") }
        if (ui.active && ui.data.settings.mode == ru.gidravpn.hydra.desktop.ConnectionMode.TUN)
            Text("Идёт подключение в режиме TUN: проверка пойдёт через VPN. Отключитесь для честного результата.", color = Warn, fontSize = 12.sp)
        // 0.8.6: пакетный движок правит пакеты всех программ — и проверки мастера; результат тогда ничего не говорит о стратегии.
        if (ui.zapret2Running)
            Text("Работает ${ui.packetEngine.title}: он уже режет и подменяет пакеты, поэтому любая стратегия покажется рабочей. Выберите его в списке «Движок» и выключите «Перехватывать пакеты» для честного результата.",
                color = Warn, fontSize = 12.sp)
        if (probe.running) {
            LinearProgressIndicator(progress = { if (probe.total == 0) 0f else probe.done.toFloat() / probe.total }, Modifier.fillMaxWidth())
            Text("Проверено ${probe.done} из ${probe.total}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        probe.error?.let { Text(it, color = Danger, fontSize = 12.sp) }
        if (probe.finished && probe.ipBlocked.isNotEmpty()) {
            // 0.8.5: не открывается ни с одной стратегией и серверы не отвечают даже по TCP — блокировка по IP.
            val names = probe.ipBlocked.joinToString(", ") { groupNames[it] ?: it }
            Text("$names: серверы не отвечают даже на уровне TCP — провайдер блокирует по IP. Обход DPI здесь не поможет, подключитесь через VPN-сервер.",
                color = Danger, fontSize = 12.sp)
        }
        // 0.8.6 (логика blockcheck2): подмена DNS, подмена ответа редиректом, неразрешающиеся домены.
        if (probe.finished || probe.unresolved.isNotEmpty()) {
            val names = { s: Set<String> -> s.joinToString(", ") { groupNames[it] ?: it } }
            if (probe.dnsHijack.isNotEmpty()) Text("${names(probe.dnsHijack)}: DNS отдаёт только заглушки вместо адресов — провайдер подменяет DNS. Обход DPI это не исправит: выберите шифрованный «DNS (внутри туннеля)».",
                color = Danger, fontSize = 12.sp)
            if (probe.dnsMismatch.isNotEmpty()) Text("${names(probe.dnsMismatch)}: системный DNS отвечает иначе, чем публичный (8.8.8.8, 1.1.1.1), — ни один адрес сайта не совпал. Провайдер может подменять DNS. Обход DPI это не исправит: выберите шифрованный «DNS (внутри туннеля)».",
                color = Danger, fontSize = 12.sp)
            if (probe.httpRedirect.isNotEmpty()) Text("${names(probe.httpRedirect)}: по обычному HTTP провайдер отвечает редиректом на чужой сайт — DPI подменяет ответы, обход нужен.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (probe.unresolved.isNotEmpty()) Text("${names(probe.unresolved)}: домены не разрешаются в IP-адреса. Проверьте подключение и DNS.",
                color = Danger, fontSize = 12.sp)
            // 0.8.6 (blockcheck2, check_dpi_ip_block): подмена IP; curl_test_https_tls12 / tls13 без обхода.
            if (probe.ipSubstituted.isNotEmpty()) Text("${names(probe.ipSubstituted)}: открывается, если соединяться с чужым адресом — провайдер блокирует по IP, а не по имени. Стратегии обхода DPI здесь не помогут, подключитесь через VPN-сервер.",
                color = Danger, fontSize = 12.sp)
            if (probe.sniBlock.isNotEmpty()) Text("${names(probe.sniBlock)}: адреса отвечают, но соединение режется по имени домена — именно для этого нужны стратегии обхода DPI.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (probe.tls12Opens.isNotEmpty()) Text("${names(probe.tls12Opens)}: без обхода сайт открывается по принудительному TLS 1.2, но не по TLS 1.3 — DPI режет соединения TLS 1.3.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (probe.tls13Opens.isNotEmpty()) Text("${names(probe.tls13Opens)}: без обхода сайт открывается по принудительному TLS 1.3, но не по TLS 1.2 — DPI режет соединения TLS 1.2.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (probe.cleanUnavailable) Text("${ps.cleanHost} не открывается без обхода — проверка подмены IP пропущена.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // Выбранного протокола платформа не умеет («tests disabled» у blockcheck2) — честно, без поддельных результатов.
        if (ps.protocol in probe.unavailable) {
            val p = when (ps.protocol) {
                DpiProbe.Protocol.TLS12 -> "TLS 1.2"; DpiProbe.Protocol.TLS13 -> "TLS 1.3"; DpiProbe.Protocol.HTTP3 -> "HTTP/3"; DpiProbe.Protocol.AUTO -> ""
            }
            Text("Проверка «$p» недоступна на этой платформе: клиент не умеет принудительно использовать этот протокол.", color = Danger, fontSize = 12.sp)
        }
        probe.baseline?.let { b ->
            Text(if (b.percent >= 95) "Без обхода уже открывается ${b.percent}% сайтов — скорее всего, обход вам не нужен." else "Без обхода открывается только ${b.percent}% сайтов.",
                fontSize = 12.sp, color = if (b.percent >= 95) Accent else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val packet = probe.packetEngine
        if (packet == null && probe.results.isNotEmpty() && choice is DpiEngineChoice.Proxy && probe.engine != choice.engine)
            Text("Результаты найдены движком ${probe.engine.label}: «Использовать» переключит движок обхода на него.", fontSize = 12.sp, color = Warn)
        if (packet != null && (choice as? DpiEngineChoice.Packet)?.engine != packet)
            Text("Результаты найдены движком ${packet.title}: «Использовать» выберет его в списке «Движок».", fontSize = 12.sp, color = Warn)
        (if (showAll) probe.results else probe.results.take(3)).forEachIndexed { i, r -> StrategyResult(c, i, r, best = i == 0, engine = probe.engine, packet = packet) }
        if (probe.results.size > 3) OutlinedButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Свернуть" else "Показать все результаты (${probe.results.size})") }
        // (и не пишем «ничего не помогло», когда выбранного протокола платформа не умеет — об этом строка выше)
        if (probe.finished && ps.protocol !in probe.unavailable && (probe.results.isNotEmpty() || (probe.baseline?.percent ?: 0) < 95)) Text(
            if (probe.results.firstOrNull()?.ok ?: 0 == 0) "Ничего не помогло. Попробуйте «Стандартно», «Принудительно» или другое подключение."
            else if (packet != null) "Готово. «Использовать» сохраняет стратегию движка ${packet.title} и выбирает его в списке «Движок» — запуск ниже, кнопкой-переключателем."
            else "Готово. «Использовать» включает обход для трафика напрямую; «Сохранить профилем» добавляет отдельный профиль «Обход DPI».",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Вариант списка «Движок»: прокси профиля «Обход DPI» (ByeDPI / SpoofDPI) либо пакетный движок (zapret / zapret2). */
private data class EngineOpt(val id: String, val label: String, val packet: Boolean)

/**
 * «Обход DPI для трафика напрямую» (0.8.6-b2): один список «Движок» — ByeDPI, SpoofDPI (локальный прокси профиля
 * «Обход DPI») и, где входят в сборку, пакетные zapret и zapret2 (`winws` / `winws2`). Пакетный движок — не прокси:
 * он правит пакеты всех программ системы, пока его не остановят, и работает независимо от подключения Hydra
 * (кроме режима TUN и PPTP).
 */
@Composable
private fun DpiSection(c: AppController, ui: UiState) {
    val dpi = ui.data.settings.routing.routes.dpi
    val choice = dpiEngineChoice(ui)
    var picker by remember { mutableStateOf(false) }
    var enginePicker by remember { mutableStateOf(false) }
    Section("Обход DPI для трафика напрямую") {
        // Движок (0.8.6): ByeDPI или SpoofDPI; 0.8.6-b2 — ещё пакетные zapret и zapret2. У движков разные аргументы, поэтому смена движка заменяет и стратегию.
        val options = DpiEngine.entries.map { EngineOpt(it.id, it.label, packet = false) } +
            ru.gidravpn.hydra.desktop.core.ZapretEngine.entries
                .filter { c.packetAvailable(it) || (choice is DpiEngineChoice.Packet && choice.engine == it) }
                .map { EngineOpt(it.id, it.title, packet = true) }
        val current = when (choice) {
            is DpiEngineChoice.Proxy -> EngineOpt(choice.engine.id, choice.engine.label, packet = false)
            is DpiEngineChoice.Packet -> EngineOpt(choice.engine.id, choice.engine.title, packet = true)
        }
        Box {
            OutlinedTextField(current.label, {}, Modifier.fillMaxWidth(), readOnly = true, singleLine = true,
                label = { Text("Движок") }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
            Box(Modifier.matchParentSize().clickable { enginePicker = true })
        }
        if (enginePicker) PickDialog("Движок обхода DPI", options, current, { _, e -> e.label }, { e ->
            if (e.packet) c.setDpiEngine(e.id) else c.showProxyEngine(DpiEngine.fromId(e.id))
            enginePicker = false
        }, { enginePicker = false })

        when (choice) {
            is DpiEngineChoice.Proxy -> ProxyEngine(c, ui, choice.engine, dpi, picker, { picker = it })
            is DpiEngineChoice.Packet -> PacketEngine(c, ui, choice.engine)
        }
    }
}

/** Прокси-движок профиля «Обход DPI» (ByeDPI / SpoofDPI): режет и подделывает первые пакеты соединения, это не VPN. */
@Composable
private fun ProxyEngine(c: AppController, ui: UiState, engine: DpiEngine, dpi: DpiSettings, picker: Boolean, setPicker: (Boolean) -> Unit) {
    val presets = DpiStrategies.presets(engine)
    Text("Локальный движок ($engine) — прокси, который режет и подделывает первые пакеты соединения, чтобы DPI провайдера не узнал сайт. Это не VPN: ваш IP он не скрывает.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Пускать трафик «напрямую» через обход DPI", Modifier.weight(1f))
        Switch(checked = dpi.enabled, onCheckedChange = { v -> c.setDpi { it.copy(enabled = v) } }, enabled = Platform.bundledDpi(engine) != null)
    }
    val idx = presets.indexOf(dpi.strategy)
    Box {
        OutlinedTextField(if (idx >= 0) "Готовая стратегия ${idx + 1} из ${presets.size}" else "Своя", {}, Modifier.fillMaxWidth(),
            readOnly = true, singleLine = true, label = { Text("Стратегия") }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
        Box(Modifier.matchParentSize().clickable { setPicker(true) })
    }
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text(dpi.strategy, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    var custom by remember(dpi.strategy) { mutableStateOf(dpi.strategy) }
    OutlinedTextField(custom, { custom = it }, Modifier.fillMaxWidth(),
        label = { Text("Или впишите свою (аргументы движка, для опытных)") }, isError = !DpiArgs.isUsable(custom, engine))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { c.setDpi { it.copy(strategy = custom.trim().ifBlank { defaultStrategy(it.engine) }) } }) { Text("Применить") }
        OutlinedButton(onClick = { c.addByeDpiProfile(dpi.strategy) }) { Text("Добавить профиль «Обход DPI»") }
    }
    if (picker) PickDialog("Выберите стратегию", presets, dpi.strategy, { i, s -> "${i + 1}. $s" },
        { s -> c.setDpi { it.copy(strategy = s) }; setPicker(false) }, { setPicker(false) })
}

/**
 * Пакетный движок (zapret — `winws`, zapret2 — `winws2`, 0.8.6-b2): перехват на уровне пакетов через WinDivert.
 * Работает независимо от профиля «Обход DPI» и не заменяет его: пока движок запущен, Hydra может быть не подключена
 * или подключена в режиме «Системный прокси». Стратегии — готовые пресеты или своя строка; подбор — в мастере выше.
 */
@Composable
private fun PacketEngine(c: AppController, ui: UiState, engine: ru.gidravpn.hydra.desktop.core.ZapretEngine) {
    val s = when (engine) {
        ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET -> ui.data.settings.zapret
        ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2 -> ui.data.settings.zapret2
    }
    var customDraft by remember(engine, s.custom) { mutableStateOf(s.custom) }
    val check = Zapret2Args.build(engine, s.copy(custom = customDraft))
    val running = ui.zapret2Running && ui.packetEngine == engine
    val available = c.packetAvailable(engine)
    Text("$engine — перехват на уровне пакетов (${engine.exe}): режет и подменяет первые пакеты соединений всех программ этой системы, чтобы DPI провайдера не узнал сайт. Это не VPN: ваш IP он не скрывает.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Перехватывать пакеты (работает для всех программ, пока не отключено)", Modifier.weight(1f))
        Switch(checked = running, onCheckedChange = { on -> if (on) c.startZapret() else c.stopZapret2() },
            enabled = !ui.zapret2Busy && (running || (!ui.zapret2Running && check.error == null && available)))
    }
    if (ui.zapret2Busy) OutlinedButton(onClick = {}, enabled = false) { Text("Подождите…") }
    val status = when {
        running -> "Перехват идёт: пакеты программ этой системы режутся и подменяются, пока $engine не остановлен."
        ui.zapret2Busy -> "Запуск или остановка…"
        !available -> "Для $engine нужны Windows 10 или новее (x64 или x86) — в этой сборке его нет."
        !c.isElevated -> "Hydra запущена без прав администратора — ${engine.exe} (перехват пакетов) без них не стартует."
        ui.zapret2Running -> "Работает ${ui.packetEngine.title}: остановите его, чтобы запустить $engine."
        ui.active && ui.operationalSettings?.mode == ru.gidravpn.hydra.desktop.ConnectionMode.TUN ->
            "Hydra подключена в режиме TUN: перехваченные пакеты уйдут в туннель. Отключите Hydra или выберите «Системный прокси»."
        ui.active -> "Hydra подключена в режиме «Системный прокси» — с ним $engine работает."
        else -> "Остановлен."
    }
    Text(status, color = if (running) Accent else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
    if (!c.isElevated && c.elevationAvailable && available) {
        OutlinedButton(onClick = { c.relaunchElevated() }) { Text("Перезапустить от администратора") }
    }
    ui.zapret2Error?.takeIf { ui.packetEngine == engine }?.let { err -> Text(err, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }

    var presetPicker by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(packetPresets.firstOrNull { it.first == s.preset.name }?.second ?: s.preset.title, {}, Modifier.fillMaxWidth(),
            readOnly = true, singleLine = true, label = { Text("Стратегия") }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
        Box(Modifier.matchParentSize().clickable { presetPicker = true })
    }
    if (presetPicker) PickDialog("Стратегия $engine", packetPresets.map { it.first }, s.preset.name, { _, n -> packetPresets.first { it.first == n }.second },
        { n -> c.updatePacket(engine) { it.copy(preset = Zapret2Preset.of(n)) }; presetPicker = false }, { presetPicker = false })
    Text(when (engine) {
        ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET -> Zapret1Preset.of(s.preset.name).note
        else -> s.preset.note
    }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
    val strategy = ru.gidravpn.hydra.desktop.core.packetStrategy(engine, s)
    if (s.preset == Zapret2Preset.CUSTOM) {
        OutlinedTextField(
            value = customDraft,
            onValueChange = { customDraft = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(if (engine == ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET) "Профили winws" else "Профили winws2") },
            isError = check.error != null,
            minLines = 3,
            maxLines = 6,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { c.updatePacket(engine) { it.copy(custom = customDraft) } }, enabled = check.error == null) { Text("Сохранить") }
        }
        check.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
    } else {
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(strategy, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Text(
        "Перехватываются только порты, названные в стратегии (--filter-tcp, --filter-udp); остальной трафик $engine не трогает. " +
            "Готовую стратегию для вашего провайдера найдёт «Подобрать обход за меня» выше.",
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(checked = s.debug, onCheckedChange = { v -> c.updatePacket(engine) { it.copy(debug = v) } })
        Text("Писать в журнал подробный вывод ${engine.exe}", fontSize = 12.sp)
    }
}

/** Стратегия по умолчанию движка. */
internal fun defaultStrategy(engine: DpiEngine): String = DpiStrategies.defaultFor(engine)

@Composable
private fun TgWsSection(c: AppController, ui: UiState) {
    val on = TgWsPreset.isApplied(ui.data.settings.routing.routes.rules)
    Section("Telegram по WebSocket") {
        Text("Когда Telegram не грузится даже с обходом DPI: его трафик идёт к серверам Telegram по WebSocket поверх TLS (kws*.web.telegram.org) " +
            "вместо обычного TCP, который провайдеры душат. Свой сервер не нужен. ",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Пускать Telegram через WebSocket", Modifier.weight(1f))
            Switch(checked = on, onCheckedChange = { c.toggleTgWsPreset() })
        }
        // 0.8.5: если серверы Telegram заблокированы по IP — WebSocket идёт через Cloudflare.
        val cf = ui.data.settings.routing.routes.tgws
        var cfProxy by remember(cf.cfProxyDomain) { mutableStateOf(cf.cfProxyDomain) }
        var workers by remember(cf.workerDomains) { mutableStateOf(cf.workerDomains.joinToString(", ")) }
        Text("Когда серверы Telegram недоступны по IP, WebSocket идёт через Cloudflare: через домен проекта (записи kws* на нём уже заведены) " +
            "или через ваш Worker. MTProto зашифрован, Cloudflare видит только шифротекст.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(cfProxy, { cfProxy = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Свой домен CfProxy (необязательно; пусто — выключено)") })
        OutlinedTextField(workers, { workers = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Свой Cloudflare Worker (необязательно), несколько — через запятую") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { c.setTgWsCloudflare(ru.gidravpn.hydra.data.tgws.TgWsCloudflare(cfProxy, ru.gidravpn.hydra.data.tgws.TgWsCloudflare.parseWorkers(workers))) }) {
                Text("Применить")
            }
            TextButton(onClick = {
                cfProxy = ru.gidravpn.hydra.data.tgws.TgWsCloudflare.DEFAULT_CF_PROXY_DOMAIN; workers = ""
                c.setTgWsCloudflare(ru.gidravpn.hydra.data.tgws.TgWsCloudflare(cfProxyDomain = ru.gidravpn.hydra.data.tgws.TgWsCloudflare.DEFAULT_CF_PROXY_DOMAIN))
            }) { Text("Сбросить") }
        }
    }
}

/** Варианты выхода для списка: VPN, напрямую, обход DPI, Telegram WS, блок, группы, серверы. */
private fun exitOptions(cfg: RouteConfig, servers: List<ServerProfile>): List<Pair<String, String>> {
    val nodes = servers.filter { it.protocol?.engine == Engine.SINGBOX || it.protocol?.engine == Engine.OPENFLUX || it.protocol?.engine == Engine.OLCRTC }
    return (listOf(RouteTarget.PROXY, RouteTarget.DIRECT, RouteTarget.DPI, RouteTarget.TGWS, RouteTarget.BLOCK) + cfg.groups.map { it.tag } + nodes.map { RouteTarget.node(it.id) })
        .map { it to targetName(it, servers, cfg.groups) }
}

/** Правила «что → через какой выход»: [programs] — по программам (ПК), иначе сайты, IP, страны, порты. */
@Composable
private fun RulesSection(c: AppController, ui: UiState, programs: Boolean) {
    val cfg = ui.data.settings.routing.routes
    val servers = ui.data.servers
    val presetRules = remember { TgWsPreset.rules().toSet() }
    val rules = cfg.rules.filter { r -> r !in presetRules && if (programs) r.kind == RouteKind.PROCESS else (r.kind != RouteKind.PROCESS && r.kind != RouteKind.APP) }
    val tgOn = !programs && TgWsPreset.isApplied(cfg.rules)
    val exits = exitOptions(cfg, servers)
    Section(if (programs) "Свой выход для программы" else "Правила для сайтов, IP, стран и портов") {
        Text(if (programs) "Например: одна программа — через выбранный сервер или обход DPI, остальные — по режиму выше. Имя процесса (chrome.exe, firefox) или полный путь."
            else "Что подходит → какой выход. Правила проверяются сверху вниз, срабатывает первое подходящее.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (rules.isEmpty() && !tgOn) Text("Правил пока нет", fontSize = 12.sp)
        if (tgOn) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Telegram  →  ${targetName(RouteTarget.TGWS, servers, cfg.groups)}", Modifier.weight(1f), fontSize = 13.sp)
            TextButton(onClick = { c.toggleTgWsPreset() }) { Text("Удалить", color = Danger) }
        }
        rules.forEach { r ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text((if (r.invert) "НЕ " else "") + "${kindNames[r.kind]}  ${r.value}" + (if (r.group.isNotBlank()) " [${r.group}]" else "") +
                    "  →  ${targetName(r.target, servers, cfg.groups)}", Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { c.removeRouteRule(r) }) { Text("Удалить", color = Danger) }
            }
        }
        var kind by remember { mutableStateOf(RouteKind.DOMAIN) }
        var value by remember { mutableStateOf("") }
        var target by remember { mutableStateOf(RouteTarget.DIRECT) }
        var invert by remember { mutableStateOf(false) }
        var group by remember { mutableStateOf("") }
        var more by remember { mutableStateOf(false) }
        val kinds = RouteKind.entries.filter { it != RouteKind.APP && it != RouteKind.PROCESS }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            if (programs) {
                OutlinedTextField(value, { value = it }, Modifier.weight(1f), singleLine = true, label = { Text("Программа: имя процесса или путь") })
            } else {
                DropField("Условие", kindNames.getValue(kind), kinds.map { it to kindNames.getValue(it) }, { kind = it }, Modifier.weight(0.45f), selected = kind)
                OutlinedTextField(value, { value = it }, Modifier.weight(0.55f), singleLine = true, label = { Text(kindHints.getValue(kind)) })
            }
        }
        DropField("Выход", targetName(target, servers, cfg.groups), exits, { target = it }, selected = target)
        if (!programs) {
            TextButton(onClick = { more = !more }) { Text((if (more) "▾ " else "▸ ") + "Дополнительно") }
            if (more) {
                Text("«НЕ» переворачивает условие. Правила с одной меткой склеиваются по «И» (например, порт 443 И страна).",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = invert, onClick = { invert = !invert }, label = { Text("НЕ") })
                    OutlinedTextField(group, { group = it }, Modifier.weight(1f), singleLine = true, label = { Text("Метка группы «И» (необязательно)") })
                }
            }
        }
        ChipRow {
            Button(onClick = {
                if (value.isNotBlank()) { c.addRouteRule(RouteRule(if (programs) RouteKind.PROCESS else kind, value.trim(), target, invert, group.trim())); value = "" }
            }) { Text("Добавить правило") }
            if (!programs) {
                OutlinedButton(onClick = { c.applyBlockedRuPreset() }) { Text("Заблокированное в РФ → обход DPI") }
                OutlinedButton(onClick = { c.toggleTgWsPreset() }) { Text(if (tgOn) "Telegram → WebSocket ✓" else "Telegram → WebSocket") }
            }
        }
    }
}

private val kindHints = mapOf(
    RouteKind.DOMAIN to "Домен, например example.com", RouteKind.SUFFIX to "Окончание домена, например .ru", RouteKind.KEYWORD to "Слово в домене, например google",
    RouteKind.REGEX to "Регулярное выражение для домена", RouteKind.CIDR to "Диапазон IP, например 149.154.160.0/20", RouteKind.SRC_CIDR to "IP клиента или диапазон (раздача в сеть)",
    RouteKind.PORT to "Порт или диапазон: 443 или 6881-6889", RouteKind.PROTOCOL to "Протокол: tls, http, quic, dns…", RouteKind.NETWORK to "tcp или udp",
    RouteKind.GEOIP to "Код страны или набор, например ru", RouteKind.GEOSITE to "Набор доменов, например category-ru, youtube",
    RouteKind.APP to "Приложение", RouteKind.PROCESS to "Программа",
)

@Composable
private fun GroupsSection(c: AppController, ui: UiState) {
    val cfg = ui.data.settings.routing.routes
    val servers = ui.data.servers
    val nodes = servers.filter { it.protocol?.engine == Engine.SINGBOX || it.protocol?.engine == Engine.OPENFLUX || it.protocol?.engine == Engine.OLCRTC }
    Section("Группы выходов") {
        Text("Автоматически (самый быстрый живой выход, с переключением при сбое) или ручной выбор. Группа может быть целью правила или членом другой группы.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        cfg.groups.forEach { g ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("◎ ${g.name} · ${if (g.type == RouteGroup.TYPE_URLTEST) "авто" else "ручной"}: " + g.members.joinToString { targetName(it, servers, cfg.groups) },
                    Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { c.removeRouteGroup(g) }) { Text("Удалить", color = Danger) }
            }
        }
        var name by remember { mutableStateOf("") }
        var type by remember { mutableStateOf(RouteGroup.TYPE_URLTEST) }
        var members by remember { mutableStateOf(setOf<String>()) }
        var picker by remember { mutableStateOf(false) }
        val options = (listOf(RouteTarget.PROXY, RouteTarget.DIRECT, RouteTarget.DPI, RouteTarget.TGWS) + nodes.map { RouteTarget.node(it.id) })
            .map { it to targetName(it, servers, cfg.groups) }
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Название группы") })
        val auto = "Авто — самый быстрый живой выход, с переключением при сбое"
        val manual = "Ручной — выход выбираете вы"
        DropField("Тип группы", if (type == RouteGroup.TYPE_URLTEST) auto else manual,
            listOf(RouteGroup.TYPE_URLTEST to auto, RouteGroup.TYPE_SELECTOR to manual), { type = it }, selected = type)
        Box {
            OutlinedTextField(if (members.isEmpty()) "Нажмите, чтобы выбрать выходы" else members.joinToString { targetName(it, servers, cfg.groups) }, {}, Modifier.fillMaxWidth(),
                readOnly = true, singleLine = true, label = { Text("Состав группы") }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
            Box(Modifier.matchParentSize().clickable { picker = true })
        }
        Button(onClick = { if (name.isNotBlank() && members.isNotEmpty()) { c.addRouteGroup(RouteGroup(name.trim(), type, members.toList())); name = ""; members = emptySet() } }) {
            Text("Создать группу")
        }
        if (picker) MultiPickDialog("Состав группы", options, members, { t -> members = if (t in members) members - t else members + t }, { picker = false })
    }
}

@Composable
private fun ChainsSection(c: AppController, ui: UiState) {
    val servers = ui.data.servers
    val chainable = servers.filter { it.protocolId in setOf("vless", "vmess", "trojan", "ss") }
    val nodes = servers.filter { it.protocol?.engine == Engine.SINGBOX || it.protocol?.engine == Engine.OPENFLUX || it.protocol?.engine == Engine.OLCRTC }
    Section("Цепочки «протокол внутри протокола»") {
        Text("Пускать соединение самого сервера через обход DPI или через другой сервер (только TCP-протоколы). Цепочка может быть любой глубины.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (chainable.isEmpty()) Text("Добавьте сервер VLESS, VMess, Trojan или Shadowsocks.", fontSize = 12.sp)
        chainable.forEach { s ->
            val via = viaOf(s)
            val opts = listOf<String?>(null, RouteTarget.DPI) + nodes.filter { it.id != s.id }.map { RouteTarget.node(it.id) }
            DropField<String?>(s.name, if (via == null) "Напрямую" else targetName(via, servers, emptyList()),
                opts.map { it to (if (it == null) "Напрямую" else targetName(it, servers, emptyList())) }, { c.setServerVia(s, it) }, selected = via)
        }
        Text("UDP-протоколы (Hysteria2, TUIC, WireGuard) в цепочку не ставятся.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun GeoLayerSection(c: AppController, ui: UiState) {
    val g = ui.data.settings.routing.geo
    val entries = remember(ui.geoTick) { Platform.geoStore.entries() }
    Section("Geo-базы") {
        Text("Списки стран и сайтов для маршрутизации Hydra скачивает сама и заменяет атомарно. Вшитые списки — запасные: на первый запуск и офлайн.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Автообновление (раз в ${g.intervalHours} ч)", Modifier.weight(1f))
            Switch(checked = g.autoUpdate, onCheckedChange = { v -> c.setGeo { it.copy(autoUpdate = v) } })
        }
        ChipRow {
            listOf(6, 12, 24, 72, 168).forEach { h -> FilterChip(selected = g.intervalHours == h, onClick = { c.setGeo { it.copy(intervalHours = h) } }, label = { Text("$h ч") }) }
        }
        Button(onClick = { c.updateGeo(manual = true) }) { Text("Обновить сейчас") }
        Text("IP-диапазоны из:", fontSize = 12.sp)
        ChipRow { GeoSources.ALL.forEach { s -> FilterChip(selected = g.ipSource == s.id, onClick = { c.setGeo { it.copy(ipSource = s.id) } }, label = { Text(s.title) }) } }
        Text("Домены из:", fontSize = 12.sp)
        ChipRow { GeoSources.ALL.forEach { s -> FilterChip(selected = g.siteSource == s.id, onClick = { c.setGeo { it.copy(siteSource = s.id) } }, label = { Text(s.title) }) } }
        Text("Зеркала пробуются по очереди, поэтому заблокированный GitHub не мешает обновлению. Источники .dat конвертируются на устройстве.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        var name by remember { mutableStateOf("") }
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Имя набора, например ru-blocked или youtube") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { val n = name.trim().lowercase(); if (n.isNotEmpty()) { c.setGeo { it.copy(extraIp = (it.extraIp + n).distinct()) }; name = "" } }) { Text("+ список IP") }
            OutlinedButton(onClick = { val n = name.trim().lowercase(); if (n.isNotEmpty()) { c.setGeo { it.copy(extraSite = (it.extraSite + n).distinct()) }; name = "" } }) { Text("+ список доменов") }
        }
        (g.extraIp.map { GeoKind.IP to it } + g.extraSite.map { GeoKind.SITE to it }).forEach { (k, n) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${k.dir}: $n", Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { c.setGeo { if (k == GeoKind.IP) it.copy(extraIp = it.extraIp - n) else it.copy(extraSite = it.extraSite - n) } }) { Text("Убрать", color = Danger) }
            }
        }

        Text("Свой список — прямая ссылка (https): текстовый список (CIDR или домены), готовый .srs или запись из .dat.", fontSize = 12.sp)
        var ckind by remember { mutableStateOf(GeoKind.IP) }
        var ctype by remember { mutableStateOf(CustomGeoSource.TYPE_LIST) }
        var cname by remember { mutableStateOf("") }
        var curl by remember { mutableStateOf("") }
        ChipRow {
            FilterChip(selected = ckind == GeoKind.IP, onClick = { ckind = GeoKind.IP }, label = { Text("geoip") })
            FilterChip(selected = ckind == GeoKind.SITE, onClick = { ckind = GeoKind.SITE }, label = { Text("geosite") })
            listOf(CustomGeoSource.TYPE_LIST, CustomGeoSource.TYPE_SRS, CustomGeoSource.TYPE_DAT).forEach { t ->
                FilterChip(selected = ctype == t, onClick = { ctype = t }, label = { Text(".$t") })
            }
        }
        OutlinedTextField(cname, { cname = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Имя") })
        OutlinedTextField(curl, { curl = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("URL") })
        Button(onClick = {
            val n = cname.trim().lowercase(); val u = curl.trim()
            if (n.isNotEmpty() && u.startsWith("https://")) {
                c.setGeo { it.copy(custom = it.custom.filterNot { x -> x.kind == ckind && x.name == n } + CustomGeoSource(ckind, n, u, ctype)) }
                cname = ""; curl = ""
            }
        }) { Text("Сохранить") }
        g.custom.forEach { x ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${x.kind.dir}/${x.name} ← ${x.url}", Modifier.weight(1f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { c.setGeo { it.copy(custom = it.custom - x) } }) { Text("Убрать", color = Danger) }
            }
        }

        Text("Скачано", fontWeight = FontWeight.Medium)
        if (entries.isEmpty()) Text("Пока ничего не скачано — работают вшитые списки", fontSize = 12.sp)
        val df = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
        entries.forEach { e ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${e.kind.dir}/${e.name} · ${e.source} · ${e.size / 1024} КБ · ${df.format(Date(e.updatedAt))} · ${e.sha256.take(8)}", Modifier.weight(1f), fontSize = 12.sp)
                if (e.hasPrev) TextButton(onClick = { c.rollbackGeo(e.kind, e.name) }) { Text("Откат") }
                TextButton(onClick = { c.removeGeo(e.kind, e.name) }) { Text("Удалить", color = Danger) }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// 0.7.15: настройки подбора как в ByeByeDPI, полный просмотр стратегий, Telegram → локальный прокси
// ---------------------------------------------------------------------------------------------------------------------

private val groupNames = mapOf(
    "youtube" to "YouTube", "discord" to "Discord", "telegram" to "Telegram", "general" to "Общие",
    "cloudflare" to "Cloudflare", "googlevideo" to "Googlevideo", "social" to "Соцсети", "turkiye" to "Türkiye", "custom" to "Свой сайт",
)

/** Окно «Списки доменов»: галочки у встроенных и своих списков, «Добавить список», удаление своих. */
@Composable
private fun SiteListsDialog(c: AppController, ui: UiState, onDismiss: () -> Unit) {
    val ps = ui.data.settings.routing.routes.dpi.probe
    var adding by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var domains by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Списки доменов") },
        text = {
            ScrollLazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(DpiStrategies.GROUP_ORDER.size) { i ->
                    val g = DpiStrategies.GROUP_ORDER[i]
                    SiteListRow(groupNames[g] ?: g, DpiStrategies.SITES[g].orEmpty(), g in ps.groups, null) {
                        c.setProbe { p -> p.copy(groups = if (g in p.groups) p.groups - g else p.groups + g) }
                    }
                }
                items(ps.custom.size) { i ->
                    val x = ps.custom[i]
                    SiteListRow(x.name, x.domains, x.name in ps.groups, { c.setProbe { p -> p.copy(custom = p.custom - x, groups = p.groups - x.name) } }) {
                        c.setProbe { p -> p.copy(groups = if (x.name in p.groups) p.groups - x.name else p.groups + x.name) }
                    }
                }
                item {
                    if (adding) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Название списка") })
                        OutlinedTextField(domains, { domains = it }, Modifier.fillMaxWidth(), minLines = 3, label = { Text("Домены, по одному в строке") })
                        Button(onClick = {
                            val list = domains.split('\n', ' ', ',', ';').map { it.trim().removePrefix("https://").removePrefix("http://").substringBefore('/') }.filter { it.isNotEmpty() }.distinct()
                            val n = name.trim()
                            if (n.isNotEmpty() && list.isNotEmpty() && n.lowercase() !in DpiStrategies.GROUP_ORDER && n !in groupNames.values) {
                                c.setProbe { p -> p.copy(custom = p.custom.filterNot { it.name == n } + ru.gidravpn.hydra.data.dpi.CustomSiteList(n, list), groups = p.groups + n) }
                                name = ""; domains = ""; adding = false
                            }
                        }) { Text("Сохранить список") }
                    } else OutlinedButton(onClick = { adding = true }) { Text("Добавить список") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } },
    )
}

@Composable
private fun SiteListRow(title: String, domains: List<String>, on: Boolean, onDelete: (() -> Unit)?, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Checkbox(on, null)
        androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(domains.take(4).joinToString(", ") + if (domains.size > 4) ", …" else "", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onDelete != null) TextButton(onClick = onDelete) { Text("Удалить", color = Danger) }
    }
}

/**
 * Результат подбора целиком: сводка по спискам, ПОЛНАЯ строка стратегии (выделяется), «Использовать», «Сохранить профилем», «Копировать».
 * [packet] — результат найден пакетным движком (zapret / zapret2): тогда «Использовать» сохраняет стратегию ему, а профиля
 * «Обход DPI» из неё нет — пакетный движок не прокси.
 */
@Composable
private fun StrategyResult(c: AppController, i: Int, r: ru.gidravpn.hydra.data.dpi.DpiProbe.Result, best: Boolean, engine: DpiEngine,
    packet: ru.gidravpn.hydra.desktop.core.ZapretEngine? = null) {
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    Section((if (best) "★ " else "") + "Вариант ${i + 1} — открылось ${r.ok} из ${r.total} (${r.percent}%)") {
        Text(r.groups.joinToString(" · ") { "${groupNames[it.name] ?: it.name} ${it.ok}/${it.total}" }, fontSize = 12.sp)
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(r.strategy, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ChipRow {
            // Стратегия принадлежит движку, для которого её нашёл мастер.
            if (packet != null) {
                Button(onClick = { c.usePacketStrategy(r.strategy, packet) }) { Text("Использовать") }
            } else {
                Button(onClick = { c.useDpiStrategy(r.strategy, engine) }) { Text("Использовать") }
                OutlinedButton(onClick = { c.addByeDpiProfile(r.strategy, engine) }) { Text("Сохранить профилем") }
            }
            OutlinedButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(r.strategy)); copied = true }) { Text(if (copied) "Скопировано" else "Копировать") }
        }
    }
}

/** «Настройки подбора» — те же параметры, что в ByeByeDPI: пауза, число запросов, параллельность, таймаут, SNI, свой список стратегий. */
@Composable
private fun DpiProbeSettingsSection(c: AppController, ui: UiState) {
    val dpi = ui.data.settings.routing.routes.dpi
    val ps = dpi.probe
    var sni by remember(dpi.fakeSni) { mutableStateOf(dpi.fakeSni) }
    var own by remember(ps.customStrategies) { mutableStateOf(ps.customStrategies) }
    Section("Настройки подбора") {
        Text("Как проверять стратегии. Больше запросов и пауза — стабильнее, больше параллельных запросов — быстрее.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DropField("Ожидание между проверками", "${ps.delaySec} с", (0..10).map { it to "$it с" }, { v -> c.setProbe { it.copy(delaySec = v) } }, selected = ps.delaySec)
        Text("Увеличение значения повышает стабильность на слабой сети", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DropField("Количество запросов к домену", "${ps.requests}", (1..5).map { it to "$it" }, { v -> c.setProbe { it.copy(requests = v) } }, selected = ps.requests)
        Text("Сайт считается открытым, только если ответили все попытки. Больше — точнее, но дольше", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DropField("Максимум параллельных запросов", "${ps.parallel}", listOf(1, 2, 4, 8, 12, 16, 20, 32, 50).map { it to "$it" }, { v -> c.setProbe { it.copy(parallel = v) } }, selected = ps.parallel)
        Text("Больше — быстрее, но может снизить стабильность", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DropField("Таймаут ответа домена", "${ps.timeoutSec} с", (1..15).map { it to "$it с" }, { v -> c.setProbe { it.copy(timeoutSec = v) } }, selected = ps.timeoutSec)
        Text("Больше — медленнее, но стабильнее и точнее", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(sni, { sni = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("SNI фейк-пакетов") })
        Text("Подставляется вместо {sni} в стратегиях — и при проверке, и в обычной работе", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { c.setDpi { it.copy(fakeSni = sni.ifBlank { DpiStrategies.FAKE_SNI }) } }) { Text("Применить") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Свой список стратегий")
                Text("По одной в строке, строки с # пропускаются. Пока включено, встроенные 60 не проверяются.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = ps.customStrategiesOn, onCheckedChange = { v -> c.setProbe { it.copy(customStrategiesOn = v) } })
        }
        if (ps.customStrategiesOn) {
            OutlinedTextField(own, { own = it }, Modifier.fillMaxWidth(), minLines = 4)
            Button(onClick = { c.setProbe { it.copy(customStrategies = own) } }) { Text("Применить список") }
        }
    }
}

/** Передать Telegram локальный прокси Hydra (`tg://proxy?…` для TG WS, `tg://socks?…` для остального): Telegram спросит, включить ли. Прокси работает, пока Hydra подключена. */
@Composable
internal fun TelegramProxySection(c: AppController, ui: UiState, compact: Boolean = false) {
    val proxy = ui.telegramProxy
    val body: @Composable () -> Unit = {
        if (!compact) Text("Оба входа работают локально и одновременно: MTProto и SOCKS5. Telegram спросит, включить ли выбранный прокси.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        proxy.tgWsMtPort?.let { port ->
            Text("MTProto · 127.0.0.1:$port · Telegram по WebSocket", fontSize = 12.sp)
            Button(onClick = { c.openTelegramProxy(port) }) { Text("Подключить через MTProto") }
        }
        proxy.tgWsSocksPort?.let { port ->
            Text("SOCKS5 · 127.0.0.1:$port · Telegram по WebSocket", fontSize = 12.sp)
            Button(onClick = { c.openTelegramProxy(port) }) { Text("Подключить через SOCKS5") }
        }
        if (proxy.tgWsMtPort == null && proxy.tgWsSocksPort == null) proxy.dpiPort?.let { port ->
            Text("SOCKS5 · 127.0.0.1:$port · обход DPI", fontSize = 12.sp)
            Button(onClick = { c.openTelegramProxy(port) }) { Text("Подключить Telegram к прокси") }
        }
        if (proxy.endpointPort == null) Text("Локальный прокси не запущен. Включите TG WS и подключитесь к VPN.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        proxy.error?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
        Text("Прокси работает, пока Hydra подключена. SOCKS5 поддерживает TCP; UDP звонков этот локальный вход не переносит.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Section("Telegram через локальный прокси") { body() }
}

/**
 * Карточка Telegram на главном экране (0.8.0): всегда на виду. Переключатель «Telegram по WebSocket» и кнопка
 * «Подключить Telegram к прокси» — для TG WS или обхода DPI (ByeDPI); без подключения кнопка неактивна, и сказано почему.
 */
@Composable
internal fun TelegramHomeCard(c: AppController, ui: UiState) {
    val routes = ui.data.settings.routing.routes
    val tgOn = TgWsPreset.isApplied(routes.rules)
    val byeDpi = routes.dpi.enabled || ui.selected?.protocolId == ru.gidravpn.hydra.data.model.Protocol.BYEDPI.id
    val hasProxy = tgOn || byeDpi
    val proxy = ui.telegramProxy
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Telegram", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Telegram по WebSocket (TG WS)", Modifier.weight(1f))
                Switch(checked = tgOn, onCheckedChange = { c.toggleTgWsPreset() })
            }
            proxy.tgWsMtPort?.let { port ->
                Text("MTProto · 127.0.0.1:$port", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { c.openTelegramProxy(port) }) { Text("Открыть MTProto в Telegram") }
            }
            proxy.tgWsSocksPort?.let { port ->
                Text("SOCKS5 · 127.0.0.1:$port", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { c.openTelegramProxy(port) }) { Text("Открыть SOCKS5 в Telegram") }
            }
            if (proxy.tgWsMtPort == null && proxy.tgWsSocksPort == null) proxy.dpiPort?.let { port ->
                Text("SOCKS5 · 127.0.0.1:$port · обход DPI", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { c.openTelegramProxy(port) }) { Text("Подключить Telegram к прокси") }
            }
            if (!hasProxy) {
                Text("Включите TG WS (или обход DPI во вкладке «Маршруты»), и Telegram будет подключаться через локальный прокси Hydra.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (proxy.endpointPort == null) {
                Text("Сначала подключитесь: оба локальных входа появятся здесь после запуска.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            proxy.error?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
        }
    }
}
