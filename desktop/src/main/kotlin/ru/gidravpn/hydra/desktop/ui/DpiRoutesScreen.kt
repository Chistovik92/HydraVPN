package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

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
    RouteKind.APP to tr("sc03264a415"), RouteKind.PROCESS to tr("s87163ce62b"), RouteKind.DOMAIN to tr("s98bda38eab"), RouteKind.SUFFIX to tr("s6af929c79f"),
    RouteKind.KEYWORD to tr("sb259f34c88"), RouteKind.REGEX to "Regex", RouteKind.CIDR to tr("sc294cfe718"), RouteKind.SRC_CIDR to tr("sf4ad4c044e"),
    RouteKind.PORT to tr("s84543ec4ee"), RouteKind.PROTOCOL to tr("s7b62cd975f"), RouteKind.NETWORK to tr("s9296726d5c"),
    RouteKind.GEOIP to tr("s312b34bcdf"), RouteKind.GEOSITE to tr("s2e809a857d"),
)

private fun targetName(t: String, servers: List<ServerProfile>, groups: List<RouteGroup>): String = when (t) {
    RouteTarget.PROXY -> "VPN"
    RouteTarget.DIRECT -> tr("s1667336ad3")
    RouteTarget.DPI -> tr("s391eb47591")
    RouteTarget.TGWS -> tr("s43af6af559")
    RouteTarget.BLOCK -> tr("s00eb06d58a")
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
    Section(tr("sc71e239917")) {
        val ps = ui.data.settings.routing.routes.dpi.probe
        when (choice) {
            is DpiEngineChoice.Proxy -> {
                val engine = choice.engine
                Text(t("sd8c8de3acd", "Отметьте, что должно открываться. Hydra переберёт готовые стратегии движка {0} на вашем подключении и покажет лучшие.", engine),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (Platform.bundledDpi(engine) == null) {
                    Text(t("sb94114e455", "{0} не вошёл в эту сборку — подбор недоступен.", engine), color = Warn, fontSize = 12.sp)
                    return@Section
                }
            }
            is DpiEngineChoice.Packet -> {
                val engine = choice.engine
                Text(t("s99b6a2e08c", "Отметьте, что должно открываться. Hydra по очереди запустит стратегии движка {0} на этой системе и проверит сайты напрямую — так же, как ими пользуется браузер и остальные программы.", engine.title),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!c.packetAvailable(engine)) {
                    Text(t("se2e613a0b9", "{0} не вошёл в эту сборку — подбор недоступен.", engine.title), color = Warn, fontSize = 12.sp)
                    return@Section
                }
                if (!c.isElevated) Text(t("s42523f9106", "Для запуска {0} нужны права администратора — перезапустите Hydra от его имени.", engine.exe), color = Warn, fontSize = 12.sp)
            }
        }
        var extra by remember { mutableStateOf("") }
        var listsDialog by remember { mutableStateOf(false) }
        var showAll by remember { mutableStateOf(false) }
        val chosen = ps.selectedSites().keys.map { groupNames[it] ?: it }.joinToString(", ").ifEmpty { tr("s00c1c5b21b") }
        Box {
            OutlinedTextField(chosen, {}, Modifier.fillMaxWidth(), readOnly = true, singleLine = true, label = { Text(tr("s61dd24d503")) },
                trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
            Box(Modifier.matchParentSize().clickable { listsDialog = true })
        }
        if (listsDialog) SiteListsDialog(c, ui) { listsDialog = false }
        OutlinedTextField(extra, { extra = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s184712bb49")) })
        // Уровень скана (0.8.6, blockcheck2 SCANLEVEL): быстро / стандартно / принудительно. Хранится в настройках подбора.
        Text(tr("s1dec8d5eb4"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChipRow {
            DpiScanLevel.entries.forEach { l ->
                val title = when (l) {
                    DpiScanLevel.QUICK -> tr("s0837cd790d")
                    DpiScanLevel.STANDARD -> tr("s55be208191")
                    DpiScanLevel.FORCE -> tr("s5f65e69123")
                }
                FilterChip(selected = ps.scan == l, onClick = { c.setProbe { it.copy(scan = l) } }, label = { Text(title) })
            }
        }
        // По какому протоколу обращаться к сайтам (blockcheck2: отдельные проверки https tls 1.2 / tls 1.3 / http3).
        Text(tr("sa91ee7c5dd"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChipRow {
            DpiProbe.Protocol.entries.forEach { p ->
                val title = when (p) {
                    DpiProbe.Protocol.AUTO -> tr("s44df921578")
                    DpiProbe.Protocol.TLS12 -> tr("s5969c26603")
                    DpiProbe.Protocol.TLS13 -> tr("sf9c45a2415")
                    DpiProbe.Protocol.HTTP3 -> tr("sca674b5877")
                }
                // Честно: чего платформа не умеет — помечаем, а не выдаём поддельный результат.
                FilterChip(selected = ps.protocol == p, onClick = { c.setProbe { it.copy(protocol = p) } },
                    label = { Text(if (DpiProbe.supports(p)) title else t("sd472a84f46", "{0} — недоступно на этой платформе", title)) })
            }
        }
        if (probe.running) OutlinedButton(onClick = { c.cancelProbe() }) { Text(tr("sd4f447c130")) }
        else Button(onClick = {
            when (choice) {
                is DpiEngineChoice.Proxy -> c.probeDpi(extra, ps.scan, ps.protocol)
                is DpiEngineChoice.Packet -> c.probePacket(choice.engine, extra, ps.scan, ps.protocol)
            }
        }) { Text(tr("s14f145ccd3")) }
        if (ui.active && ui.data.settings.mode == ru.gidravpn.hydra.desktop.ConnectionMode.TUN)
            Text(tr("sb68fda69ad"), color = Warn, fontSize = 12.sp)
        // 0.8.6: пакетный движок правит пакеты всех программ — и проверки мастера; результат тогда ничего не говорит о стратегии.
        if (ui.zapret2Running)
            Text(t("sd2754e8a9c", "Работает {0}: он уже режет и подменяет пакеты, поэтому любая стратегия покажется рабочей. Выберите его в списке «Движок» и выключите «Перехватывать пакеты» для честного результата.", ui.packetEngine.title),
                color = Warn, fontSize = 12.sp)
        if (probe.running) {
            LinearProgressIndicator(progress = { if (probe.total == 0) 0f else probe.done.toFloat() / probe.total }, Modifier.fillMaxWidth())
            Text(t("s3611b4a3e2", "Проверено {0} из {1}", probe.done, probe.total), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        probe.error?.let { Text(it, color = Danger, fontSize = 12.sp) }
        if (probe.finished && probe.ipBlocked.isNotEmpty()) {
            // 0.8.5: не открывается ни с одной стратегией и серверы не отвечают даже по TCP — блокировка по IP.
            val names = probe.ipBlocked.joinToString(", ") { groupNames[it] ?: it }
            Text(t("sc3678998d0", "{0}: серверы не отвечают даже на уровне TCP — провайдер блокирует по IP. Обход DPI здесь не поможет, подключитесь через VPN-сервер.", names),
                color = Danger, fontSize = 12.sp)
        }
        // 0.8.6 (логика blockcheck2): подмена DNS, подмена ответа редиректом, неразрешающиеся домены.
        if (probe.finished || probe.unresolved.isNotEmpty()) {
            val names = { s: Set<String> -> s.joinToString(", ") { groupNames[it] ?: it } }
            if (probe.dnsHijack.isNotEmpty()) Text(t("s4555e6222d", "{0}: DNS отдаёт только заглушки вместо адресов — провайдер подменяет DNS. Обход DPI это не исправит: выберите шифрованный «DNS (внутри туннеля)».", names(probe.dnsHijack)),
                color = Danger, fontSize = 12.sp)
            if (probe.dnsMismatch.isNotEmpty()) Text(t("sf3369d3ef8", "{0}: системный DNS отвечает иначе, чем публичный (8.8.8.8, 1.1.1.1), — ни один адрес сайта не совпал. Провайдер может подменять DNS. Обход DPI это не исправит: выберите шифрованный «DNS (внутри туннеля)».", names(probe.dnsMismatch)),
                color = Danger, fontSize = 12.sp)
            if (probe.httpRedirect.isNotEmpty()) Text(t("sd1554abf3a", "{0}: по обычному HTTP провайдер отвечает редиректом на чужой сайт — DPI подменяет ответы, обход нужен.", names(probe.httpRedirect)),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (probe.unresolved.isNotEmpty()) Text(t("s3959e7ab65", "{0}: домены не разрешаются в IP-адреса. Проверьте подключение и DNS.", names(probe.unresolved)),
                color = Danger, fontSize = 12.sp)
            // 0.8.6 (blockcheck2, check_dpi_ip_block): подмена IP; curl_test_https_tls12 / tls13 без обхода.
            if (probe.ipSubstituted.isNotEmpty()) Text(t("s7705d47a90", "{0}: открывается, если соединяться с чужым адресом — провайдер блокирует по IP, а не по имени. Стратегии обхода DPI здесь не помогут, подключитесь через VPN-сервер.", names(probe.ipSubstituted)),
                color = Danger, fontSize = 12.sp)
            if (probe.sniBlock.isNotEmpty()) Text(t("se00ae558e3", "{0}: адреса отвечают, но соединение режется по имени домена — именно для этого нужны стратегии обхода DPI.", names(probe.sniBlock)),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (probe.tls12Opens.isNotEmpty()) Text(t("s5d7ea24143", "{0}: без обхода сайт открывается по принудительному TLS 1.2, но не по TLS 1.3 — DPI режет соединения TLS 1.3.", names(probe.tls12Opens)),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (probe.tls13Opens.isNotEmpty()) Text(t("s19dcd194b1", "{0}: без обхода сайт открывается по принудительному TLS 1.3, но не по TLS 1.2 — DPI режет соединения TLS 1.2.", names(probe.tls13Opens)),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (probe.cleanUnavailable) Text(t("s42626a55b7", "{0} не открывается без обхода — проверка подмены IP пропущена.", ps.cleanHost), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // Выбранного протокола платформа не умеет («tests disabled» у blockcheck2) — честно, без поддельных результатов.
        if (ps.protocol in probe.unavailable) {
            val p = when (ps.protocol) {
                DpiProbe.Protocol.TLS12 -> "TLS 1.2"; DpiProbe.Protocol.TLS13 -> "TLS 1.3"; DpiProbe.Protocol.HTTP3 -> "HTTP/3"; DpiProbe.Protocol.AUTO -> ""
            }
            Text(t("s485e7278fc", "Проверка «{0}» недоступна на этой платформе: клиент не умеет принудительно использовать этот протокол.", p), color = Danger, fontSize = 12.sp)
        }
        probe.baseline?.let { b ->
            Text(if (b.percent >= 95) t("s948f691697", "Без обхода уже открывается {0}% сайтов — скорее всего, обход вам не нужен.", b.percent) else t("sbb8407c3fa", "Без обхода открывается только {0}% сайтов.", b.percent),
                fontSize = 12.sp, color = if (b.percent >= 95) Accent else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val packet = probe.packetEngine
        if (packet == null && probe.results.isNotEmpty() && choice is DpiEngineChoice.Proxy && probe.engine != choice.engine)
            Text(t("s712635bd4b", "Результаты найдены движком {0}: «Использовать» переключит движок обхода на него.", probe.engine.label), fontSize = 12.sp, color = Warn)
        if (packet != null && (choice as? DpiEngineChoice.Packet)?.engine != packet)
            Text(t("s3d458224a6", "Результаты найдены движком {0}: «Использовать» выберет его в списке «Движок».", packet.title), fontSize = 12.sp, color = Warn)
        (if (showAll) probe.results else probe.results.take(3)).forEachIndexed { i, r -> StrategyResult(c, i, r, best = i == 0, engine = probe.engine, packet = packet) }
        if (probe.results.size > 3) OutlinedButton(onClick = { showAll = !showAll }) { Text(if (showAll) tr("s4faa82f560") else t("s33280e6e6d", "Показать все результаты ({0})", probe.results.size)) }
        // (и не пишем «ничего не помогло», когда выбранного протокола платформа не умеет — об этом строка выше)
        if (probe.finished && ps.protocol !in probe.unavailable && (probe.results.isNotEmpty() || (probe.baseline?.percent ?: 0) < 95)) Text(
            if (probe.results.firstOrNull()?.ok ?: 0 == 0) tr("s580bde6d5c")
            else if (packet != null) t("s2e0712445e", "Готово. «Использовать» сохраняет стратегию движка {0} и выбирает его в списке «Движок» — запуск ниже, кнопкой-переключателем.", packet.title)
            else tr("s0e4e419f5f"),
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
    Section(tr("s291cff92bb")) {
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
                label = { Text(tr("s8b6c780030")) }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
            Box(Modifier.matchParentSize().clickable { enginePicker = true })
        }
        if (enginePicker) PickDialog(tr("s8ef34e2486"), options, current, { _, e -> e.label }, { e ->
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
    Text(t("sc6be9d0270", "Локальный движок ({0}) — прокси, который режет и подделывает первые пакеты соединения, чтобы DPI провайдера не узнал сайт. Это не VPN: ваш IP он не скрывает.", engine),
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(tr("s7931cdefd9"), Modifier.weight(1f))
        Switch(checked = dpi.enabled, onCheckedChange = { v -> c.setDpi { it.copy(enabled = v) } }, enabled = Platform.bundledDpi(engine) != null)
    }
    val idx = presets.indexOf(dpi.strategy)
    Box {
        OutlinedTextField(if (idx >= 0) t("se7b155813b", "Готовая стратегия {0} из {1}", idx + 1, presets.size) else tr("s3e1836e5d6"), {}, Modifier.fillMaxWidth(),
            readOnly = true, singleLine = true, label = { Text(tr("s974319b781")) }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
        Box(Modifier.matchParentSize().clickable { setPicker(true) })
    }
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text(dpi.strategy, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    var custom by remember(dpi.strategy) { mutableStateOf(dpi.strategy) }
    OutlinedTextField(custom, { custom = it }, Modifier.fillMaxWidth(),
        label = { Text(tr("sceaa30d16e")) }, isError = !DpiArgs.isUsable(custom, engine))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { c.setDpi { it.copy(strategy = custom.trim().ifBlank { defaultStrategy(it.engine) }) } }) { Text(tr("s768af67762")) }
        OutlinedButton(onClick = { c.addByeDpiProfile(dpi.strategy) }) { Text(tr("s6749316e4e")) }
    }
    if (picker) PickDialog(tr("saf40efbc9a"), presets, dpi.strategy, { i, s -> "${i + 1}. $s" },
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
    Text(t("sfaac8430df", "{0} — перехват на уровне пакетов ({1}): режет и подменяет первые пакеты соединений всех программ этой системы, чтобы DPI провайдера не узнал сайт. Это не VPN: ваш IP он не скрывает.", engine, engine.exe),
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(tr("se379d95244"), Modifier.weight(1f))
        Switch(checked = running, onCheckedChange = { on -> if (on) c.startZapret() else c.stopZapret2() },
            enabled = !ui.zapret2Busy && (running || (!ui.zapret2Running && check.error == null && available)))
    }
    if (ui.zapret2Busy) OutlinedButton(onClick = {}, enabled = false) { Text(tr("s9674b15f97")) }
    val status = when {
        running -> t("s15398c3e18", "Перехват идёт: пакеты программ этой системы режутся и подменяются, пока {0} не остановлен.", engine)
        ui.zapret2Busy -> tr("s50f4824977")
        !available -> t("s53718925e4", "Для {0} нужны Windows 10 или новее (x64 или x86) — в этой сборке его нет.", engine)
        !c.isElevated -> t("sd7690ddf03", "Hydra запущена без прав администратора — {0} (перехват пакетов) без них не стартует.", engine.exe)
        ui.zapret2Running -> t("sf6d20e96c9", "Работает {0}: остановите его, чтобы запустить {1}.", ui.packetEngine.title, engine)
        ui.active && ui.operationalSettings?.mode == ru.gidravpn.hydra.desktop.ConnectionMode.TUN ->
            tr("s6216f09478")
        ui.active -> t("s1dd5165aec", "Hydra подключена в режиме «Системный прокси» — с ним {0} работает.", engine)
        else -> tr("s5fad0a9d55")
    }
    Text(status, color = if (running) Accent else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
    if (!c.isElevated && c.elevationAvailable && available) {
        OutlinedButton(onClick = { c.relaunchElevated() }) { Text(tr("se51601547c")) }
    }
    ui.zapret2Error?.takeIf { ui.packetEngine == engine }?.let { err -> Text(err, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }

    var presetPicker by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(packetPresets.firstOrNull { it.first == s.preset.name }?.second ?: s.preset.title, {}, Modifier.fillMaxWidth(),
            readOnly = true, singleLine = true, label = { Text(tr("s974319b781")) }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
        Box(Modifier.matchParentSize().clickable { presetPicker = true })
    }
    if (presetPicker) PickDialog(t("s93a506e40c", "Стратегия {0}", engine), packetPresets.map { it.first }, s.preset.name, { _, n -> packetPresets.first { it.first == n }.second },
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
            label = { Text(if (engine == ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET) tr("s2d206210f0") else tr("sbfd940e521")) },
            isError = check.error != null,
            minLines = 3,
            maxLines = 6,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { c.updatePacket(engine) { it.copy(custom = customDraft) } }, enabled = check.error == null) { Text(tr("s4864057d62")) }
        }
        check.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
    } else {
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(strategy, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Text(
        t("s52ddfd9377", "Перехватываются только порты, названные в стратегии (--filter-tcp, --filter-udp); остальной трафик {0} не трогает. ", engine) +
            tr("s1e867052ff"),
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(checked = s.debug, onCheckedChange = { v -> c.updatePacket(engine) { it.copy(debug = v) } })
        Text(t("s2ad277ffca", "Писать в журнал подробный вывод {0}", engine.exe), fontSize = 12.sp)
    }
}

/** Стратегия по умолчанию движка. */
internal fun defaultStrategy(engine: DpiEngine): String = DpiStrategies.defaultFor(engine)

@Composable
private fun TgWsSection(c: AppController, ui: UiState) {
    val on = TgWsPreset.isApplied(ui.data.settings.routing.routes.rules)
    Section(tr("s43af6af559")) {
        Text(tr("sdc91a060a0") +
            tr("sa556541f53"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("sa059b1a8ec"), Modifier.weight(1f))
            Switch(checked = on, onCheckedChange = { c.toggleTgWsPreset() })
        }
        // 0.8.5: если серверы Telegram заблокированы по IP — WebSocket идёт через Cloudflare.
        val cf = ui.data.settings.routing.routes.tgws
        var cfProxy by remember(cf.cfProxyDomain) { mutableStateOf(cf.cfProxyDomain) }
        var workers by remember(cf.workerDomains) { mutableStateOf(cf.workerDomains.joinToString(", ")) }
        Text(tr("s45ae2bceac") +
            tr("sa14ccba6ed"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(cfProxy, { cfProxy = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s68ad4683cf")) })
        OutlinedTextField(workers, { workers = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s451280bacc")) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { c.setTgWsCloudflare(ru.gidravpn.hydra.data.tgws.TgWsCloudflare(cfProxy, ru.gidravpn.hydra.data.tgws.TgWsCloudflare.parseWorkers(workers))) }) {
                Text(tr("s768af67762"))
            }
            TextButton(onClick = {
                cfProxy = ru.gidravpn.hydra.data.tgws.TgWsCloudflare.DEFAULT_CF_PROXY_DOMAIN; workers = ""
                c.setTgWsCloudflare(ru.gidravpn.hydra.data.tgws.TgWsCloudflare(cfProxyDomain = ru.gidravpn.hydra.data.tgws.TgWsCloudflare.DEFAULT_CF_PROXY_DOMAIN))
            }) { Text(tr("s058f162d29")) }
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
    Section(if (programs) tr("s7ce8ba9d53") else tr("sd2deda41d5")) {
        Text(if (programs) tr("s14d94b4e58")
            else tr("s27b284e432"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (rules.isEmpty() && !tgOn) Text(tr("seae414c716"), fontSize = 12.sp)
        if (tgOn) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Telegram  →  ${targetName(RouteTarget.TGWS, servers, cfg.groups)}", Modifier.weight(1f), fontSize = 13.sp)
            TextButton(onClick = { c.toggleTgWsPreset() }) { Text(tr("s86ea33aef5"), color = Danger) }
        }
        rules.forEach { r ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text((if (r.invert) tr("sd3fe4abc97") else "") + "${kindNames[r.kind]}  ${r.value}" + (if (r.group.isNotBlank()) " [${r.group}]" else "") +
                    "  →  ${targetName(r.target, servers, cfg.groups)}", Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { c.removeRouteRule(r) }) { Text(tr("s86ea33aef5"), color = Danger) }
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
                OutlinedTextField(value, { value = it }, Modifier.weight(1f), singleLine = true, label = { Text(tr("sfb9af9ddc3")) })
            } else {
                DropField(tr("s1d10d9c55d"), kindNames.getValue(kind), kinds.map { it to kindNames.getValue(it) }, { kind = it }, Modifier.weight(0.45f), selected = kind)
                OutlinedTextField(value, { value = it }, Modifier.weight(0.55f), singleLine = true, label = { Text(kindHints.getValue(kind)) })
            }
        }
        DropField(tr("sc42457057d"), targetName(target, servers, cfg.groups), exits, { target = it }, selected = target)
        if (!programs) {
            TextButton(onClick = { more = !more }) { Text((if (more) "▾ " else "▸ ") + tr("sd7907f4d43")) }
            if (more) {
                Text(tr("s602e1f0ebc"),
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = invert, onClick = { invert = !invert }, label = { Text(tr("se31b8b4f7b")) })
                    OutlinedTextField(group, { group = it }, Modifier.weight(1f), singleLine = true, label = { Text(tr("s20f19bbf9e")) })
                }
            }
        }
        ChipRow {
            Button(onClick = {
                if (value.isNotBlank()) { c.addRouteRule(RouteRule(if (programs) RouteKind.PROCESS else kind, value.trim(), target, invert, group.trim())); value = "" }
            }) { Text(tr("s3d573025c3")) }
            if (!programs) {
                OutlinedButton(onClick = { c.applyBlockedRuPreset() }) { Text(tr("sfd15ad8643")) }
                OutlinedButton(onClick = { c.toggleTgWsPreset() }) { Text(if (tgOn) "Telegram → WebSocket ✓" else "Telegram → WebSocket") }
            }
        }
    }
}

private val kindHints = mapOf(
    RouteKind.DOMAIN to tr("s1727a1eb77"), RouteKind.SUFFIX to tr("s4ba72bdb0e"), RouteKind.KEYWORD to tr("s0744340765"),
    RouteKind.REGEX to tr("sd14d6c9516"), RouteKind.CIDR to tr("s9c2873df3a"), RouteKind.SRC_CIDR to tr("s8c5a74e87c"),
    RouteKind.PORT to tr("s29a8afc177"), RouteKind.PROTOCOL to tr("sf204af4e63"), RouteKind.NETWORK to tr("s747ae2cdd8"),
    RouteKind.GEOIP to tr("scb810ca685"), RouteKind.GEOSITE to tr("s86b2b12f95"),
    RouteKind.APP to tr("sf9886ca2bc"), RouteKind.PROCESS to tr("s87163ce62b"),
)

@Composable
private fun GroupsSection(c: AppController, ui: UiState) {
    val cfg = ui.data.settings.routing.routes
    val servers = ui.data.servers
    val nodes = servers.filter { it.protocol?.engine == Engine.SINGBOX || it.protocol?.engine == Engine.OPENFLUX || it.protocol?.engine == Engine.OLCRTC }
    Section(tr("s34cb2e0c00")) {
        Text(tr("sbcd9a0d556"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        cfg.groups.forEach { g ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(t("s46fd8dc988", "◎ {0} · {1}: ", g.name, if (g.type == RouteGroup.TYPE_URLTEST) tr("s0000000001") else tr("s0000000002")) + g.members.joinToString { targetName(it, servers, cfg.groups) },
                    Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { c.removeRouteGroup(g) }) { Text(tr("s86ea33aef5"), color = Danger) }
            }
        }
        var name by remember { mutableStateOf("") }
        var type by remember { mutableStateOf(RouteGroup.TYPE_URLTEST) }
        var members by remember { mutableStateOf(setOf<String>()) }
        var picker by remember { mutableStateOf(false) }
        val options = (listOf(RouteTarget.PROXY, RouteTarget.DIRECT, RouteTarget.DPI, RouteTarget.TGWS) + nodes.map { RouteTarget.node(it.id) })
            .map { it to targetName(it, servers, cfg.groups) }
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s22d67742ad")) })
        val auto = tr("sa2d809633e")
        val manual = tr("sa4ae42792e")
        DropField(tr("se49ac3300e"), if (type == RouteGroup.TYPE_URLTEST) auto else manual,
            listOf(RouteGroup.TYPE_URLTEST to auto, RouteGroup.TYPE_SELECTOR to manual), { type = it }, selected = type)
        Box {
            OutlinedTextField(if (members.isEmpty()) tr("s3bda7823f5") else members.joinToString { targetName(it, servers, cfg.groups) }, {}, Modifier.fillMaxWidth(),
                readOnly = true, singleLine = true, label = { Text(tr("sf811d18684")) }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
            Box(Modifier.matchParentSize().clickable { picker = true })
        }
        Button(onClick = { if (name.isNotBlank() && members.isNotEmpty()) { c.addRouteGroup(RouteGroup(name.trim(), type, members.toList())); name = ""; members = emptySet() } }) {
            Text(tr("s305f472574"))
        }
        if (picker) MultiPickDialog(tr("sf811d18684"), options, members, { t -> members = if (t in members) members - t else members + t }, { picker = false })
    }
}

@Composable
private fun ChainsSection(c: AppController, ui: UiState) {
    val servers = ui.data.servers
    val chainable = servers.filter { it.protocolId in setOf("vless", "vmess", "trojan", "ss") }
    val nodes = servers.filter { it.protocol?.engine == Engine.SINGBOX || it.protocol?.engine == Engine.OPENFLUX || it.protocol?.engine == Engine.OLCRTC }
    Section(tr("se9e2f280ba")) {
        Text(tr("saa0f6722d5"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (chainable.isEmpty()) Text(tr("s45c7ca76d3"), fontSize = 12.sp)
        chainable.forEach { s ->
            val via = viaOf(s)
            val opts = listOf<String?>(null, RouteTarget.DPI) + nodes.filter { it.id != s.id }.map { RouteTarget.node(it.id) }
            DropField<String?>(s.name, if (via == null) tr("s1667336ad3") else targetName(via, servers, emptyList()),
                opts.map { it to (if (it == null) tr("s1667336ad3") else targetName(it, servers, emptyList())) }, { c.setServerVia(s, it) }, selected = via)
        }
        Text(tr("s3b8b8eb368"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun GeoLayerSection(c: AppController, ui: UiState) {
    val g = ui.data.settings.routing.geo
    val entries = remember(ui.geoTick) { Platform.geoStore.entries() }
    Section(tr("sca9dc7d056")) {
        Text(tr("s97199f0c2b"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("s412d987147", "Автообновление (раз в {0} ч)", g.intervalHours), Modifier.weight(1f))
            Switch(checked = g.autoUpdate, onCheckedChange = { v -> c.setGeo { it.copy(autoUpdate = v) } })
        }
        ChipRow {
            listOf(6, 12, 24, 72, 168).forEach { h -> FilterChip(selected = g.intervalHours == h, onClick = { c.setGeo { it.copy(intervalHours = h) } }, label = { Text(t("sc733ccd928", "{0} ч", h)) }) }
        }
        Button(onClick = { c.updateGeo(manual = true) }) { Text(tr("s2b2dff43bf")) }
        Text(tr("s3940f731f7"), fontSize = 12.sp)
        ChipRow { GeoSources.ALL.forEach { s -> FilterChip(selected = g.ipSource == s.id, onClick = { c.setGeo { it.copy(ipSource = s.id) } }, label = { Text(s.title) }) } }
        Text(tr("s344ff21d12"), fontSize = 12.sp)
        ChipRow { GeoSources.ALL.forEach { s -> FilterChip(selected = g.siteSource == s.id, onClick = { c.setGeo { it.copy(siteSource = s.id) } }, label = { Text(s.title) }) } }
        Text(tr("s99a9cde4b7"),
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        var name by remember { mutableStateOf("") }
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("sb75e916d09")) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { val n = name.trim().lowercase(); if (n.isNotEmpty()) { c.setGeo { it.copy(extraIp = (it.extraIp + n).distinct()) }; name = "" } }) { Text(tr("s88ae49baa5")) }
            OutlinedButton(onClick = { val n = name.trim().lowercase(); if (n.isNotEmpty()) { c.setGeo { it.copy(extraSite = (it.extraSite + n).distinct()) }; name = "" } }) { Text(tr("seea42ef28a")) }
        }
        (g.extraIp.map { GeoKind.IP to it } + g.extraSite.map { GeoKind.SITE to it }).forEach { (k, n) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${k.dir}: $n", Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { c.setGeo { if (k == GeoKind.IP) it.copy(extraIp = it.extraIp - n) else it.copy(extraSite = it.extraSite - n) } }) { Text(tr("s9c7449bfd1"), color = Danger) }
            }
        }

        Text(tr("sbf55099372"), fontSize = 12.sp)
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
        OutlinedTextField(cname, { cname = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("saee78fe860")) })
        OutlinedTextField(curl, { curl = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("URL") })
        Button(onClick = {
            val n = cname.trim().lowercase(); val u = curl.trim()
            if (n.isNotEmpty() && u.startsWith("https://")) {
                c.setGeo { it.copy(custom = it.custom.filterNot { x -> x.kind == ckind && x.name == n } + CustomGeoSource(ckind, n, u, ctype)) }
                cname = ""; curl = ""
            }
        }) { Text(tr("s4864057d62")) }
        g.custom.forEach { x ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${x.kind.dir}/${x.name} ← ${x.url}", Modifier.weight(1f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { c.setGeo { it.copy(custom = it.custom - x) } }) { Text(tr("s9c7449bfd1"), color = Danger) }
            }
        }

        Text(tr("sbc4f6aad9e"), fontWeight = FontWeight.Medium)
        if (entries.isEmpty()) Text(tr("s19ded0fc2e"), fontSize = 12.sp)
        val df = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
        entries.forEach { e ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(t("sdbbf5dfc2c", "{0}/{1} · {2} · {3} КБ · {4} · {5}", e.kind.dir, e.name, e.source, e.size / 1024, df.format(Date(e.updatedAt)), e.sha256.take(8)), Modifier.weight(1f), fontSize = 12.sp)
                if (e.hasPrev) TextButton(onClick = { c.rollbackGeo(e.kind, e.name) }) { Text(tr("sd3b5ca6543")) }
                TextButton(onClick = { c.removeGeo(e.kind, e.name) }) { Text(tr("s86ea33aef5"), color = Danger) }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// 0.7.15: настройки подбора как в ByeByeDPI, полный просмотр стратегий, Telegram → локальный прокси
// ---------------------------------------------------------------------------------------------------------------------

private val groupNames = mapOf(
    "youtube" to "YouTube", "discord" to "Discord", "telegram" to "Telegram", "general" to tr("sfdd17d17b5"),
    "cloudflare" to "Cloudflare", "googlevideo" to "Googlevideo", "social" to tr("s5e513ad59a"), "turkiye" to "Türkiye", "custom" to tr("s350977fba3"),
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
        title = { Text(tr("s61dd24d503")) },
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
                        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s60773ffc77")) })
                        OutlinedTextField(domains, { domains = it }, Modifier.fillMaxWidth(), minLines = 3, label = { Text(tr("saa77b7c7d7")) })
                        Button(onClick = {
                            val list = domains.split('\n', ' ', ',', ';').map { it.trim().removePrefix("https://").removePrefix("http://").substringBefore('/') }.filter { it.isNotEmpty() }.distinct()
                            val n = name.trim()
                            if (n.isNotEmpty() && list.isNotEmpty() && n.lowercase() !in DpiStrategies.GROUP_ORDER && n !in groupNames.values) {
                                c.setProbe { p -> p.copy(custom = p.custom.filterNot { it.name == n } + ru.gidravpn.hydra.data.dpi.CustomSiteList(n, list), groups = p.groups + n) }
                                name = ""; domains = ""; adding = false
                            }
                        }) { Text(tr("s0551ed825c")) }
                    } else OutlinedButton(onClick = { adding = true }) { Text(tr("sa7eaa4a52d")) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("s398c7d4f7b")) } },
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
        if (onDelete != null) TextButton(onClick = onDelete) { Text(tr("s86ea33aef5"), color = Danger) }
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
    Section((if (best) "★ " else "") + t("s5cb9c373d5", "Вариант {0} — открылось {1} из {2} ({3}%)", i + 1, r.ok, r.total, r.percent)) {
        Text(r.groups.joinToString(" · ") { "${groupNames[it.name] ?: it.name} ${it.ok}/${it.total}" }, fontSize = 12.sp)
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(r.strategy, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ChipRow {
            // Стратегия принадлежит движку, для которого её нашёл мастер.
            if (packet != null) {
                Button(onClick = { c.usePacketStrategy(r.strategy, packet) }) { Text(tr("s7e5d3a6dcd")) }
            } else {
                Button(onClick = { c.useDpiStrategy(r.strategy, engine) }) { Text(tr("s7e5d3a6dcd")) }
                OutlinedButton(onClick = { c.addByeDpiProfile(r.strategy, engine) }) { Text(tr("s968e2ba949")) }
            }
            OutlinedButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(r.strategy)); copied = true }) { Text(if (copied) tr("s8922542f90") else tr("s4a05d8619d")) }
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
    Section(tr("sc2c7f05b22")) {
        Text(tr("s22f9d34f55"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DropField(tr("s308299a6a7"), t("s754b55d49b", "{0} с", ps.delaySec), (0..10).map { it to t("s80ec883cb5", "{0} с", it) }, { v -> c.setProbe { it.copy(delaySec = v) } }, selected = ps.delaySec)
        Text(tr("sd06f763fb6"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DropField(tr("s2359b1d707"), "${ps.requests}", (1..5).map { it to "$it" }, { v -> c.setProbe { it.copy(requests = v) } }, selected = ps.requests)
        Text(tr("s3857dab880"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DropField(tr("s7b5cef057d"), "${ps.parallel}", listOf(1, 2, 4, 8, 12, 16, 20, 32, 50).map { it to "$it" }, { v -> c.setProbe { it.copy(parallel = v) } }, selected = ps.parallel)
        Text(tr("s7a60c2b78b"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DropField(tr("seac0df8682"), t("sd1b012fa58", "{0} с", ps.timeoutSec), (1..15).map { it to t("s80ec883cb5", "{0} с", it) }, { v -> c.setProbe { it.copy(timeoutSec = v) } }, selected = ps.timeoutSec)
        Text(tr("s9b1dc1f6c4"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(sni, { sni = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s3cbfcab123")) })
        Text(tr("s2ba5e12a63"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { c.setDpi { it.copy(fakeSni = sni.ifBlank { DpiStrategies.FAKE_SNI }) } }) { Text(tr("s768af67762")) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("s4f1d0d55b6"))
                Text(tr("s2b07979b50"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = ps.customStrategiesOn, onCheckedChange = { v -> c.setProbe { it.copy(customStrategiesOn = v) } })
        }
        if (ps.customStrategiesOn) {
            OutlinedTextField(own, { own = it }, Modifier.fillMaxWidth(), minLines = 4)
            Button(onClick = { c.setProbe { it.copy(customStrategies = own) } }) { Text(tr("s9f1ab73eaa")) }
        }
    }
}

/** Передать Telegram локальный прокси Hydra (`tg://proxy?…` для TG WS, `tg://socks?…` для остального): Telegram спросит, включить ли. Прокси работает, пока Hydra подключена. */
@Composable
internal fun TelegramProxySection(c: AppController, ui: UiState, compact: Boolean = false) {
    val proxy = ui.telegramProxy
    val body: @Composable () -> Unit = {
        if (!compact) Text(tr("sef857a730f"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        proxy.tgWsMtPort?.let { port ->
            Text(t("s3131df0278", "MTProto · 127.0.0.1:{0} · Telegram по WebSocket", port), fontSize = 12.sp)
            Button(onClick = { c.openTelegramProxy(port) }) { Text(tr("s382b412ac2")) }
        }
        proxy.tgWsSocksPort?.let { port ->
            Text(t("s844323dd3a", "SOCKS5 · 127.0.0.1:{0} · Telegram по WebSocket", port), fontSize = 12.sp)
            Button(onClick = { c.openTelegramProxy(port) }) { Text(tr("sd181cac9c8")) }
        }
        if (proxy.tgWsMtPort == null && proxy.tgWsSocksPort == null) proxy.dpiPort?.let { port ->
            Text(t("s917afa9cab", "SOCKS5 · 127.0.0.1:{0} · обход DPI", port), fontSize = 12.sp)
            Button(onClick = { c.openTelegramProxy(port) }) { Text(tr("sa5ce690491")) }
        }
        if (proxy.endpointPort == null) Text(tr("s4c886c009a"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        proxy.error?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
        Text(tr("sf4bc2c7e90"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Section(tr("sbb47e63f6d")) { body() }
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
                Text(tr("seb3a3920c9"), Modifier.weight(1f))
                Switch(checked = tgOn, onCheckedChange = { c.toggleTgWsPreset() })
            }
            proxy.tgWsMtPort?.let { port ->
                Text("MTProto · 127.0.0.1:$port", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { c.openTelegramProxy(port) }) { Text(tr("s16ba21475d")) }
            }
            proxy.tgWsSocksPort?.let { port ->
                Text("SOCKS5 · 127.0.0.1:$port", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { c.openTelegramProxy(port) }) { Text(tr("s5e375e36b6")) }
            }
            if (proxy.tgWsMtPort == null && proxy.tgWsSocksPort == null) proxy.dpiPort?.let { port ->
                Text(t("s917afa9cab", "SOCKS5 · 127.0.0.1:{0} · обход DPI", port), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { c.openTelegramProxy(port) }) { Text(tr("sa5ce690491")) }
            }
            if (!hasProxy) {
                Text(tr("s7779efa7db"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (proxy.endpointPort == null) {
                Text(tr("seba6683e1d"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            proxy.error?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
        }
    }
}
