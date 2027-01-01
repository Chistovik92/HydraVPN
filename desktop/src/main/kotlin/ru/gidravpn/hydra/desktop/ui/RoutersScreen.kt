package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.router.RouterManager
import ru.gidravpn.hydra.router.RouterUi
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.router.RouterLink
import ru.gidravpn.hydra.router.RouterNode
import ru.gidravpn.hydra.router.RouterSection

/** Действие на роутере, которое нужно подтвердить: оно меняет то, что видят все устройства сети. */
private class Pending(val title: String, val text: String, val action: () -> Unit)

// ============================================================== Роутеры
@Composable
internal fun RoutersScreen(c: AppController, ui: UiState) {
    val m = c.routers
    val r by m.ui.collectAsState()
    val links = ui.data.routers
    val current = links.firstOrNull { it.baseUrl == r.selected }
    var confirm by remember { mutableStateOf<Pending?>(null) }

    // Пока экран открыт — опрашиваем выбранный роутер.
    LaunchedEffect(r.selected) {
        while (r.selected != null) {
            m.refresh()
            delay(10_000)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Header(tr("s20beac463b")) {
            OutlinedButton(onClick = { m.refresh() }, enabled = current != null && !r.busy) { Text(tr("sc2f668e54f")) }
            OutlinedButton(onClick = { m.reloadConfig() }, enabled = current != null && !r.busy) { Text(tr("sb14f37485f")) }
            OutlinedButton(
                onClick = {
                    confirm = Pending(tr("sb9fccc812c"), t("s0beb7c46e5", "HydraVPN for Router на «{0}» перезапустится, VPN в сети роутера прервётся на несколько секунд.", current?.name)) { m.restart() }
                },
                enabled = current != null && !r.busy,
            ) { Text(tr("s43db56ed22")) }
        }
        AddRouterForm(m)
        Spacer(Modifier.height(12.dp))
        if (links.isEmpty()) {
            Empty(tr("se8363ba6bf"))
        } else {
            RouterChips(links, r.selected, m)
            Spacer(Modifier.height(12.dp))
            if (current != null) RouterDetails(c, ui, current, r, m) { confirm = it }
        }
    }

    confirm?.let { p ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(p.title) },
            text = { Text(p.text) },
            confirmButton = { TextButton(onClick = { confirm = null; p.action() }) { Text(tr("s8d2fab2d12"), color = Danger) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("s0ec753be8d")) } },
        )
    }
}

@Composable
private fun AddRouterForm(m: RouterManager) {
    var link by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(tr("s535006019e")) })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(token, { token = it }, Modifier.weight(1f), singleLine = true,
                visualTransformation = PasswordVisualTransformation(), label = { Text(tr("s02dee32ce6"), maxLines = 1) })
            OutlinedTextField(name, { name = it }, Modifier.width(200.dp), singleLine = true, label = { Text(tr("s3de49828e8")) })
            Button(onClick = { if (m.add(link, token, name)) { link = ""; token = ""; name = "" } }, enabled = link.isNotBlank()) { Text(tr("s559a87f7cc")) }
        }
    }
}

@Composable
private fun RouterChips(links: List<RouterLink>, selected: String?, m: RouterManager) {
    ChipRow {
        links.forEach { l ->
            FilterChip(
                selected = l.baseUrl == selected,
                onClick = { m.select(l.baseUrl) },
                label = { Text(l.name + if (l.insecure) tr("se6100890cc") else "") },
            )
        }
        val cur = links.firstOrNull { it.baseUrl == selected }
        if (cur != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${cur.host}:${cur.port}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = { m.remove(cur.baseUrl) }) { Icon(Icons.Default.Delete, tr("s7dd778da22")) }
            }
        }
    }
}

@Composable
private fun RouterDetails(c: AppController, ui: UiState, link: RouterLink, r: RouterUi, m: RouterManager, ask: (Pending) -> Unit) {
    val confirm: (String, String, () -> Unit) -> Unit = { t, x, a -> ask(Pending(t, x, a)) }
    ScrollLazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { StatusCard(link, r) }
        // Роутер 1.3.0+: остальное — по его возможностям (capabilities); у старых роутеров карточек нет.
        if (r.caps.has("update")) item { RouterUpdateCard(r, m, confirm) }
        item { NodesCard(r, m) }
        item { EditableSectionsCard(r, m, confirm) }
        if (r.caps.has("rules")) item { RouterRulesCard(r, m, confirm) }
        if (r.caps.has("lists")) item { RouterListsCard(r, m, confirm) }
        item { SubscriptionsCard(c, ui, r, m, ask) }
        if (r.caps.has("servers.edit")) item { RouterServersCard(r, m, confirm) }
        if (r.caps.has("cores")) item { RouterCoresCard(r, m, confirm) }
        if (r.caps.has("settings")) item { RouterSettingsCard(r, m) }
        if (r.caps.has("sms")) item { RouterSmsCard(r, m) }
        item { RouterRadarCard(r, m, r.sections.map { it.name }) }
        item { RouterChecksCard(r, m) }
        item { RouterLog(r) }
    }
}

@Composable
private fun RCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            content()
        }
    }
}

@Composable
private fun Muted(text: String) = Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun StatusCard(link: RouterLink, r: RouterUi) = RCard(tr("s81e4bb361c")) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val (label, color) = when {
            r.busy && !r.online && r.error == null -> tr("s40b27edf9a") to Warn
            r.online -> tr("s76e9fb6aa1") to Accent
            else -> tr("s425e209c99") to Danger
        }
        Text(label, color = color, fontWeight = FontWeight.Bold)
        if (r.busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        if (r.version.isNotEmpty()) Muted(t("s23375d2aa2", "версия {0}", r.version))
        if (r.state.isNotEmpty()) Muted(t("s5d635553fd", "служба: {0}", r.state))
        if (r.uptime.isNotEmpty()) Muted(t("s49500475a7", "работает {0}", r.uptime))
    }
    if (link.insecure) Text(tr("s275e96359c"), color = Warn, fontSize = 12.sp)
    else if (link.tls && link.fingerprint == null) Muted(tr("s96c44786fd"))
    r.error?.let { Text(it, color = Danger, fontSize = 13.sp) }
    if (r.lastError.isNotEmpty()) Text(t("sc41e378664", "Последняя ошибка службы: {0}", r.lastError), color = Warn, fontSize = 12.sp)
}

@Composable
private fun NodesCard(r: RouterUi, m: RouterManager) = RCard(tr("s3293ac18db")) {
    r.nodesError?.let { Text(t("s9768aef228", "Список узлов недоступен: {0}", it), color = Warn, fontSize = 12.sp) }
    val byName = r.nodes.associateBy { it.name }
    val groups = r.nodes.filter { it.isGroup && it.type.equals("Selector", true) }
    if (groups.isEmpty() && r.nodesError == null) Muted(tr("se29f3b122e"))
    groups.forEach { g ->
        Text(g.name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        g.members.forEach { name ->
            val node: RouterNode? = byName[name]
            val ms = r.delays[name] ?: node?.delayMs ?: 0
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = g.now == name, onClick = { m.selectNode(g.name, name) }, label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                node?.country?.takeIf { it.isNotEmpty() }?.let { Muted(it) }
                when {
                    ms > 0 -> Text(t("s29c6c0e10d", "{0} мс", ms), fontSize = 12.sp, color = Accent)
                    ms < 0 -> Text(tr("s967d691b4f"), fontSize = 12.sp, color = Danger)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { m.testNode(name) }, enabled = !r.busy) { Text(tr("s52dec92eda")) }
            }
        }
    }
}

@Composable
private fun SubscriptionsCard(c: AppController, ui: UiState, r: RouterUi, m: RouterManager, ask: (Pending) -> Unit) = RCard(tr("s045461d285")) {
    r.subscriptions.forEach { s ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.url, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Muted(t("sea9237970c", "секция {0}", s.section) + if (s.autoUpdate) t("s8f76f8a8b2", " · автообновление раз в {0} ч", "%.0f".format(s.updateIntervalHours)) else tr("sf36718c000"))
            }
            IconButton(onClick = { m.refreshSubscription(s.index) }, enabled = !r.busy) { Icon(Icons.Default.Refresh, tr("s2b2dff43bf")) }
            IconButton(
                onClick = { ask(Pending(tr("s3ee3cd4666"), tr("s0f0fd2893d")) { m.deleteSubscription(s.index) }) },
                enabled = !r.busy,
            ) { Icon(Icons.Default.Delete, tr("s86ea33aef5")) }
        }
    }
    if (r.subscriptions.isEmpty()) Muted(tr("s2839caa166"))

    var section by remember(r.sections) { mutableStateOf(r.sections.firstOrNull()?.name.orEmpty()) }
    var url by remember { mutableStateOf("") }
    Spacer(Modifier.height(4.dp))
    if (r.sections.isEmpty()) {
        Muted(tr("sd124a7d46b"))
        return@RCard
    }
    ChipRow {
        Muted(tr("sf3a753d97d"))
        r.sections.forEach { s -> FilterChip(selected = section == s.name, onClick = { section = s.name }, label = { Text(s.title) }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(url, { url = it }, Modifier.weight(1f), singleLine = true, label = { Text(tr("sdb237e254a")) })
        Button(onClick = { m.addSubscription(section, url.trim()); url = "" }, enabled = url.isNotBlank() && section.isNotEmpty() && !r.busy) { Text(tr("s559a87f7cc")) }
    }
    val own = ui.data.subscriptions.filter { it.url.startsWith("http", true) }
    if (own.isNotEmpty()) {
        Muted(tr("sea778285ff"))
        ChipRow {
            own.forEach { s ->
                OutlinedButton(
                    onClick = { m.addSubscription(section, s.url) },
                    enabled = section.isNotEmpty() && !r.busy,
                ) { Text(s.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
private fun RouterLog(r: RouterUi) = RCard(tr("s71e844654c")) {
    if (r.logs.isEmpty()) {
        Muted(tr("s95f67624b0"))
        return@RCard
    }
    SelectionContainer {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background, RoundedCornerShape(6.dp)).padding(8.dp)) {
            r.logs.takeLast(40).forEach { e ->
                val color = when (e.level.lowercase()) {
                    "error" -> Danger
                    "warn", "warning" -> Warn
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Text("${e.time.substringAfter('T').substringBefore('.').take(8)} ${e.level.uppercase()} ${e.message}",
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = color)
            }
        }
    }
}
