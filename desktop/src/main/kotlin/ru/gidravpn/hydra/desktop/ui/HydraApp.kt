package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.data.model.DomainProfile
import ru.gidravpn.hydra.data.model.DomainProfiles
import ru.gidravpn.hydra.data.model.ServerLocation
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.AppTheme
import ru.gidravpn.hydra.desktop.colors
import androidx.compose.ui.graphics.compositeOver
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.Status
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.core.DesktopConfig
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.text.SimpleDateFormat
import java.util.Date

/** Акцент текущей темы (0.7.9: темы как на Android — см. [AppTheme]). */
internal val Accent: Color @Composable get() = MaterialTheme.colorScheme.primary
internal val Danger = Color(0xFFFF2A3C)
internal val Warn = Color(0xFFEAB308)
internal val ZolaDim = Color(0xFF00A843)
internal val ZolaBorder = Color(0xFF163822)

private fun colorSchemeFor(theme: AppTheme) = theme.colors().let { c ->
    darkColorScheme(
        primary = Color(c.accent),
        onPrimary = Color(c.onAccent),
        secondary = Color(c.accentSecondary),
        secondaryContainer = Color(c.accent).copy(alpha = 0.22f).compositeOver(Color(c.surface)),
        onSecondaryContainer = Color(c.text),
        background = Color(c.bg),
        surface = Color(c.surface),
        surfaceVariant = Color(c.surfaceVariant),
        onSurface = Color(c.text),
        onSurfaceVariant = Color(c.textSecondary),
        error = Danger,
    )
}

private enum class Tab(val title: String) { HOME(tr("sffddd31c12")), SERVERS(tr("sbd5e9cf0e8")), SUBS(tr("s9f52d47392")), ROUTING(tr("s240fbd5058")), ROUTERS(tr("s20beac463b")), MYSERVERS(tr("sfd30527ac2")), SETTINGS(tr("settings.title")), LOG(tr("s67ade741ae")), WDTT("WDTT") }

@Composable
fun HydraApp(c: AppController, ui: UiState, onRelaunchAdmin: () -> Unit, startTab: Int = 0) {
    // 0.8.6-b2: отдельной вкладки «zapret2» больше нет — zapret и zapret2 выбираются в списке «Движок» на вкладке
    // «Маршруты» → «Обход DPI», вместе с ByeDPI и SpoofDPI.
    var tab by remember { mutableStateOf(Tab.entries[startTab.coerceIn(0, Tab.entries.size - 1)]) }
    // В Lite нет «Моих серверов» и установки панелей (как в Android Lite).
    val tabs = if (Platform.pro) Tab.entries else Tab.entries.filter { it != Tab.MYSERVERS }
    val theme = ui.data.settings.theme
    val colors = remember(theme) { colorSchemeFor(theme) }
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                ZolaCrtGrid()
                Row(Modifier.fillMaxSize()) {
                    ZolaSidebar(tab, tabs) { tab = it }
                    Column(Modifier.fillMaxSize().padding(16.dp)) {
                        ZolaTopStatusBar(ui)
                        Spacer(Modifier.height(12.dp))
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (tab) {
                                Tab.HOME -> ZolaHomeScreen(c, ui, onRelaunchAdmin,
                                    openServers = { tab = Tab.SERVERS }, openLog = { tab = Tab.LOG })
                                Tab.SERVERS -> ServersScreen(c, ui, openMyServers = { tab = Tab.MYSERVERS }, showMyServers = Platform.pro)
                                Tab.SUBS -> SubscriptionsScreen(c, ui)
                                Tab.ROUTING -> RoutingScreen(c, ui)
                                Tab.ROUTERS -> RoutersScreen(c, ui)
                                Tab.MYSERVERS -> MyServersScreen(c, ui)
                                Tab.SETTINGS -> SettingsScreen(c, ui)
                                Tab.LOG -> LogScreen(c, ui)
                                Tab.WDTT -> WdttScreen(c, ui)
                            }
                        }
                    }
                }
            }
            ui.message?.let { msg ->
                AlertDialog(
                    onDismissRequest = { c.toast(null) },
                    confirmButton = { TextButton(onClick = { c.toast(null) }) { Text("OK") } },
                    text = { Text(msg) },
                )
            }
        }
    }
}

@Composable
internal fun ZolaCrtGrid() {
    Canvas(Modifier.fillMaxSize()) {
        val step = 36.dp.toPx()
        val lineColor = ZolaDim.copy(alpha = 0.055f)
        var x = 0f
        while (x <= size.width) {
            drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), 1f)
            x += step
        }
        var y = 0f
        while (y <= size.height) {
            drawLine(lineColor, Offset(0f, y), Offset(size.width, y), 1f)
            y += step
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZolaTopStatusBar(ui: UiState) {
    val shape = CutCornerShape(topEnd = 12.dp, bottomStart = 12.dp)
    val statusColor = when (ui.status) {
        Status.CONNECTED -> Accent
        Status.CONNECTING, Status.STOPPING -> Warn
        Status.ERROR, Status.DISCONNECTED -> Danger
    }
    FlowRow(
        Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, ZolaBorder, shape).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
            Spacer(Modifier.width(10.dp))
            Text(
                "${if (Platform.pro) "HYDRA" else "HYDRA LITE"} // ZOLA-OS v${Platform.version} [${ru.gidravpn.hydra.data.model.ZolaLore.codeNameOf(ui.selected)}]",
                color = Accent,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            // 0.8.6-a2: номер вселенной — у каждого сервера свой (устойчивый), без выбранного сервера — Earth-616.
            "NODE: ${ru.gidravpn.hydra.data.model.ZolaLore.codeNameOf(ui.selected)}  ·  TIMELINE: ${ru.gidravpn.hydra.data.model.MarvelTimeline.labelOf(ui.selected)}  ·  CORE: ${ui.selected?.protocol?.displayName?.substringBefore(" (") ?: "—"}",
            color = MaterialTheme.colorScheme.secondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // 0.8.7: бейдж допуска Щ.И.Т. — уровень считается из реально включённых настроек сеанса (или сохранённых),
        // теми же факторами, что терминал Золы. На ПК нет режима Hail Hydra → максимум 6.
        val clearance = (ui.operationalSettings ?: ui.data.settings).clearanceFactors()
        val level = ru.gidravpn.hydra.data.model.ShieldClearance.levelOf(clearance)
        Text(
            "${ru.gidravpn.hydra.data.model.ShieldClearance.badge(level)}  ·  ${ru.gidravpn.hydra.data.model.ShieldClearance.label(level)}",
            color = Accent,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ZolaSidebar(selected: Tab, tabs: List<Tab>, onSelect: (Tab) -> Unit) {
    val sideScroll = rememberScrollState()
    ScrollBox(Modifier.width(124.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).border(1.dp, ZolaBorder), state = sideScroll) {
    Column(
        Modifier.fillMaxSize().verticalScroll(sideScroll).padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text("ZOLA\nOS", color = Danger, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.ExtraBold,
            fontSize = 14.sp, lineHeight = 15.sp, textAlign = TextAlign.Center)
        Text("CAMP LEHIGH", color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace, fontSize = 8.sp)
        HorizontalDivider(Modifier.padding(vertical = 5.dp), color = ZolaBorder)
        tabs.forEach { tab ->
            val active = selected == tab
            val contentColor = if (active) Accent else MaterialTheme.colorScheme.onSurfaceVariant
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp))
                    .background(if (active) Accent.copy(alpha = 0.13f) else Color.Transparent)
                    .border(1.dp, if (active) ZolaDim else Color.Transparent, RoundedCornerShape(7.dp))
                    .clickable { onSelect(tab) }.padding(vertical = 7.dp, horizontal = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(when (tab) {
                    Tab.HOME -> Icons.Default.Home
                    Tab.SERVERS -> Icons.AutoMirrored.Filled.List
                    Tab.SUBS -> Icons.Default.Share
                    Tab.ROUTING -> Icons.Default.Place
                    Tab.ROUTERS -> Icons.Default.Build
                    Tab.MYSERVERS -> Icons.Default.Add
                    Tab.SETTINGS -> Icons.Default.Settings
                    Tab.LOG -> Icons.Default.Info
                    Tab.WDTT -> Icons.Default.Lock
                }, contentDescription = tab.title, tint = contentColor, modifier = Modifier.size(19.dp))
                Spacer(Modifier.height(3.dp))
                Text(tab.title, color = contentColor, fontSize = 10.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
    }
}

// ============================================================== Серверы
@Composable
private fun ServersScreen(c: AppController, ui: UiState, openMyServers: () -> Unit = {}, showMyServers: Boolean = Platform.pro) {
    var input by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var sortByPing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<ServerProfile?>(null) }
    var manual by remember { mutableStateOf(false) }
    var editDomain by remember { mutableStateOf<ServerProfile?>(null) }
    if (manual) ManualAddDialog(c) { manual = false }
    editDomain?.let { s -> DomainProfileDialog(s, { c.setDomainProfile(s.id, it); editDomain = null }) { editDomain = null } }
    confirmDelete?.let { s ->
        ConfirmDelete(tr("sf68d7ab4f3"), t("s9dd7023dc1", "«{0}» будет удалён из списка.", s.name), { c.deleteServer(s.id) }) { confirmDelete = null }
    }
    Column(Modifier.fillMaxSize()) {
        Header(tr("sbd5e9cf0e8")) {
            // 0.8.2-a2: владелец искал установку своего сервера и «Создать подключение» здесь, а они — во вкладке «Мои серверы»
            // (на Android вход есть прямо на экране «Серверы»). Теперь и на ПК.
            if (showMyServers) Button(onClick = openMyServers) { Text(tr("s4c75884eea")) }
            FilterChip(selected = sortByPing, onClick = { sortByPing = !sortByPing }, label = { Text(tr("s6ce34922c0")) })
            OutlinedButton(onClick = { c.import(clipboard()) }) { Text(tr("s63d0737ecb")) }
            OutlinedButton(onClick = { manual = true }) { Text(tr("sc5e9147e38")) }
            OutlinedButton(onClick = { c.pingAll() }, enabled = !ui.pinging && ui.data.servers.isNotEmpty()) {
                Text(if (ui.pinging) tr("sd23491c092") else tr("sf5877fe672"))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 0.8.0-rc3: поле многострочное — вставленный целиком .conf (WireGuard/AmneziaWG) раньше склеивался в одну строку
            // и не разбирался. Добавляет кнопка «+» (Enter — новая строка).
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), minLines = 1, maxLines = 6,
                placeholder = { Text(tr("sd152ecd509"), maxLines = 1, overflow = TextOverflow.Ellipsis) })
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = { c.import(input); input = "" }, enabled = input.isNotBlank()) { Icon(Icons.Default.Add, tr("s559a87f7cc")) }
        }
        Spacer(Modifier.height(12.dp))
        if (ui.data.servers.isEmpty()) {
            Empty(tr("s697a88fa9f"))
            return
        }
        if (ui.data.servers.size > 5) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, tr("seec2d77a2f")) } },
                placeholder = { Text(tr("sf11fe258be")) })
            Spacer(Modifier.height(8.dp))
        }
        val q = query.trim()
        val shown = ui.data.servers.filter {
            q.isEmpty() || it.name.contains(q, true) || it.address.contains(q, true) ||
                (it.protocol?.displayName ?: it.protocolId).contains(q, true)
        }
        if (shown.isEmpty()) { Empty(t("s2659ed0217", "Ничего не найдено по «{0}».", q)); return }
        val groups = shown.groupBy { it.subscriptionId }
        val subNames = ui.data.subscriptions.associate { it.id to it.displayName }
        val listState = rememberLazyListState()
        ScrollBox(Modifier.fillMaxSize(), state = listState) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            groups.forEach { (subId, list) ->
                item(key = "h$subId") {
                    Text(subId?.let { subNames[it] ?: tr("s109f623f52") } ?: tr("s646b12c368"),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
                val ordered = if (sortByPing) list.sortedBy { if (it.pingMs >= 0) it.pingMs else Int.MAX_VALUE } else list
                items(ordered, key = { it.id }) { s -> ServerRow(c, ui, s, { confirmDelete = s }, { editDomain = s }) }
            }
        }
        }
    }
}

/** Профиль домена сервера в строке списка: « · CDN», « · RELAY», « · REALITY»; прямой не подписывается. */
internal fun domainTag(s: ServerProfile): String =
    DomainProfiles.of(s).takeIf { it != DomainProfile.DIRECT }?.let { " · " + it.name } ?: ""

@Composable
private fun ServerRow(c: AppController, ui: UiState, s: ServerProfile, onDelete: () -> Unit, onEditDomain: () -> Unit) {
    val supported = DesktopConfig.isSupported(s, c.trustTunnelAvailable)
    val engine = DesktopConfig.engineFor(s, ui.data.settings, c.xrayAvailable, c.trustTunnelAvailable)
    val selected = ui.data.settings.selectedServerId == s.id
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)
            .clickable(enabled = supported && !ui.active) { c.select(s.id) }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = { c.select(s.id) }, enabled = supported && !ui.active)
        Column(Modifier.weight(1f)) {
            ServerNameRow(s) { Text(ServerLocation.bareName(s), maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (supported) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(
                (s.protocol?.displayName ?: s.protocolId) + domainTag(s) + " · " + s.address + ":" + s.port + " · " +
                    when {
                        !supported -> tr("sdd75b88580")
                        else -> DesktopConfig.engineText(s, ui.data.settings, c.xrayAvailable, c.trustTunnelAvailable, ::engineLabel)
                    },
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            when {
                ru.gidravpn.hydra.data.model.DomainProfiles.pingNotApplicable(s) -> tr("se40a772446")
                s.pingMs == -2 -> tr("s7a583d0ebb")
                s.pingMs >= 0 -> t("s6beb618e48", "{0} мс", s.pingMs)
                else -> ""
            },
            fontSize = 12.sp,
            color = when {
                s.pingMs == -2 -> Danger
                s.pingMs in 0..150 -> Accent
                s.pingMs > 150 -> Warn
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        IconButton(onClick = {
            val link = c.shareLink(s.id)
            if (link == null) c.toast(tr("sf190df088b"))
            else { setClipboard(link); c.toast(t("s39b071e13b", "Ссылка на «{0}» скопирована в буфер обмена.\\nВ ней пароль сервера — передавайте только тем, кому доверяете.", s.name)) }
        }) {
            Icon(Icons.Default.Share, tr("s99ce26e806"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // 0.8.6-b: профиль домена сервера (прямой / CDN / ретранслятор / REALITY) — ручной выбор сильнее вывода
        IconButton(onClick = onEditDomain) { Icon(Icons.Default.Edit, tr("s34fa2dc1c8"), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        IconButton(onClick = onDelete, enabled = !(ui.active && ui.connectedId == s.id)) {
            Icon(Icons.Default.Delete, tr("s86ea33aef5"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Выбор профиля домена сервера (0.8.6-b): «Автоматически» возвращает вывод по адресу и параметрам подключения. */
@Composable
private fun DomainProfileDialog(s: ServerProfile, onPick: (DomainProfile?) -> Unit, onDismiss: () -> Unit) {
    val stored = DomainProfiles.stored(s)
    val auto = DomainProfiles.infer(s)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("s34fa2dc1c8")) },
        text = {
            Column {
                Text(t("s2f62bf4311", "«{0}». Профиль описывает, как выдан домен сервера; на маршрут трафика он не влияет, но уходит в ссылку при обмене.", s.name),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                val options: List<Pair<String, DomainProfile?>> = listOf(
                    t("s9775b4b239", "Автоматически (сейчас: {0})", DomainProfiles.of(s).let(::domainProfileLabel)) to null,
                    domainProfileLabel(DomainProfile.DIRECT) to DomainProfile.DIRECT,
                    domainProfileLabel(DomainProfile.CDN) to DomainProfile.CDN,
                    domainProfileLabel(DomainProfile.RELAY) to DomainProfile.RELAY,
                    domainProfileLabel(DomainProfile.REALITY) to DomainProfile.REALITY,
                )
                options.forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(value) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = stored == value, onClick = { onPick(value) })
                        Text(label, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("s4ae50d3073")) } },
    )
}

private fun domainProfileLabel(p: DomainProfile): String = when (p) {
    DomainProfile.DIRECT -> tr("sc1840aee09")
    DomainProfile.CDN -> tr("saa17258a62")
    DomainProfile.RELAY -> tr("s1e6c27e466")
    DomainProfile.REALITY -> tr("sb1c07a87dd")
}

@Composable
private fun ConfirmDelete(title: String, text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(tr("s86ea33aef5"), color = Danger) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("s0ec753be8d")) } },
    )
}

// ============================================================== Подписки
@Composable
private fun SubscriptionsScreen(c: AppController, ui: UiState) {
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<ru.gidravpn.hydra.data.model.Subscription?>(null) }
    confirmDelete?.let { sub ->
        val count = ui.data.servers.count { it.subscriptionId == sub.id }
        ConfirmDelete(tr("s6d039299cd"), t("sccacab0044", "«{0}» и её серверы ({1}) будут удалены.", sub.displayName, count), { c.deleteSubscription(sub.id) }) { confirmDelete = null }
    }
    Column(Modifier.fillMaxSize()) {
        Header(tr("s9f52d47392")) {
            OutlinedButton(onClick = { c.refreshAll() }, enabled = ui.data.subscriptions.isNotEmpty()) { Text(tr("s29b7dd6086")) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(url, { url = it }, Modifier.weight(2f), singleLine = true, label = { Text(tr("sdb237e254a")) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (url.isNotBlank()) { c.addSubscription(url, name); url = ""; name = "" } }))
            OutlinedTextField(name, { name = it }, Modifier.weight(1f), singleLine = true, label = { Text(tr("s3de49828e8")) })
            Button(onClick = { c.addSubscription(url, name); url = ""; name = "" }, enabled = url.isNotBlank()) { Text(tr("s559a87f7cc")) }
        }
        Spacer(Modifier.height(12.dp))
        if (ui.data.subscriptions.isEmpty()) {
            Empty(tr("s0703bac51c"))
            return
        }
        ScrollLazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ui.data.subscriptions, key = { it.id }) { s ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.displayName, fontWeight = FontWeight.Medium)
                            val count = ui.data.servers.count { it.subscriptionId == s.id }
                            val parts = buildList {
                                add(t("s20c052aa45", "серверов: {0}", count))
                                if (s.totalBytes > 0) add(t("sdbdb27646e", "трафик {0} из {1}", bytes(s.usedBytes), bytes(s.totalBytes)))
                                else if (s.usedBytes > 0) add(t("s3b20550b0a", "трафик {0}", bytes(s.usedBytes)))
                                if (s.expireAt > 0) add(t("s01f10b2191", "до {0}", date(s.expireAt * 1000)))
                                if (s.lastUpdated > 0) add(t("seb357e3df7", "обновлена {0}", date(s.lastUpdated, time = true)))
                            }
                            Text(parts.joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (s.lastError.isNotEmpty()) Text(t("s94a2f0b839", "Ошибка: {0}", s.lastError), fontSize = 12.sp, color = Danger)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(s.autoUpdateHours > 0, { on -> c.setSubscriptionAutoUpdate(s.id, if (on) 12 else 0) })
                                Spacer(Modifier.width(8.dp))
                                Text(if (s.autoUpdateHours > 0) t("se6891f4f66", "Обновлять автоматически (раз в {0} ч)", s.autoUpdateHours) else tr("s4627ab856b"), fontSize = 12.sp)
                            }
                        }
                        IconButton(onClick = {
                            // 0.8.4-rc1: ссылка подписки уходит зашифрованной hydra://crypt1/… —
                            // адрес панели и токен не видны в чате/на скриншоте; открывается в Hydra.
                            val link = ru.gidravpn.hydra.data.subscription.HydraCryptLink.encode(s.url, s.displayName) ?: s.url
                            setClipboard(link)
                            c.toast(t("s3288a072cf", "Зашифрованная ссылка на «{0}» скопирована в буфер.\\nОткрывается в Hydra; адрес подписки в ней скрыт.", s.displayName))
                        }) { Icon(Icons.Default.Share, tr("s8f33e0db19"), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (s.id in ui.updatingSubs) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else IconButton(onClick = { c.refreshSubscription(s.id) }) { Icon(Icons.Default.Refresh, tr("sc2f668e54f")) }
                        IconButton(onClick = { confirmDelete = s }, enabled = !ui.active) { Icon(Icons.Default.Delete, tr("s86ea33aef5")) }
                    }
                }
            }
        }
    }
}

// ============================================================== Журнал
@Composable
private fun LogScreen(c: AppController, ui: UiState) {
    val state = rememberLazyListState()
    LaunchedEffect(ui.log.size) { if (ui.log.isNotEmpty()) state.scrollToItem(ui.log.size - 1) }
    Column(Modifier.fillMaxSize()) {
        Header(tr("se10964f3d6")) {
            OutlinedButton(onClick = {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(ui.log.joinToString("\n")), null)
            }, enabled = ui.log.isNotEmpty()) { Text(tr("s4a05d8619d")) }
            OutlinedButton(onClick = { c.clearLog() }, enabled = ui.log.isNotEmpty()) { Text(tr("s98b2073ed1")) }
        }
        if (ui.log.isEmpty()) { Empty(tr("s8c2354f54d")); return }
        SelectionContainer {
            ScrollBox(Modifier.fillMaxSize(), state = state) {
            LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(10.dp), state = state) {
                items(ui.log) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            }
            }
        }
    }
}

// ============================================================== общее
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Header(title: String, actions: @Composable () -> Unit) {
    // Не помещается в одну строку — кнопки переходят под заголовок, а не сжимают его в столбик.
    FlowRow(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.height(40.dp).padding(end = 16.dp), contentAlignment = Alignment.CenterStart) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = Accent,
                fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

/** Ряд чипов/кнопок, который переносится на новую строку, если не помещается в окно. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChipRow(center: Boolean = false, content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(),
        horizontalArrangement = if (center) Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally) else Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, ZolaBorder),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            HorizontalDivider()
            content()
        }
    }
}

@Composable
internal fun Empty(text: String) = Box(Modifier.fillMaxWidth().fillMaxHeight(0.6f), contentAlignment = Alignment.Center) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 520.dp))
}

internal fun clipboard(): String = runCatching {
    Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String
}.getOrDefault("")

internal fun bytes(b: Long): String = when {
    b >= 1L shl 30 -> tr("sf4aee12c68").format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> tr("s93eb0c0182").format(b / (1L shl 20).toDouble())
    b >= 1L shl 10 -> tr("s5e4bff39bd").format(b / 1024.0)
    else -> t("s75e16f6e58", "{0} Б", b)
}

private fun date(ms: Long, time: Boolean = false): String =
    SimpleDateFormat(if (time) "dd.MM.yyyy HH:mm" else "dd.MM.yyyy").format(Date(ms))

internal fun setClipboard(text: String) {
    runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
}

internal fun openUrl(url: String) {
    runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
}

internal fun engineLabel(kind: ru.gidravpn.hydra.data.model.EngineToggles.Kind?): String = when (kind) {
    ru.gidravpn.hydra.data.model.EngineToggles.Kind.XRAY -> "Xray"
    ru.gidravpn.hydra.data.model.EngineToggles.Kind.AWG -> "AmneziaWG"
    ru.gidravpn.hydra.data.model.EngineToggles.Kind.SINGBOX -> "sing-box"
    ru.gidravpn.hydra.data.model.EngineToggles.Kind.OLCRTC -> "olcRTC (BETA)"
    ru.gidravpn.hydra.data.model.EngineToggles.Kind.OPENFLUX -> "OpenFlux (BETA)"
    ru.gidravpn.hydra.data.model.EngineToggles.Kind.WDTT -> "WDTT (BETA)"
    ru.gidravpn.hydra.data.model.EngineToggles.Kind.SLIPSTREAM -> "Slipstream (BETA)"
    ru.gidravpn.hydra.data.model.EngineToggles.Kind.TRUSTTUNNEL -> "TrustTunnel"
    null -> tr("sd69b91e487")
    else -> kind.name
}
