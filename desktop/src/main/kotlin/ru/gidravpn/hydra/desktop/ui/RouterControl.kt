package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import ru.gidravpn.hydra.router.RouterList
import ru.gidravpn.hydra.router.RouterManager
import ru.gidravpn.hydra.router.RouterRule
import ru.gidravpn.hydra.router.RouterUi

// Полное управление роутером 1.3.0+ (возможности приходят из /api/v1/capabilities): обновление роутера,
// ядра и их версии, правила маршрутизации, списки, серверы, настройки (в том числе Telegram-бот) и SMS.
// У старых роутеров этих карточек нет — RoutersScreen показывает их по r.caps.

private typealias Ask = (String, String, () -> Unit) -> Unit

@Composable
internal fun RouterUpdateCard(r: RouterUi, m: RouterManager, ask: Ask) = MCard(tr("sed978dd705")) {
    val u = r.update
    if (u == null) {
        Hint(tr("s81f1664ee7"))
        return@MCard
    }
    Text(t("sf5d2a63b34", "Установлена {0}", u.optString("current")) + (u.optString("latest").takeIf { it.isNotBlank() }?.let { t("s8e1ea071dd", ", последняя {0}", it) } ?: ""), fontSize = 13.sp)
    u.optString("state").takeIf { it.isNotBlank() && it != "idle" }?.let { Hint(t("sd313c8e17f", "Состояние: {0}", it)) }
    u.optString("error").takeIf { it.isNotBlank() }?.let { Hint(t("sc02ccc1c7b", "Ошибка: {0}", it)) }
    var version by remember { mutableStateOf("") }
    ChipRow {
        OutlinedButton(onClick = { m.checkUpdate() }, enabled = !r.busy) { Text(tr("s52dec92eda")) }
        if (u.optBoolean("update_available")) {
            Button(onClick = { ask(t("s5fcf499268", "Обновить роутер до {0}?", u.optString("latest")), tr("s31b345b3cf")) { m.installUpdate(null) } },
                enabled = !r.busy) { Text(tr("sc2f668e54f")) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(version, { version = it.trim() }, Modifier.width(200.dp), singleLine = true, label = { Text(tr("s571d46f0e6")) })
        OutlinedButton(onClick = { ask(t("sf6dd38b890", "Установить версию {0}?", version), tr("s565fc2461c")) { m.installUpdate(version) } },
            enabled = version.matches(Regex("^v?[0-9]+[.][0-9]+[.][0-9]+(-[0-9A-Za-z.]+)?$")) && !r.busy) { Text(tr("sce88d35b18")) }
    }
}

@Composable
internal fun RouterCoresCard(r: RouterUi, m: RouterManager, ask: Ask) = MCard(tr("sd44a72313e")) {
    Hint(tr("s194811cf6d"))
    r.cores.forEach { core ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(core.name, fontWeight = FontWeight.Medium, fontSize = 13.sp, modifier = Modifier.width(110.dp))
                Text(core.installed.ifBlank { if (core.binary.isBlank()) tr("sc0b88c5e3c") else tr("sc390a39468") }, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (core.selectable) OutlinedButton(onClick = { m.loadCoreVersions(core.name) }, enabled = !r.busy) { Text(tr("s24ced72874")) }
            }
            if (core.installState != "idle") {
                val progress = if (core.size > 0) " ${core.downloaded * 100 / core.size}%" else ""
                Hint(t("sfeeb3679fd", "Установка {0}: {1}{2} {3}", core.installVersion, core.installState, progress, core.installError).trim())
            }
            if (core.kept.isNotEmpty()) Hint(t("s875250eff2", "На роутере: {0} — переключение без загрузки", core.kept.joinToString(", ")))
            r.coreVersions[core.name]?.let { rels ->
                ChipRow {
                    listOf("latest" to tr("s235d449bfc"), "beta" to tr("sa4f9ba62e5")).forEach { (v, t) ->
                        OutlinedButton(onClick = { ask(t("se150fb3936", "Установить {0}: {1}?", core.name, t), tr("s177978f1c6")) { m.installCore(core.name, v) } },
                            enabled = !r.busy) { Text(t) }
                    }
                }
                ChipRow {
                    rels.take(12).forEach { rel ->
                        FilterChip(selected = rel.version == core.installed, enabled = !r.busy,
                            onClick = { ask(t("s8dfa530c65", "Установить {0} {1}?", core.name, rel.version), if (rel.prerelease) tr("s8a627fc94b") else "") { m.installCore(core.name, rel.version) } },
                            label = { Text(rel.version + if (rel.prerelease) " β" else "") })
                    }
                }
            }
        }
    }
}

private fun JSONObject.strings(key: String): List<String> = optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()

/** Правило: раздел, домены (суффиксы), адреса, устройства, порт. Остальные поля правила сохраняются как были. */
@Composable
private fun RuleDialog(existing: RouterRule?, sections: List<String>, m: RouterManager, onClose: () -> Unit) {
    val base = existing?.raw ?: JSONObject()
    var section by remember { mutableStateOf(existing?.section ?: sections.firstOrNull().orEmpty()) }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }
    var domains by remember { mutableStateOf(base.strings("domain_suffix").joinToString("\n")) }
    var ips by remember { mutableStateOf(base.strings("destination").joinToString("\n")) }
    var sources by remember { mutableStateOf(base.strings("source").joinToString("\n")) }
    var port by remember { mutableStateOf(base.optString("port")) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing == null) tr("sb559f9f1ca") else t("sc4f342943e", "Правило {0}", existing.index + 1)) },
        text = {
            ScrollableColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipRow {
                    Hint(tr("s2007848ba6"))
                    sections.forEach { s -> FilterChip(selected = section == s, onClick = { section = s }, label = { Text(s) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Switch(enabled, { enabled = it }); Text(tr("s2e304ad867")) }
                OutlinedTextField(domains, { domains = it }, Modifier.fillMaxWidth().height(90.dp), label = { Text(tr("s1f619d6655")) })
                OutlinedTextField(ips, { ips = it }, Modifier.fillMaxWidth().height(70.dp), label = { Text(tr("s6e52aea61d")) })
                OutlinedTextField(sources, { sources = it }, Modifier.fillMaxWidth().height(70.dp), label = { Text(tr("sc865b66d41")) })
                OutlinedTextField(port, { port = it.filter { c -> c.isDigit() || c == ',' || c == '-' } }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("sbcaac3ae07")) })
            }
        },
        confirmButton = {
            TextButton(enabled = section.isNotBlank(), onClick = {
                val rule = JSONObject(base.toString()).apply {
                    put("section", section); put("enabled", enabled)
                    put("domain_suffix", JSONArray(lines(domains))); put("destination", JSONArray(lines(ips)))
                    put("source", JSONArray(lines(sources))); put("port", port.trim())
                }
                m.saveRule(existing?.index, rule); onClose()
            }) { Text(tr("s4864057d62"), color = Accent) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("s0ec753be8d")) } },
    )
}

@Composable
internal fun RouterRulesCard(r: RouterUi, m: RouterManager, ask: Ask) = MCard(tr("s83ac19a751")) {
    var editing by remember { mutableStateOf<RouterRule?>(null) }
    var adding by remember { mutableStateOf(false) }
    Hint(tr("s616f16163b"))
    if (r.rules.isEmpty()) Hint(tr("se21e3a044b"))
    r.rules.forEach { rule ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("→ ${rule.section}" + if (rule.enabled) "" else tr("s0ea5ec85a5"), fontSize = 13.sp)
                Hint(rule.summary)
            }
            IconButton(onClick = { editing = rule }, enabled = !r.busy) { Icon(Icons.Default.Edit, tr("s9d809f884b")) }
            IconButton(onClick = { ask(tr("s88b4efa32d"), rule.summary) { m.deleteRule(rule.index) } }, enabled = !r.busy) { Icon(Icons.Default.Delete, tr("s86ea33aef5")) }
        }
    }
    OutlinedButton(onClick = { adding = true }, enabled = !r.busy && r.sections.isNotEmpty()) { Text(tr("s3d573025c3")) }
    val names = r.sections.map { it.name }
    editing?.let { RuleDialog(it, names, m) { editing = null } }
    if (adding) RuleDialog(null, names, m) { adding = false }
}

@Composable
private fun ListDialog(existing: RouterList?, m: RouterManager, onClose: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var url by remember { mutableStateOf(existing?.url.orEmpty()) }
    var entries by remember { mutableStateOf(existing?.entries.orEmpty().joinToString("\n")) }
    val nameOk = Regex("^[A-Za-z0-9_.-]{1,64}$").matches(name)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing == null) tr("se74560d33b") else t("sb8eea962aa", "Список «{0}»", existing.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (existing == null) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s71aac9b5f3")) })
                OutlinedTextField(url, { url = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s731457f73f")) })
                OutlinedTextField(entries, { entries = it }, Modifier.fillMaxWidth().height(140.dp), label = { Text(tr("s126c07a676")) })
                Hint(tr("s037769251d"))
            }
        },
        confirmButton = {
            TextButton(enabled = nameOk, onClick = {
                val list = JSONObject((existing?.raw ?: JSONObject()).toString()).apply {
                    put("name", name.trim()); put("url", url); put("entries", JSONArray(lines(entries)))
                    if (optString("type").isBlank()) put("type", "domain")
                }
                m.saveList(existing?.name, list); onClose()
            }) { Text(tr("s4864057d62"), color = Accent) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("s0ec753be8d")) } },
    )
}

@Composable
internal fun RouterListsCard(r: RouterUi, m: RouterManager, ask: Ask) = MCard(tr("s79485a4d06")) {
    var editing by remember { mutableStateOf<RouterList?>(null) }
    var adding by remember { mutableStateOf(false) }
    r.lists.forEach { l ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(l.name, fontSize = 13.sp)
                Hint(l.url.ifBlank { t("s35ac38a82f", "{0} записей", l.entries.size) })
            }
            IconButton(onClick = { editing = l }, enabled = !r.busy) { Icon(Icons.Default.Edit, tr("s9d809f884b")) }
            IconButton(onClick = { ask(t("sd3308687f2", "Удалить список «{0}»?", l.name), tr("s6e22030966")) { m.deleteList(l.name) } }, enabled = !r.busy) {
                Icon(Icons.Default.Delete, tr("s86ea33aef5"))
            }
        }
    }
    OutlinedButton(onClick = { adding = true }, enabled = !r.busy) { Text(tr("sa7eaa4a52d")) }
    editing?.let { ListDialog(it, m) { editing = null } }
    if (adding) ListDialog(null, m) { adding = false }
}

private val SERVER_TEMPLATE = JSONObject().put("name", "vless-in").put("enabled", true).put("protocol", "vless")
    .put("listen", "0.0.0.0").put("listen_port", 8443).put("routing_mode", "rules")

/** Сервер правится как JSON (поля servers: роутера, docs/API.md); скрытые ключи роутер оставит прежними. */
@Composable
private fun ServerDialog(existing: JSONObject?, m: RouterManager, onClose: () -> Unit) {
    var text by remember { mutableStateOf((existing ?: SERVER_TEMPLATE).toString(2)) }
    val parsed = runCatching { JSONObject(text) }.getOrNull()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing == null) tr("s3c250fe3b7") else t("s783b4f7252", "Сервер «{0}»", existing.optString("name"))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().height(260.dp), isError = parsed == null,
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp), label = { Text("JSON") })
                Hint(tr("s845a09b0d3"))
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null && parsed.optString("name").isNotBlank(), onClick = {
                parsed?.let { m.saveServer(existing?.optString("name"), it) }; onClose()
            }) { Text(tr("s4864057d62"), color = Accent) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("s0ec753be8d")) } },
    )
}

@Composable
internal fun RouterServersCard(r: RouterUi, m: RouterManager, ask: Ask) = MCard(tr("sb5ed855bee")) {
    var editing by remember { mutableStateOf<JSONObject?>(null) }
    var adding by remember { mutableStateOf(false) }
    Hint(tr("se58f6e6132"))
    r.servers.forEach { s ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(s.optString("name") + if (s.optBoolean("enabled")) "" else tr("sf149c0a3b1"), fontSize = 13.sp)
                Hint(t("s23322e96b0", "{0} · порт {1}", s.optString("protocol"), s.optInt("listen_port")))
            }
            IconButton(onClick = { editing = s }, enabled = !r.busy) { Icon(Icons.Default.Edit, tr("s9d809f884b")) }
            IconButton(onClick = { ask(t("s34bbdfc90e", "Удалить сервер «{0}»?", s.optString("name")), tr("s561f6fba50")) { m.deleteServer(s.optString("name")) } }, enabled = !r.busy) {
                Icon(Icons.Default.Delete, tr("s86ea33aef5"))
            }
        }
    }
    OutlinedButton(onClick = { adding = true }, enabled = !r.busy) { Text(tr("s1feff61693")) }
    editing?.let { ServerDialog(it, m) { editing = null } }
    if (adding) ServerDialog(null, m) { adding = false }
}

/** Переключатели настроек роутера, которые чаще всего меняют. */
private val TOGGLES = listOf(
    "disable_quic" to tr("sb1f22361ad"),
    "exclude_ntp" to tr("sd522c1a097"),
    "enable_ipv6" to "IPv6",
    "fakeip_enabled" to "FakeIP",
    "download_lists_via_proxy" to tr("s675737b77a"),
    "download_components_via_proxy" to tr("s84a8b1d170"),
    "list_update_enabled" to tr("s76267f06d3"),
    "component_update_check_enabled" to tr("s97ae112020"),
)

@Composable
private fun SettingSwitch(r: RouterUi, m: RouterManager, s: JSONObject, key: String, title: String) {
    if (!s.has(key)) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(s.optBoolean(key), { m.setSetting(key, it) }, enabled = !r.busy)
        Text(title, fontSize = 13.sp)
    }
}

@Composable
internal fun RouterSettingsCard(r: RouterUi, m: RouterManager) = MCard(tr("s0a6aec027b")) {
    val s = r.settings
    if (s == null) {
        Hint(tr("s866aa121b9"))
        return@MCard
    }
    TOGGLES.forEach { (key, title) -> SettingSwitch(r, m, s, key, title) }
    var dns by remember(s) { mutableStateOf(s.strings("dns_server").joinToString(", ")) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(dns, { dns = it }, Modifier.weight(1f), singleLine = true, label = { Text(tr("s832ad8fb77")) })
        OutlinedButton(onClick = { m.setSetting("dns_server", dns.split(',').map { it.trim() }.filter { it.isNotEmpty() }) }, enabled = !r.busy) { Text(tr("s4864057d62")) }
    }
    if (!s.has("telegram_bot_token")) return@MCard
    Text(tr("sd20ff14715"), fontWeight = FontWeight.Medium, fontSize = 13.sp)
    Hint(tr("s86fe40d044"))
    var token by remember { mutableStateOf("") }
    var chats by remember(s) { mutableStateOf(s.optJSONArray("telegram_chat_ids")?.let { a -> (0 until a.length()).joinToString(", ") { a.optLong(it).toString() } }.orEmpty()) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(token, { token = it.trim() }, Modifier.weight(1f), singleLine = true, visualTransformation = PasswordVisualTransformation(),
            label = { Text(if (s.optString("telegram_bot_token").isNotBlank()) tr("s7bf57ad81f") else tr("s3cc7531477")) })
        OutlinedButton(onClick = { m.setSetting("telegram_bot_token", token); token = "" }, enabled = token.contains(':') && !r.busy) { Text(tr("s4864057d62")) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(chats, { chats = it }, Modifier.weight(1f), singleLine = true, label = { Text(tr("sbba65302e7")) })
        OutlinedButton(onClick = { m.setSetting("telegram_chat_ids", chats.split(',').mapNotNull { it.trim().toLongOrNull() }) }, enabled = !r.busy) { Text(tr("s4864057d62")) }
    }
    SettingSwitch(r, m, s, "telegram_via_proxy", tr("s9ffe964689"))
    SettingSwitch(r, m, s, "sms_forward", tr("sf4ffee43d3"))
    SettingSwitch(r, m, s, "sms_delete_forwarded", tr("seeb75d5864"))
}

@Composable
internal fun RouterSmsCard(r: RouterUi, m: RouterManager) = MCard(tr("s82faf42b5e")) {
    if (r.smsModems.isEmpty()) {
        Hint(tr("s3e8b800d12"))
        return@MCard
    }
    Hint(t("s2326fb1f77", "Источник: {0}", r.smsModems.joinToString(", ")))
    if (r.sms.isEmpty()) Hint(tr("sbcfe69ba71"))
    r.sms.takeLast(10).reversed().forEach { s ->
        Text("${s.from} · ${s.time}", fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Text(s.text, fontSize = 13.sp)
    }
    var to by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(to, { to = it.filter { c -> c.isDigit() || c == '+' } }, Modifier.width(170.dp), singleLine = true, label = { Text(tr("s1bb3d154c7")) })
        OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true, label = { Text(tr("s93970437e2")) })
        OutlinedButton(onClick = { m.sendSms(to, text); text = "" }, enabled = to.length >= 3 && text.isNotBlank() && !r.busy) { Text(tr("s76dcf737a6")) }
    }
    TextButton(onClick = { m.refreshSms() }, enabled = !r.busy) { Text(tr("sc2f668e54f")) }
}
