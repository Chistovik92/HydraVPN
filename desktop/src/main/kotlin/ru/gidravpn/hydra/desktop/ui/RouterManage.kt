package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.router.RouterManager
import ru.gidravpn.hydra.router.RouterSection
import ru.gidravpn.hydra.router.RouterUi

// Управление роутером из Hydra на ПК (0.7.1): разделы (включить/выключить, править, добавить, удалить),
// аккаунт бота «Радар» на самом роутере, диагностика. Это то, что даёт управляющий API роутера
// (`/api/v1/sections`, `/radar`, `/check`), — раньше экран умел только смотреть.

@Composable
internal fun MCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            content()
        }
    }
}

@Composable
internal fun Hint(text: String) = Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

private val ACTIONS = listOf("connection" to tr("s3c0423bc77"), "bypass" to tr("s513fdbd322"), "block" to tr("se481dedaf2"))
private val PROVIDERS = listOf("singbox", "zapret", "zapret2", "byedpi", "auto")

internal fun lines(s: String) = s.lines().map { it.trim() }.filter { it.isNotEmpty() }

/** Диалог «раздел»: имя задаётся только при добавлении. */
@Composable
private fun SectionDialog(existing: RouterSection?, m: RouterManager, busy: Boolean, onClose: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var label by remember { mutableStateOf(existing?.label.orEmpty()) }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }
    var action by remember { mutableStateOf(existing?.action?.ifBlank { "connection" } ?: "connection") }
    var provider by remember { mutableStateOf(existing?.provider ?: "singbox") }
    var community by remember { mutableStateOf(existing?.list("community_lists").orEmpty().joinToString("\n")) }
    var ruleSet by remember { mutableStateOf(existing?.list("rule_set").orEmpty().joinToString("\n")) }
    var fully by remember { mutableStateOf(existing?.list("fully_routed_ips").orEmpty().joinToString("\n")) }
    val nameOk = existing != null || Regex("^[A-Za-z0-9_.-]{1,64}$").matches(name)

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing == null) tr("sca87a65f13") else t("s966129162a", "Раздел «{0}»", existing.title)) },
        text = {
            ScrollableColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (existing == null) {
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, isError = name.isNotEmpty() && !nameOk,
                        label = { Text(tr("sf9978c6d31")) })
                }
                OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s3de49828e8")) })
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(enabled, { enabled = it }); Text(tr("s12b6f10396"))
                }
                ChipRow {
                    Hint(tr("sc7c82934b3"))
                    ACTIONS.forEach { (v, t) -> FilterChip(selected = action == v, onClick = { action = v }, label = { Text(t) }) }
                }
                ChipRow {
                    Hint(tr("s30eff38d4b"))
                    PROVIDERS.forEach { p -> FilterChip(selected = provider == p, onClick = { provider = p }, label = { Text(p) }) }
                }
                OutlinedTextField(community, { community = it }, Modifier.fillMaxWidth().height(90.dp), label = { Text(tr("seedca48633")) })
                OutlinedTextField(ruleSet, { ruleSet = it }, Modifier.fillMaxWidth().height(90.dp), label = { Text(tr("sf0dbdbffbd")) })
                OutlinedTextField(fully, { fully = it }, Modifier.fillMaxWidth().height(90.dp), label = { Text(tr("sd249a9aff6")) })
                Hint(tr("s6fa0a9fb52"))
            }
        },
        confirmButton = {
            TextButton(
                enabled = nameOk && !busy,
                onClick = {
                    val e = RouterManager.SectionEdit(label.trim(), enabled, action, provider, lines(community), lines(ruleSet), lines(fully))
                    if (existing == null) m.addSection(name.trim(), e) else m.saveSection(existing, e)
                    onClose()
                },
            ) { Text(tr("s4864057d62"), color = Accent) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("s0ec753be8d")) } },
    )
}

@Composable
internal fun EditableSectionsCard(r: RouterUi, m: RouterManager, ask: (String, String, () -> Unit) -> Unit) = MCard(tr("s946ee08764")) {
    var editing by remember { mutableStateOf<RouterSection?>(null) }
    var adding by remember { mutableStateOf(false) }
    if (r.sections.isEmpty()) Hint(tr("sfd71b4b071"))
    r.sections.forEach { s ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(s.enabled, { m.setSectionEnabled(s, it) }, enabled = s.editable && !r.busy)
            Column(Modifier.weight(1f)) {
                Text(s.title, fontSize = 13.sp)
                Hint("${s.name} · ${s.action} · ${s.provider}" + if (s.editable) "" else tr("s6da3ba04fd"))
            }
            IconButton(onClick = { editing = s }, enabled = s.editable && !r.busy) { Icon(Icons.Default.Edit, tr("s9d809f884b")) }
            IconButton(
                onClick = { ask(t("s98478b40c7", "Удалить раздел «{0}»?", s.title), tr("s49e5308ee1")) { m.deleteSection(s.name) } },
                enabled = !r.busy,
            ) { Icon(Icons.Default.Delete, tr("s86ea33aef5")) }
        }
    }
    OutlinedButton(onClick = { adding = true }, enabled = !r.busy) { Text(tr("s2425d9fb2c")) }
    editing?.let { s -> SectionDialog(s, m, r.busy) { editing = null } }
    if (adding) SectionDialog(null, m, r.busy) { adding = false }
}

@Composable
internal fun RouterRadarCard(r: RouterUi, m: RouterManager, sectionNames: List<String>) = MCard(tr("s2b7df09c2b")) {
    val radar = r.radar
    if (radar != null && radar.linked) {
        Text(if (radar.username.isNotBlank()) t("secec0465ce", "Подключён как @{0}", radar.username) else tr("sfe4949d09e"), fontWeight = FontWeight.Medium, fontSize = 13.sp)
        if (radar.server.isNotBlank()) Hint(radar.server)
        Hint(tr("s76c5da0522"))
        ChipRow {
            OutlinedButton(onClick = { m.radarSync(null) }, enabled = !r.busy) { Text(tr("s7f710da414")) }
            TextButton(onClick = { m.radarUnlink() }, enabled = !r.busy) { Text(tr("sc1c52e0c98")) }
        }
    } else {
        var server by remember { mutableStateOf("") }
        var code by remember { mutableStateOf("") }
        var section by remember(sectionNames) { mutableStateOf(sectionNames.firstOrNull().orEmpty()) }
        Hint(tr("s7ddcc9493b"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(server, { server = it }, Modifier.weight(1f), singleLine = true, label = { Text(tr("sd802450944")) })
            OutlinedTextField(code, { code = it.filter(Char::isDigit).take(8) }, Modifier.width(170.dp), singleLine = true, label = { Text(tr("s13922022cf")) })
        }
        if (sectionNames.size > 1) {
            ChipRow {
                Hint(tr("s60befabf05"))
                sectionNames.forEach { n -> FilterChip(selected = section == n, onClick = { section = n }, label = { Text(n) }) }
            }
        }
        Button(
            onClick = { m.radarLink(server.trim(), code, section.ifBlank { null }); code = "" },
            enabled = server.isNotBlank() && code.length == 8 && !r.busy,
        ) { Text(tr("s653c1d49f4")) }
    }
}

@Composable
internal fun RouterChecksCard(r: RouterUi, m: RouterManager) = MCard(tr("s3c37b3f31f")) {
    ChipRow {
        listOf("global" to tr("sd7672c5e4a"), "dns" to "DNS", "singbox" to "sing-box", "nft" to tr("sba6d97507d"), "proxy" to tr("s2a1fdbf518")).forEach { (id, t) ->
            OutlinedButton(onClick = { m.runCheck(id) }, enabled = !r.busy) { Text(t) }
        }
    }
    r.checks.forEach { (name, text) ->
        Hint(t("sb57f5d9e01", "Проверка «{0}»:", name))
        SelectionContainer {
            Text(text.ifBlank { tr("sa6eece81f9") }, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background, RoundedCornerShape(6.dp)).padding(8.dp))
        }
    }
    if (r.checks.isEmpty()) Hint(tr("sf7e18c8014"))
    if (r.statusDetails.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Hint(tr("sd5983e06f9"))
        r.statusDetails.forEach { (k, v) -> Hint("$k: $v") }
    }
}
