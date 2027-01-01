package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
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
import ru.gidravpn.hydra.data.model.GeoRoutingMode
import ru.gidravpn.hydra.data.model.NetRuleType
import ru.gidravpn.hydra.data.model.SplitTunnelMode
import ru.gidravpn.hydra.data.model.countryName
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.ConnectionMode
import ru.gidravpn.hydra.desktop.Os
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.core.Processes
import ru.gidravpn.hydra.desktop.core.Rules
import java.io.File

/**
 * Маршрутизация — то же, что на Android в «Раздельном туннелировании» и «Маршрутизации»:
 * по приложениям (здесь — по процессам/программам), по сайтам и IP, по странам и
 * профили маршрутизации.
 */
internal enum class RouteTab(val title: String) { PROGRAMS(tr("sa9fef9c65f")), SITES(tr("sb44170d46d")), DPI(tr("s391eb47591")), EXITS(tr("s2e25a74ec2")), MORE(tr("sca74a0de36")) }

/**
 * «Маршрутизация» (0.7.14): одно место вместо длинной простыни. Пять вкладок — по вопросу на каждую: какие программы идут через VPN
 * и куда, что делать с сайтами и адресами, как обойти блокировки, какие бывают выходы, страны/geo-базы/профили.
 * [startTab] — какая вкладка открыта (нужно тестам отрисовки).
 */
@Composable
internal fun RoutingScreen(c: AppController, ui: UiState, startTab: RouteTab = RouteTab.PROGRAMS) {
    val s = ui.data.settings
    val r = s.routing
    var tab by remember { mutableStateOf(startTab) }
    Column {
        Header(tr("sd84c192db0")) {}
        Text(tr("s6169686729"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
        if (ui.active) Text(tr("s7041f1744e"), color = Warn, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
        ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 0.dp) {
            RouteTab.entries.forEach { t -> Tab(selected = tab == t, onClick = { tab = t }, text = { Text(t.title) }) }
        }
        Spacer(Modifier.height(12.dp))
        ScrollLazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (tab) {
                RouteTab.PROGRAMS -> {
                    item {
                        Section(tr("se527b01790")) {
                            Text(
                                tr("sbe8d948dcb") +
                                    if (s.mode == ConnectionMode.PROXY) tr("s5f45bf4344") +
                                        tr("s6c1e081ae9") else tr("s695864640d"),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SplitModeDrop(tr("sff0fbd56f4"), r.appMode, tr("s2afea4996a"), tr("s69aae6e68c"), tr("s49693145da")) { c.setAppMode(it) }
                            if (r.appMode != SplitTunnelMode.OFF) {
                                AppsEditor(c, r.apps)
                                if (r.apps.isEmpty()) Text(tr("s2b5b0259fe"), color = Warn, fontSize = 12.sp)
                            }
                        }
                    }
                    programRulesItems(c, ui)
                }
                RouteTab.SITES -> {
                    item {
                        Section(tr("s450f6d6926")) {
                            Text(tr("s2844d139e9"),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            SplitModeDrop(tr("sff0fbd56f4"), r.netMode, tr("sd934aed196"), tr("sc7ed1bba81"), tr("s4f23f277a0")) { c.setNetMode(it) }
                            if (r.netMode != SplitTunnelMode.OFF) NetRulesEditor(c, ui)
                        }
                    }
                    sitesRulesItems(c, ui)
                }
                RouteTab.DPI -> dpiItems(c, ui)
                RouteTab.EXITS -> {
                    item {
                        Text(tr("s3af9575af9"),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    exitsItems(c, ui)
                }
                RouteTab.MORE -> {
                    item { GeoSection(c, ui) }
                    geoLayerItems(c, ui)
                    item { ProfilesSection(c, ui) }
                }
            }
        }
    }
}

@Composable
private fun SplitModeDrop(label: String, mode: SplitTunnelMode, off: String, include: String, exclude: String, onChange: (SplitTunnelMode) -> Unit) {
    val opts = listOf(SplitTunnelMode.OFF to off, SplitTunnelMode.INCLUDE to include, SplitTunnelMode.EXCLUDE to exclude)
    DropField(label, opts.first { it.first == mode }.second, opts, onChange, selected = mode)
}

@Composable
private fun AppsEditor(c: AppController, apps: List<String>) {
    var input by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(input, { input = it }, Modifier.weight(1f), singleLine = true,
            label = { Text(if (Platform.os == Os.WINDOWS) tr("s24e3be4ff5") else tr("s6840996a3e")) })
        Button(onClick = { c.addApps(listOf(input)); input = "" }, enabled = input.isNotBlank()) { Text(tr("s559a87f7cc")) }
        OutlinedButton(onClick = { picking = true }) { Text(tr("sf32c05a92d")) }
    }
    apps.forEach { a ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(a, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
            Text(if (Rules.isPath(a)) tr("s55a097df76") else tr("sfca3a9cc3e"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { c.removeApp(a) }) { Icon(Icons.Default.Close, tr("s9c7449bfd1")) }
        }
    }
    if (picking) ProcessPicker(apps, onDismiss = { picking = false }) { chosen -> c.addApps(chosen); picking = false }
}

/** Запущенные программы с поиском; можно отметить несколько. */
@Composable
private fun ProcessPicker(current: List<String>, onDismiss: () -> Unit, onPick: (List<String>) -> Unit) {
    val all = remember { Processes.running() }
    var query by remember { mutableStateOf("") }
    var byPath by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    val have = current.map { it.lowercase() }.toSet()
    val shown = all.filter { query.isBlank() || it.name.contains(query, true) || it.path.contains(query, true) }
        .let { list -> if (byPath) list else list.distinctBy { it.name.lowercase() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("sf1b63dad1e")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s6433b522a1")) })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(byPath, { byPath = it })
                    Text(tr("s13dbf5d0a1"), fontSize = 12.sp)
                }
                ScrollLazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { if (byPath) it.path else it.name.lowercase() }) { p ->
                        val value = if (byPath) p.path else p.name
                        val already = value.lowercase() in have
                        Row(Modifier.fillMaxWidth().clickable(enabled = !already) {
                            chosen = if (value in chosen) chosen - value else chosen + value
                        }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(already || value in chosen, null, enabled = !already)
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(p.path, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if (all.isEmpty()) Text(tr("s6d67b81053"), color = Warn, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onPick(chosen.toList()) }, enabled = chosen.isNotEmpty()) { Text(t("scdcc653daf", "Добавить ({0})", chosen.size)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("s0ec753be8d")) } },
    )
}

@Composable
private fun NetRulesEditor(c: AppController, ui: UiState) {
    var input by remember { mutableStateOf("") }
    var type by remember { mutableStateOf<NetRuleType?>(null) }
    val types = listOf(null to tr("s5695330ffb"), NetRuleType.DOMAIN_SUFFIX to tr("sfa3b9864e1"), NetRuleType.DOMAIN to tr("sf50ff16f92"),
        NetRuleType.DOMAIN_KEYWORD to tr("s448a277e65"), NetRuleType.IP_CIDR to tr("s62a90f58b5"))
    DropField(tr("sd25691ca40"), types.first { it.first == type }.second, types, { type = it }, selected = type)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(input, { input = it }, Modifier.weight(1f), singleLine = true,
            label = { Text(tr("s4a2ae93fff")) })
        Button(onClick = {
            val parts = input.split(',', ' ', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            val failed = parts.filterNot { c.addNetRule(type, it) }
            input = failed.joinToString(", ")
        }, enabled = input.isNotBlank()) { Text(tr("s559a87f7cc")) }
    }
    val rules = ui.data.settings.routing.netRules
    if (rules.isEmpty()) Text(tr("s0479a95e34"), color = Warn, fontSize = 12.sp)
    rules.forEach { rule ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(rule.value, Modifier.weight(1f), fontSize = 13.sp)
            Text(types.firstOrNull { it.first == rule.type }?.second ?: rule.type.name, fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { c.removeNetRule(rule) }) { Icon(Icons.Default.Close, tr("s9c7449bfd1")) }
        }
    }
}

@Composable
private fun GeoSection(c: AppController, ui: UiState) {
    val r = ui.data.settings.routing
    val geoDir = remember { Platform.geoDir() }
    val all = remember(geoDir) {
        geoDir?.let { File(it, "geoip").list()?.filter { n -> n.endsWith(".srs") }?.map { n -> n.removeSuffix(".srs") } }
            .orEmpty().sorted().map { it to countryName(it) }
    }
    val withDomains = remember(geoDir) {
        geoDir?.let { File(it, "geosite").list()?.map { n -> n.removeSuffix(".srs") }?.toSet() }.orEmpty()
    }
    Section(tr("s41c6158219")) {
        if (geoDir == null) { Text(tr("s11f4bb72c7"), color = Warn, fontSize = 13.sp); return@Section }
        val geoOpts = listOf(GeoRoutingMode.OFF to tr("sd934aed196"), GeoRoutingMode.DIRECT to tr("s8a9c6e86c8"), GeoRoutingMode.VIA_PROXY to tr("s0233c7c774"))
        DropField(tr("sff0fbd56f4"), geoOpts.first { it.first == r.geoMode }.second, geoOpts, { m -> c.updateRouting { it.copy(geoMode = m) } }, selected = r.geoMode)
        if (r.geoMode == GeoRoutingMode.OFF) return@Section
        Text(
            if (r.geoCountries.isEmpty()) tr("s13126b3c70") else r.geoCountries.sorted().joinToString(", ") { countryName(it) },
            color = if (r.geoCountries.isEmpty()) Danger else Accent, fontSize = 13.sp,
        )
        Text(t("sab8da01971", "По доменам (geosite), кроме IP: {0}; для остальных стран — только IP-адреса.", withDomains.sorted().joinToString(", ") { countryName(it) }),
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        var query by remember { mutableStateOf("") }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("seb9e0f25bf")) })
        val q = query.trim()
        val shown = if (q.isEmpty()) all.filter { it.first in r.geoCountries }
        else all.filter { (code, name) -> name.contains(q, true) || code.equals(q, true) }.sortedBy { it.second }.take(30)
        shown.forEach { (code, name) ->
            Row(Modifier.fillMaxWidth().clickable { c.toggleGeoCountry(code) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(code in r.geoCountries, { c.toggleGeoCountry(code) })
                Text(name, Modifier.weight(1f), fontSize = 13.sp)
                Text(code.uppercase() + if (code in withDomains) tr("sc1e61b0b0c") else " · IP", fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (q.isNotEmpty() && shown.isEmpty()) Text(tr("sdef2045842"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ProfilesSection(c: AppController, ui: UiState) {
    var naming by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<String?>(null) }
    Section(tr("sa4b7d533a2")) {
        Text(tr("s83a2be4e85"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ui.data.profiles.isEmpty()) Text(tr("s258b5cb094"), fontSize = 13.sp)
        ui.data.profiles.forEach { p ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                TextButton(onClick = { c.applyProfile(p.name) }) { Text(tr("s768af67762")) }
                TextButton(onClick = { toDelete = p.name }) { Text(tr("s86ea33aef5"), color = Danger) }
            }
        }
        OutlinedButton(onClick = { naming = true }) { Text(tr("s56992a26ce")) }
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(tr("s7c5815637f")) },
            text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text(tr("s1a5444c140")) }) },
            confirmButton = { TextButton(onClick = { c.saveProfile(name); naming = false }, enabled = name.isNotBlank()) { Text(tr("s4864057d62")) } },
            dismissButton = { TextButton(onClick = { naming = false }) { Text(tr("s0ec753be8d")) } },
        )
    }
    toDelete?.let { n ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(t("s18ce7a9131", "Удалить профиль «{0}»?", n)) },
            confirmButton = { TextButton(onClick = { c.deleteProfile(n); toDelete = null }) { Text(tr("s86ea33aef5"), color = Danger) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(tr("s0ec753be8d")) } },
        )
    }
}
