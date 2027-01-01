package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.data.model.DnsEndpoint
import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.model.HotspotSettings
import ru.gidravpn.hydra.data.model.MtuPreset
import ru.gidravpn.hydra.data.model.TlsFragmentMode
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.AppIcon
import ru.gidravpn.hydra.desktop.AppTheme
import ru.gidravpn.hydra.desktop.i18n.AppLang
import ru.gidravpn.hydra.desktop.ConnectionMode
import ru.gidravpn.hydra.desktop.Os
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.displayLanShare
import ru.gidravpn.hydra.desktop.displayProxyEndpoint
import ru.gidravpn.hydra.desktop.core.Autostart
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

@Composable
internal fun SettingsScreen(c: AppController, ui: UiState) {
    val s = ui.data.settings
    val r = s.routing
    ScrollLazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Header(tr("settings.title")) {} }
        if (ui.active || ui.blocked) item { Text(tr("settings.mode.apply"), color = Warn, fontSize = 13.sp) }

        item {
            Section(tr("settings.appearance")) {
                Text(tr("settings.language"), fontSize = 13.sp)
                ChipRow {
                    AppLang.entries.forEach { lang ->
                        FilterChip(selected = s.language == lang, onClick = { c.updateSettings { it.copy(language = lang) } },
                            label = { Text(lang.label) })
                    }
                }
                Text(tr("settings.language.hint"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("settings.theme"), fontSize = 13.sp)
                ChipRow {
                    AppTheme.entries.forEach { t ->
                        FilterChip(selected = s.theme == t, onClick = { c.updateSettings { it.copy(theme = t) } },
                            label = { Text(t.title) })
                    }
                }
                Text(s.theme.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("sb797602904"), fontSize = 13.sp)
                // 0.7.14: настоящие миниатюры вместо подписей — видно, что выбираешь.
                ChipRow {
                    AppIcon.entries.filter { it != AppIcon.FOLLOW_THEME && it.match(s.theme) }.forEach { i ->
                        val on = s.appIcon == i
                        androidx.compose.foundation.layout.Column(
                            Modifier.clickable { c.updateSettings { it.copy(appIcon = i) } }.padding(4.dp),
                            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                        ) {
                            androidx.compose.foundation.Image(
                                androidx.compose.ui.res.painterResource(i.resource(s.theme).removePrefix("/")), i.title,
                                Modifier.size(64.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                                    .border(2.dp, if (on) Accent else androidx.compose.ui.graphics.Color.Transparent, androidx.compose.foundation.shape.RoundedCornerShape(14.dp)),
                            )
                            Text(i.title.substringBefore(" ("), fontSize = 11.sp, color = if (on) Accent else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    FilterChip(selected = s.appIcon == AppIcon.FOLLOW_THEME, onClick = { c.updateSettings { it.copy(appIcon = AppIcon.FOLLOW_THEME) } },
                        label = { Text(AppIcon.FOLLOW_THEME.title) })
                }
                Text(tr("se4f4656bfb"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }


        item {
            Section(tr("s4e38b3e4d6")) {
                ModeOption(s.mode == ConnectionMode.PROXY, tr("sa6af23db75"),
                    t("s424ab912b5", "HTTP/SOCKS5 на {0}. Права администратора не нужны. Работает для браузеров и программ, ", displayProxyEndpoint(ui)) +
                        tr("s5ac0c064ef")) { c.setConnectionMode(ConnectionMode.PROXY) }
                ModeOption(s.mode == ConnectionMode.TUN, tr("s946ad7aeb2"),
                    when (Platform.os) {
                        Os.WINDOWS -> tr("s70ad894314")
                        Os.LINUX -> tr("sc85871ea24")
                        Os.MACOS -> tr("sb5925cac6d")
                    }) { c.setConnectionMode(ConnectionMode.TUN) }
            }
        }

        item { EnginesSection(c, ui) }

        item {
            Section(tr("sd4fab13964")) {
                ToggleRow("Kill switch", s.killSwitch,
                    tr("s2ad0353c28") +
                        tr("s2b3945e7f1")) {
                    v -> c.updateSettings { it.copy(killSwitch = v) }
                }
                ToggleRow(tr("s64133ce16e"), s.autoReconnect,
                    tr("s26b839d67a")) {
                    v -> c.updateSettings { it.copy(autoReconnect = v) }
                }
                ToggleRow(tr("s2ab1f16f26"), s.appThroughVpn,
                    tr("s396874c205") +
                        tr("sbc5e2467d4")) {
                    v -> c.updateSettings { it.copy(appThroughVpn = v) }
                }
                ToggleRow(tr("s61b20696ac"), s.keyboardControl,
                    tr("s2b77c9d5fc") +
                        tr("s91a16c9b47")) {
                    v -> c.updateSettings { it.copy(keyboardControl = v) }
                }
                ToggleRow(t("s1ddac926cf", "Подключаться при запуске {0}", Platform.appName), s.autoConnect, tr("s383ec4c163")) {
                    v -> c.updateSettings { it.copy(autoConnect = v) }
                }
                ToggleRow(t("sc51b0b39bd", "Запускать {0} при входе в систему", Platform.appName), s.launchAtLogin,
                    if (Autostart.available) t("sdeee1aab27", "{0} стартует свёрнутой в трей; вместе с предыдущим пунктом — подключение сразу после входа.", Platform.appName)
                    else t("sa5d89bcdb7", "Доступно в установленной {0} (не в режиме разработки).", Platform.appName), enabled = Autostart.available) { v -> c.setLaunchAtLogin(v) }
            }
        }

        item {
            Section(tr("s2a1fdbf518")) {
                var port by remember(s.proxyPort) { mutableStateOf(s.proxyPort.toString()) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(port, { v ->
                        port = v.filter(Char::isDigit).take(5)
                        port.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { p -> c.updateSettings { it.copy(proxyPort = p) } }
                    }, Modifier.width(140.dp), singleLine = true, label = { Text(tr("s84543ec4ee")) },
                        isError = port.toIntOrNull()?.let { it !in 1024..65535 } ?: true)
                    Switch(s.setSystemProxy, { v -> c.updateSettings { it.copy(setSystemProxy = v) } })
                    Text(tr("s1316234e0b"))
                }
            }
        }

        if (c.elevationAvailable) item {
            Section(tr("s41f20eb8e6")) {
                Text(if (c.isElevated) tr("s6cf12f825a") else tr("s89e8a06475"))
                Text(tr("s036a43069e") +
                    tr("s56628b1b85"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { c.relaunchElevated() }, enabled = !c.isElevated) { Text(tr("se51601547c")) }
            }
        }

        item { LanSection(c, ui) }

        item { BotAccountSection(c, ui) }

        item {
            Section("DNS") {
                var dns by remember(r.dns) { mutableStateOf(r.dns) }
                var invalid by remember { mutableStateOf(false) }
                ChipRow {
                    (listOf("1.1.1.1" to "Cloudflare", "8.8.8.8" to "Google", "9.9.9.9" to "Quad9",
                        // AdGuard DNS (0.8.7): пресеты по DoH-имени из официальной документации; запросы уходят стороннему сервису.
                        ru.gidravpn.hydra.data.model.DnsProvider.ADGUARD.endpoint!! to "AdGuard",
                        ru.gidravpn.hydra.data.model.DnsProvider.ADGUARD_FAMILY.endpoint!! to "AdGuard Family",
                        ru.gidravpn.hydra.data.model.DnsProvider.ADGUARD_UNFILTERED.endpoint!! to "AdGuard Non-filtering",
                        "system" to tr("seca17171d2")) +
                        // Приватный DNS проекта — только вошедшим через бота (адрес с токеном в настройки не пишется).
                        if (c.hydraDnsAvailable) listOf(ru.gidravpn.hydra.desktop.HYDRA_DNS to tr("s532eb4d9cb")) else emptyList())
                        .forEach { (v, label) ->
                            FilterChip(selected = r.dns == v, onClick = { dns = v; invalid = false; c.setDns(v) }, label = { Text(label) })
                        }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(dns, { v -> dns = v; invalid = false }, Modifier.weight(1f), singleLine = true, isError = invalid,
                        label = { Text(tr("s7c453a82ea")) })
                    OutlinedButton(onClick = { invalid = !c.setDns(dns) }, enabled = dns.trim() != r.dns) { Text(tr("s4864057d62")) }
                }
                if (invalid) Text(tr("s12f2a3b753"), color = Danger, fontSize = 12.sp)
                if (DnsEndpoint.parse(r.dns)?.type == DnsEndpoint.TYPE_TLS) {
                    Text(tr("s6aa0c88af5"),
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        item {
            // Блокировка рекламы (0.8.7): правила AdGuard DNS Filter внутри конфига sing-box. Статус — по факту
            // запущенного соединения (ui.adBlockActive), а не по переключателю.
            Section(tr("s7f2be1ba3d")) {
                ToggleRow(tr("s0049e95adc"), r.dnsAdblock, tr("s133fa09420")) { v -> c.setDnsAdblock(v) }
                val singBoxEngine = ui.engine in setOf(ru.gidravpn.hydra.data.model.EngineToggles.Kind.SINGBOX, ru.gidravpn.hydra.data.model.EngineToggles.Kind.XRAY)
                val listOk = ru.gidravpn.hydra.desktop.core.DesktopConfig.adBlockDomains() != null
                val (text, warn) = when {
                    !r.dnsAdblock -> tr("sd934aed196") to false
                    !listOk -> tr("s91fc5abcc5") to true
                    !ui.active -> tr("sf49759bc8e") to false
                    ui.engine != null && !singBoxEngine -> tr("s14d0cf3c5e") to true
                    !ui.adBlockActive -> tr("s5763ad26ff") to false
                    else -> tr("s47acb8ae90") to false
                }
                Text(text, fontSize = 13.sp, color = if (warn) Danger else MaterialTheme.colorScheme.primary)
                Text(t("s5dd9dd89e2", "Что блокируется: домены рекламы и трекеров из AdGuard DNS Filter {0} ", ru.gidravpn.hydra.data.model.AdGuardDnsFilter.VERSION) +
                    t("s2212877172", "({0}), {1} доменов. ", ru.gidravpn.hydra.data.model.AdGuardDnsFilter.LAST_MODIFIED, ru.gidravpn.hydra.data.model.AdGuardDnsFilter.DOMAIN_COUNT) +
                    tr("sbebbc4b17b"),
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("s72abf06cbf") +
                    tr("sfd29fb9020"),
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        item {
            Section(tr("s19d3437fad")) {
                Text(tr("s97bb65f808"), fontSize = 13.sp)
                ChipRow {
                    listOf(TlsFragmentMode.OFF to tr("sd934aed196"), TlsFragmentMode.RECORD to tr("s45ca4cb417"), TlsFragmentMode.TCP to tr("s76464d15b8"))
                        .forEach { (m, label) -> FilterChip(selected = r.tlsFragment == m, onClick = { c.updateRouting { it.copy(tlsFragment = m) } }, label = { Text(label) }) }
                }
                Text(tr("s84a0469579"), fontSize = 13.sp)
                ChipRow {
                    MtuPreset.entries.forEach { m ->
                        FilterChip(selected = r.mtu == m, onClick = { c.updateRouting { it.copy(mtu = m) } },
                            label = { Text(if (m == MtuPreset.AUTO) tr("s16171136df") else "${m.value}") })
                    }
                }
                ToggleRow(tr("se2998ba3f3"), r.ipv6,
                    tr("sc0913b8b5f") +
                        tr("s3a1101f462")) { v -> c.updateRouting { it.copy(ipv6 = v) } }
            }
        }

        item {
            Section(tr("sf1f7f75e1d")) {
                Text(tr("s0074e85b76"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipRow {
                    OutlinedButton(onClick = { openUrl("https://ipleak.net/") }) { Text("ipleak.net") }
                    OutlinedButton(onClick = { openUrl("https://browserleaks.com/dns") }) { Text("browserleaks.com") }
                }
            }
        }

        item { BackupSection(c, ui) }

        item {
            Section(tr("s3da0b9ef71")) {
                Text("${Platform.appName} ${Platform.version} · sing-box hiddify-9b9a3c2 · Xray-core 26.12.31 · ${System.getProperty("os.name")} ${System.getProperty("os.arch")}", fontSize = 13.sp)
                Text(t("sc0ec7ea586", "Данные: {0}", Platform.dataDir.absolutePath), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("s010878ca70") +
                    tr("sae3a27f456"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ToggleRow(tr("s931b5fbfab"), s.checkUpdates, tr("s7f5690cc44")) {
                    v -> c.updateSettings { it.copy(checkUpdates = v) }
                }
                val ch = ru.gidravpn.hydra.update.UpdateChannel.fromId(s.updateChannel)
                ToggleRow(tr("s6ffcb57fc7"), ch != ru.gidravpn.hydra.update.UpdateChannel.STABLE,
                    tr("sb63882a496")) { v ->
                    c.updateSettings { it.copy(updateChannel = if (v) "rc" else "stable") }; c.checkForUpdates(manual = true)
                }
                if (ch != ru.gidravpn.hydra.update.UpdateChannel.STABLE) ChipRow {
                    Text(tr("sb6dd22ce26"), fontSize = 13.sp)
                    FilterChip(selected = ch == ru.gidravpn.hydra.update.UpdateChannel.RC, onClick = { c.updateSettings { it.copy(updateChannel = "rc") }; c.checkForUpdates(manual = true) },
                        label = { Text(tr("s35fb0a2679")) })
                    FilterChip(selected = ch == ru.gidravpn.hydra.update.UpdateChannel.DEV, onClick = { c.updateSettings { it.copy(updateChannel = "dev") }; c.checkForUpdates(manual = true) },
                        label = { Text(tr("sf262c86452")) })
                }
                ChipRow {
                    OutlinedButton(onClick = { c.checkForUpdates(manual = true) }) { Text(tr("sfd309d8706")) }
                    ui.update?.let { u -> UpdateBanner(c, ui, u) }
                }
                // «Щелчок» (0.8.6-a2): удаление ${Platform.appName} прямо из приложения.
                var snapAsk by remember { mutableStateOf(false) }
                val snapSummary = remember { runCatching { ru.gidravpn.hydra.desktop.core.Uninstall.plan().summary }.getOrNull() }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { snapAsk = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger),
                ) { Text(t("sd64a1c09bb", "Удалить {0}", Platform.appName)) }
                if (snapAsk) SnapConfirmDialog(
                    summary = snapSummary,
                    onConfirm = { purge -> snapAsk = false; c.snapHandler?.invoke(purge) },
                    onDismiss = { snapAsk = false },
                )
            }
        }
    }
}

@Composable
private fun EnginesSection(c: AppController, ui: UiState) {
    val s = ui.data.settings
    val xrayBuilt = c.xrayAvailable
    Section(tr("s846ecbb224")) {
        Text(tr("s8a74ad2a3f"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ToggleRow("sing-box", s.singBoxEnabled,
            "VLESS/REALITY, VMess, Trojan, Shadowsocks, Hysteria2, TUIC, WireGuard.") { v -> c.setEngine(EngineToggles.Kind.SINGBOX, v) }
        ToggleRow("Xray-core", s.xrayEnabled && xrayBuilt,
            if (xrayBuilt) tr("s2e02b939aa")
            else tr("sbf9a986a1a"), enabled = xrayBuilt) { v -> c.setEngine(EngineToggles.Kind.XRAY, v) }
        if (xrayBuilt && s.xrayEnabled && s.singBoxEnabled) {
            Row(Modifier.padding(start = 24.dp)) {
                ToggleRow(tr("sbc34a7da75"), s.preferXray,
                    tr("sc9320a6bb0")) {
                    v -> c.updateSettings { it.copy(preferXray = v) }
                }
            }
        }
        // 0.7.4 (BETA): клиенты «подпроцесс → SOCKS5», sing-box — мост к ним (как на Android).
        ToggleRow("olcRTC (BETA)", s.olcRtcEnabled && c.olcRtcAvailable,
            if (c.olcRtcAvailable) tr("sf0c6e94a22")
            else tr("s4551aa3b24"), enabled = c.olcRtcAvailable) { v -> c.setEngine(EngineToggles.Kind.OLCRTC, v) }
        ToggleRow("OpenFlux (BETA)", s.openFluxEnabled && c.openFluxAvailable,
            if (c.openFluxAvailable) tr("sa59c55a9f1")
            else tr("sef3b2df803"), enabled = c.openFluxAvailable) { v -> c.setEngine(EngineToggles.Kind.OPENFLUX, v) }
        ToggleRow("WDTT (BETA)", s.wdttEnabled && c.wdttAvailable,
            if (c.wdttAvailable) tr("s7ef016d7b5")
            else tr("seac99e2731"), enabled = c.wdttAvailable) { v -> c.setEngine(EngineToggles.Kind.WDTT, v) }
        ToggleRow("Slipstream (BETA)", s.slipstreamEnabled && c.slipstreamAvailable,
            if (c.slipstreamAvailable) tr("s4ffd449aea")
            else tr("s400bfeb552"), enabled = c.slipstreamAvailable) { v -> c.setEngine(EngineToggles.Kind.SLIPSTREAM, v) }
        if (!s.singBoxEnabled && !(s.xrayEnabled && xrayBuilt)) Text(tr("se0a46b1a38"), color = Danger, fontSize = 12.sp)
        else if (!s.singBoxEnabled) Text(tr("s5167bb58c7"), color = Warn, fontSize = 12.sp)
    }
}

@Composable
private fun LanSection(c: AppController, ui: UiState) {
    val lan = ui.data.settings.lanShare
    val shownLan = displayLanShare(ui)
    Section(tr("s535acec8f5")) {
        Text(tr("sfb88c2631f") +
            tr("sef0ca05ebb"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ToggleRow(tr("s66be7e0c9a"), lan.enabled, "") { v -> c.setLanShare(v) }
        if (lan.enabled) {
            var port by remember(lan.port) { mutableStateOf(lan.port.toString()) }
            var user by remember(lan.username) { mutableStateOf(lan.username) }
            var pass by remember(lan.password) { mutableStateOf(lan.password) }
            ChipRow {
                OutlinedTextField(port, { v ->
                    port = v.filter(Char::isDigit).take(5)
                    port.toIntOrNull()?.takeIf { it in HotspotSettings.PORT_RANGE }?.let { p -> c.updateLanShare { it.copy(port = p) } }
                }, Modifier.width(110.dp), singleLine = true, label = { Text(tr("s84543ec4ee")) })
                OutlinedTextField(user, { v -> user = v.take(64); if (user.isNotBlank()) c.updateLanShare { it.copy(username = user.trim()) } },
                    Modifier.width(160.dp), singleLine = true, label = { Text(tr("se2d97c93ec")) })
                OutlinedTextField(pass, { v -> pass = v.take(128); c.updateLanShare { it.copy(password = pass) } },
                    Modifier.widthIn(min = 220.dp), singleLine = true, label = { Text(t("s7d953b5c99", "Пароль (от {0} символов)", HotspotSettings.MIN_PASSWORD)) },
                    isError = pass.length < HotspotSettings.MIN_PASSWORD)
                OutlinedButton(onClick = { c.regenerateLanPassword() }) { Text(tr("s5e611d705a")) }
            }
            if (ui.data.settings.mode == ConnectionMode.PROXY && lan.port == ui.data.settings.proxyPort) {
                Text(tr("s525d9f2a5f"), color = Danger, fontSize = 12.sp)
            }
            if (!lan.isUsable) Text(tr("sa28f686ec0"), color = Warn, fontSize = 12.sp)
        }
        val ips = remember { localIps() }
        if (shownLan?.isUsable == true && ips.isNotEmpty()) {
            Text(tr("sdb5c2e0057") + ips.joinToString(tr("s8bad5b26cf")) { "$it:${shownLan.port}" } +
                t("sf2c902f7f8", ", логин «{0}».", shownLan.username), fontSize = 12.sp)
        }
    }
}

@Composable
private fun BackupSection(c: AppController, ui: UiState) {
    var confirmFile by remember { mutableStateOf<File?>(null) }
    Section(tr("s72f931bda2")) {
        Text(tr("s2f1f7c28c7"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChipRow {
            OutlinedButton(onClick = { chooseFile(save = true)?.let { c.exportBackup(it) } }) { Text(tr("sd0842e143b")) }
            OutlinedButton(onClick = { chooseFile(save = false)?.let { confirmFile = it } }, enabled = !ui.active) { Text(tr("sd4ecec4250")) }
        }
    }
    confirmFile?.let { f ->
        AlertDialog(
            onDismissRequest = { confirmFile = null },
            title = { Text(t("s944730984a", "Восстановить из «{0}»?", f.name)) },
            text = { Text(tr("sf740fa4e99")) },
            confirmButton = { TextButton(onClick = { c.importBackup(f); confirmFile = null }) { Text(tr("s29f3b29df0"), color = Danger) } },
            dismissButton = { TextButton(onClick = { confirmFile = null }) { Text(tr("s0ec753be8d")) } },
        )
    }
}

@Composable
private fun ToggleRow(title: String, checked: Boolean, text: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled) { onChange(!checked) }.padding(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            if (text.isNotEmpty()) Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, onChange, enabled = enabled)
    }
}

@Composable
private fun ModeOption(selected: Boolean, title: String, text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(6.dp), verticalAlignment = Alignment.Top) {
        RadioButton(selected, onClick)
        Column(Modifier.padding(top = 10.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun chooseFile(save: Boolean): File? = runCatching {
    val d = FileDialog(null as Frame?, if (save) tr("s123ed53cbd") else tr("sa92df67def"),
        if (save) FileDialog.SAVE else FileDialog.LOAD)
    if (save) d.file = "${if (Platform.pro) "hydra" else "hydra-lite"}-backup.json"
    d.isVisible = true
    val name = d.file ?: return null
    File(d.directory, name)
}.getOrNull()

private fun localIps(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.name.startsWith("hydra") && it.displayName?.startsWith("Hydra") != true }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .filter { it.isSiteLocalAddress }
        .map { it.hostAddress }
        .distinct()
}.getOrDefault(emptyList())
