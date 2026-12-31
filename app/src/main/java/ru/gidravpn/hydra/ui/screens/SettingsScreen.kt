package ru.gidravpn.hydra.ui.screens

import ru.gidravpn.hydra.data.model.descriptionRes
import ru.gidravpn.hydra.data.model.hintRes
import ru.gidravpn.hydra.data.model.labelRes

import ru.gidravpn.hydra.ui.launchSafe
import ru.gidravpn.hydra.ui.launchScan
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import ru.gidravpn.hydra.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.ui.LauncherIconChoice
import ru.gidravpn.hydra.ui.MainViewModel
import ru.gidravpn.hydra.ui.components.Card
import ru.gidravpn.hydra.ui.components.Label
import ru.gidravpn.hydra.ui.components.clickableNoRipple
import ru.gidravpn.hydra.ui.theme.*
import ru.gidravpn.hydra.vpn.HydraQsTileService
import ru.gidravpn.hydra.vpn.HotspotRuntime
import ru.gidravpn.hydra.data.model.HotspotSettings

/** Подэкраны Настроек — Split и Логи переехали сюда из верхнего уровня навигации. */
private enum class SettingsSection { HUB, TUNNEL, SECURITY, ROUTES, ROUTING, GEO, HOTSPOT, LOGS, THEME, LANGUAGE, BACKUP, ABOUT, ADBLOCK }

@Composable
fun SettingsScreen(
    vm: MainViewModel,
    openLogs: Boolean = false,
    onOpenLogsHandled: () -> Unit = {},
    onGoServers: () -> Unit = {},
) {
    var section by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SettingsSection.HUB) }

    // 0.8.7: «Весь журнал →» из консоли ZOLA-OS на Главной открывает раздел «Логи» напрямую.
    androidx.compose.runtime.LaunchedEffect(openLogs) {
        if (openLogs) { section = SettingsSection.LOGS; onOpenLogsHandled() }
    }

    // Системная «Назад» (и кнопка Back пульта TV) из подэкрана возвращает в хаб, а не
    // закрывает приложение (Фаза 8).
    androidx.activity.compose.BackHandler(enabled = section != SettingsSection.HUB) { section = SettingsSection.HUB }


    when (section) {
        SettingsSection.HUB -> SettingsHub(onSelect = { section = it })
        SettingsSection.TUNNEL -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { TunnelInfoContent(vm) }
        SettingsSection.SECURITY -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { SecurityContent(vm) }
        SettingsSection.ROUTING -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { RoutingContent(vm) { section = SettingsSection.ADBLOCK } }
        SettingsSection.ROUTES -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { RoutingHubScreen(vm) }
        SettingsSection.GEO -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { GeoScreen(vm) }
        SettingsSection.HOTSPOT -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { HotspotContent(vm) }
        SettingsSection.LANGUAGE -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { LanguageContent() }
        SettingsSection.LOGS -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { LogsScreen(vm) }
        SettingsSection.THEME -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { ThemeContent(vm) }
        SettingsSection.BACKUP -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { BackupContent(vm) }
        SettingsSection.ABOUT -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { AboutContent(vm) }
        SettingsSection.ADBLOCK -> SettingsSubScreen(onBack = { section = SettingsSection.HUB }) { AdBlockContent(vm, onGoServers) }
    }
}

@Composable
private fun SettingsHub(onSelect: (SettingsSection) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.tab_settings), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)

        HubRow("🌐", stringResource(R.string.set_tunnel), stringResource(R.string.set_tunnel_sub), AccentViolet) { onSelect(SettingsSection.TUNNEL) }
        HubRow("🛡️", stringResource(R.string.set_security), stringResource(R.string.set_security_sub), Danger) { onSelect(SettingsSection.SECURITY) }
        HubRow("🔀", stringResource(R.string.rh_hub_title), stringResource(R.string.rh_hub_sub), AccentCyan) { onSelect(SettingsSection.ROUTES) }
        HubRow("🧭", stringResource(R.string.set_routing), stringResource(R.string.set_routing_sub), AccentIndigo) { onSelect(SettingsSection.ROUTING) }
        HubRow("🚫", stringResource(R.string.dns_adguard_title), stringResource(R.string.dns_adguard_hub_sub), AccentCyan) { onSelect(SettingsSection.ADBLOCK) }
        HubRow("🌍", stringResource(R.string.set_geo), stringResource(R.string.set_geo_sub), AccentIndigo) { onSelect(SettingsSection.GEO) }
        HubRow("📡", stringResource(R.string.hotspot_hub_title), stringResource(R.string.hotspot_hub_subtitle), AccentIndigo) { onSelect(SettingsSection.HOTSPOT) }
        HubRow("📋", stringResource(R.string.set_logs), stringResource(R.string.set_logs_sub), TextSecondary) { onSelect(SettingsSection.LOGS) }
        HubRow("🎨", stringResource(R.string.theme_title), "Zola · Red Skull · Winter Soldier · Material You", AccentCyan) { onSelect(SettingsSection.THEME) }
        HubRow("🌍", stringResource(R.string.set_language), stringResource(R.string.set_language_sub), AccentIndigo) { onSelect(SettingsSection.LANGUAGE) }
        HubRow("💾", stringResource(R.string.set_backup), stringResource(R.string.set_backup_sub), AccentViolet) { onSelect(SettingsSection.BACKUP) }
        HubRow("ℹ️", stringResource(R.string.set_about), stringResource(R.string.set_about_sub), TextSecondary) { onSelect(SettingsSection.ABOUT) }
    }
}

@Composable
private fun HubRow(icon: String, title: String, subtitle: String, accent: Color, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickableNoRipple(onClick)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(icon, fontSize = 20.sp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, color = TextMuted, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.width(8.dp))
            Text("→", color = TextMuted, fontSize = 16.sp)
        }
    }
}

@Composable
private fun SettingsSubScreen(onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.set_back), color = AccentCyan, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickableNoRipple(onBack).padding(8.dp)
            )
        }
        Box(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun TunnelInfoContent(vm: MainViewModel) {
    val t by vm.engineToggles.collectAsState()
    val xrayBuilt = ru.gidravpn.hydra.BuildConfig.XRAY_AVAILABLE
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.set_tunnel), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        Text(stringResource(R.string.eng_intro), color = TextMuted, fontSize = 12.sp)

        EngineCard(stringResource(R.string.eng_singbox), stringResource(R.string.eng_singbox_desc), AccentViolet,
            checked = t.singBox) { vm.setEngineEnabled(ru.gidravpn.hydra.data.model.EngineToggles.Kind.SINGBOX, it) }

        EngineCard(stringResource(R.string.eng_xray), stringResource(if (xrayBuilt) R.string.eng_xray_desc else R.string.xray_toggle_missing),
            AccentIndigo, checked = t.xray && xrayBuilt, enabled = xrayBuilt) { vm.setEngineEnabled(ru.gidravpn.hydra.data.model.EngineToggles.Kind.XRAY, it) }
        if (xrayBuilt && t.xray) {
            Card(Modifier.fillMaxWidth().padding(start = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.eng_prefer_xray), color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.eng_prefer_xray_desc), color = TextMuted, fontSize = 11.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = t.preferXray, onCheckedChange = { vm.setPreferXray(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = AccentCyan))
                }
            }
        }

        EngineCard(stringResource(R.string.eng_awg), stringResource(R.string.eng_awg_desc), Success,
            checked = t.amneziaWg) { vm.setEngineEnabled(ru.gidravpn.hydra.data.model.EngineToggles.Kind.AWG, it) }
        EngineCard(stringResource(R.string.eng_ppp), stringResource(R.string.eng_ppp_desc), AccentCyan,
            checked = t.ppp) { vm.setEngineEnabled(ru.gidravpn.hydra.data.model.EngineToggles.Kind.PPP, it) }
        EngineCard(stringResource(R.string.eng_olcrtc), stringResource(R.string.eng_olcrtc_desc), AccentViolet,
            checked = t.olcRtc, beta = true) { vm.setEngineEnabled(ru.gidravpn.hydra.data.model.EngineToggles.Kind.OLCRTC, it) }
        EngineCard(stringResource(R.string.eng_openflux), stringResource(R.string.eng_openflux_desc), AccentViolet,
            checked = t.openFlux, beta = true) { vm.setEngineEnabled(ru.gidravpn.hydra.data.model.EngineToggles.Kind.OPENFLUX, it) }
        EngineCard(stringResource(R.string.eng_wdtt), stringResource(R.string.eng_wdtt_desc), AccentViolet,
            checked = t.wdtt, beta = true) { vm.setEngineEnabled(ru.gidravpn.hydra.data.model.EngineToggles.Kind.WDTT, it) }
        // Slipstream (0.8.7): карточка только в сборке с клиентом (stub — тумблера нет, ядро выключено).
        if (ru.gidravpn.hydra.BuildConfig.SLIPSTREAM_AVAILABLE) {
            EngineCard(stringResource(R.string.slip_engine), stringResource(R.string.slip_engine_desc), AccentViolet,
                checked = t.slipstream, beta = true) { vm.setEngineEnabled(ru.gidravpn.hydra.data.model.EngineToggles.Kind.SLIPSTREAM, it) }
        }

        InfoGroup("PPTP", Danger) {
            Text(stringResource(R.string.tunnel_pptp), color = TextMuted, fontSize = 12.sp)
        }
    }
}

/** Карточка ядра с тумблером (0.6.22). */
@Composable
private fun EngineCard(
    title: String,
    description: String,
    accent: Color,
    checked: Boolean,
    enabled: Boolean = true,
    beta: Boolean = false,
    onChange: (Boolean) -> Unit,
) {
    Card(Modifier.fillMaxWidth(), borderColor = if (checked) accent.copy(alpha = 0.5f) else Border) {
        Row(
            Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = if (checked) accent else TextSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (beta) {
                        Spacer(Modifier.width(6.dp))
                        ru.gidravpn.hydra.ui.components.BetaBadge()
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(description, color = TextMuted, fontSize = 11.sp, lineHeight = 15.sp)
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = checked, onCheckedChange = null, enabled = enabled,
                colors = SwitchDefaults.colors(checkedTrackColor = accent))
        }
    }
}

@Composable
private fun SecurityContent(vm: MainViewModel) {
    val context = LocalContext.current
    val killSwitch by vm.killSwitch.collectAsState()
    val autoApp by vm.autoConnectOnAppStart.collectAsState()
    val autoBoot by vm.autoConnectOnBoot.collectAsState()
    val autoReconnect by vm.autoReconnect.collectAsState()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.set_security), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)

        SecurityToggleCard(
            title = stringResource(R.string.sec_killswitch_title),
description = stringResource(R.string.sec_killswitch_desc),
            checked = killSwitch,
            onCheckedChange = { vm.setKillSwitch(it) }
        )

        SecurityToggleCard(
            title = stringResource(R.string.sec_reconnect),
            description = stringResource(R.string.sec_reconnect_desc),
            checked = autoReconnect,
            onCheckedChange = { vm.setAutoReconnect(it) }
        )

        val appThrough by vm.appThroughVpn.collectAsState()
        SecurityToggleCard(
            title = stringResource(R.string.sec_app_through),
            description = stringResource(R.string.sec_app_through_desc),
            checked = appThrough,
            onCheckedChange = { vm.setAppThroughVpn(it) }
        )

        SecurityToggleCard(
            title = stringResource(R.string.sec_auto_app),
description = stringResource(R.string.sec_auto_app_desc),
            checked = autoApp,
            onCheckedChange = { vm.setAutoConnectOnAppStart(it) }
        )

        SecurityToggleCard(
            title = stringResource(R.string.sec_auto_boot),
description = stringResource(R.string.sec_auto_boot_desc),
            checked = autoBoot,
            onCheckedChange = { vm.setAutoConnectOnBoot(it) }
        )

        val appLock by vm.appLock.collectAsState()
        val hideSecrets by vm.hideSecrets.collectAsState()
        val lockUnavailable = stringResource(R.string.lock_unavailable)
        SecurityToggleCard(
            title = stringResource(R.string.sec_app_lock),
            description = stringResource(R.string.sec_app_lock_desc),
            checked = appLock == true,
            onCheckedChange = { on ->
                if (on && !ru.gidravpn.hydra.MainActivity.canLock(context)) {
                    android.widget.Toast.makeText(context, lockUnavailable, android.widget.Toast.LENGTH_LONG).show()
                } else vm.setAppLock(on)
            }
        )

        SecurityToggleCard(
            title = stringResource(R.string.sec_hide_secrets),
            description = stringResource(R.string.sec_hide_secrets_desc),
            checked = hideSecrets,
            onCheckedChange = { vm.setHideSecrets(it) }
        )

        InfoGroup(stringResource(R.string.sec_tile_title), AccentCyan) {
            Text(
stringResource(R.string.sec_tile_desc),
                color = TextMuted, fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
            Text(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) stringResource(R.string.sec_tile_add)
                else stringResource(R.string.sec_tile_manual),
                color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickableNoRipple {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val statusBarManager = context.getSystemService(android.app.StatusBarManager::class.java)
                        statusBarManager?.requestAddTileService(
                            android.content.ComponentName(context, HydraQsTileService::class.java),
                            "Hydra VPN",
                            android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_tile_vpn),
                            androidx.core.content.ContextCompat.getMainExecutor(context),
                            {}
                        )
                    }
                    // На Android 12 и ниже requestAddTileService() недоступен — плитка
                    // добавляется вручную: Шторка → карандаш «Редактировать» → найти
                    // «Hydra VPN» в списке и перетащить наверх.
                }
            )
        }

        InfoGroup(stringResource(R.string.sec_always_on_title), TextSecondary) {
            Text(
stringResource(R.string.sec_always_on_desc),
                color = TextMuted, fontSize = 12.sp
            )
            val alwaysOn by vm.alwaysOn.collectAsState()
            alwaysOn?.let { (on, lockdown) ->
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(
                        when {
                            on && lockdown -> R.string.sec_always_on_status_lockdown
                            on -> R.string.sec_always_on_status_on
                            else -> R.string.sec_always_on_status_off
                        }
                    ),
                    color = if (on && lockdown) Success else if (on) AccentCyan else TextSecondary,
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.sec_open_vpn_settings), color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickableNoRipple {
                    runCatching { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
                }
            )
        }
    }
}

@Composable
private fun SecurityToggleCard(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        // Фаза 8 (TalkBack): вся карточка — один переключатель с названием и описанием,
        // а не безымянный Switch рядом с текстом. Заодно тап по тексту тоже переключает.
        Row(
            Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(description, color = TextMuted, fontSize = 11.sp)
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = AccentCyan)
            )
        }
    }
}

@Composable
private fun RoutingContent(vm: MainViewModel, onOpenAdBlock: () -> Unit) {
    val dnsProvider by vm.dnsProvider.collectAsState()
    val dnsCustom by vm.dnsCustomAddress.collectAsState()
    val geoMode by vm.geoRoutingMode.collectAsState()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.set_routing), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)

        RoutingProfilesCard(vm)


        Label(stringResource(R.string.dns_label))
        val botLinked by vm.bot.collectAsState()
        val hydraDnsAvailable = botLinked.linked && ru.gidravpn.hydra.BuildConfig.HYDRA_PRIVATE_DNS.isNotBlank()
        ru.gidravpn.hydra.data.model.DnsProvider.entries
            .filter { it != ru.gidravpn.hydra.data.model.DnsProvider.HYDRA || hydraDnsAvailable }
            .forEach { provider ->
            RoutingOptionCard(
                title = provider.labelRes?.let { stringResource(it) } ?: provider.label,
                subtitle = when {
                    provider.dnsEndpoint != null -> provider.hintRes?.let { stringResource(it) }
                        ?: "${provider.dnsEndpoint?.host} · DoH"
                    provider == ru.gidravpn.hydra.data.model.DnsProvider.CUSTOM ->
                        if (dnsCustom.isNotBlank()) dnsCustom else stringResource(R.string.dns_custom_hint)
                    provider == ru.gidravpn.hydra.data.model.DnsProvider.HYDRA -> stringResource(R.string.dns_hydra_hint)
                    else -> stringResource(R.string.dns_system_hint)
                },
                selected = dnsProvider == provider,
                onClick = { vm.setDnsProvider(provider) }
            )
        }
        // Ссылка на отдельный экран блокировки рекламы (0.8.7).
        run {
            val adblock by vm.dnsAdblock.collectAsState()
            RoutingOptionCard(
                title = stringResource(R.string.dns_adguard_title),
                subtitle = stringResource(if (adblock) R.string.dns_adguard_link_on else R.string.dns_adguard_link_off),
                selected = false,
                onClick = onOpenAdBlock,
            )
        }
        if (dnsProvider == ru.gidravpn.hydra.data.model.DnsProvider.CUSTOM) {
            var text by remember(dnsCustom) { mutableStateOf(dnsCustom) }
            var invalid by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = text, onValueChange = { text = it; invalid = false },
                    label = { Text("https://dns.example/dns-query", color = TextMuted, fontSize = 12.sp) },
                    singleLine = true,
                    isError = invalid,
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary,
                        focusedBorderColor = AccentCyan, unfocusedBorderColor = Border,
                        focusedContainerColor = InputBg, unfocusedContainerColor = InputBg
                    ),
                    modifier = Modifier.weight(1f)
                )
                RoutingSaveButton {
                    if (ru.gidravpn.hydra.data.model.DnsEndpoint.parse(text) != null) vm.setDnsCustomAddress(text)
                    else invalid = true
                }
            }
            Text(
stringResource(if (invalid) R.string.dns_invalid else R.string.dns_supported),
                color = if (invalid) Danger else TextMuted, fontSize = 11.sp
            )
        }
        Text(
stringResource(R.string.apply_next_connect),
            color = TextMuted, fontSize = 11.sp
        )

        Spacer(Modifier.height(8.dp))
        Label(stringResource(R.string.geo_label))
        Text(
stringResource(R.string.geo_desc),
            color = TextMuted, fontSize = 11.sp
        )
        Spacer(Modifier.height(4.dp))
        ru.gidravpn.hydra.data.model.GeoRoutingMode.entries.forEach { mode ->
            RoutingOptionCard(
                title = stringResource(mode.labelRes),
                subtitle = stringResource(mode.descriptionRes),
                selected = geoMode == mode,
                onClick = { vm.setGeoRoutingMode(mode) }
            )
        }
        if (geoMode != ru.gidravpn.hydra.data.model.GeoRoutingMode.OFF) GeoCountryPicker(vm)

        Spacer(Modifier.height(8.dp))
        Label(stringResource(R.string.frag_label))
        Text(
stringResource(R.string.frag_desc),
            color = TextMuted, fontSize = 11.sp
        )
        Spacer(Modifier.height(4.dp))
        val fragment by vm.tlsFragment.collectAsState()
        ru.gidravpn.hydra.data.model.TlsFragmentMode.entries.forEach { mode ->
            RoutingOptionCard(
                title = stringResource(mode.labelRes),
                subtitle = stringResource(mode.descriptionRes),
                selected = fragment == mode,
                onClick = { vm.setTlsFragment(mode) }
            )
        }

        Spacer(Modifier.height(8.dp))
        Label(stringResource(R.string.mtu_label))
        Text(
stringResource(R.string.mtu_desc),
            color = TextMuted, fontSize = 11.sp
        )
        Spacer(Modifier.height(4.dp))
        val mtu by vm.mtu.collectAsState()
        ru.gidravpn.hydra.data.model.MtuPreset.entries.forEach { preset ->
            RoutingOptionCard(
                title = stringResource(preset.labelRes),
                subtitle = if (preset == ru.gidravpn.hydra.data.model.MtuPreset.AUTO) stringResource(R.string.mtu_auto_sub)
                    else stringResource(R.string.mtu_bytes, preset.value),
                selected = mtu == preset,
                onClick = { vm.setMtu(preset) }
            )
        }
        Text(stringResource(R.string.apply_next_connect), color = TextMuted, fontSize = 11.sp)

        Spacer(Modifier.height(8.dp))
        Label("IPv6")
        Text(stringResource(R.string.ipv6_desc), color = TextMuted, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        val ipv6 by vm.ipv6Mode.collectAsState()
        ru.gidravpn.hydra.data.model.Ipv6Mode.entries.forEach { mode ->
            RoutingOptionCard(
                title = stringResource(mode.labelRes),
                subtitle = stringResource(mode.descriptionRes),
                selected = ipv6 == mode,
                onClick = { vm.setIpv6Mode(mode) }
            )
        }
        Text(stringResource(R.string.apply_next_connect), color = TextMuted, fontSize = 11.sp)

        Spacer(Modifier.height(8.dp))
        DnsLeakCard(vm)
    }
}

/**
 * Проверка утечек DNS/IPv6/WebRTC (Фаза 8) — во внешнем браузере. Внутри приложения такая
 * проверка ничего бы не показала: собственный трафик Hydra намеренно идёт мимо туннеля
 * (establishTun → addDisallowedApplication), поэтому любой запрос отсюда «утечёт» по
 * определению. Браузер же ходит через VPN, как и остальные приложения.
 */
@Composable
private fun DnsLeakCard(vm: MainViewModel) {
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    InfoGroup(stringResource(R.string.leak_title), AccentCyan) {
        Text(stringResource(R.string.leak_desc), color = TextMuted, fontSize = 12.sp)
        if (state != ru.gidravpn.hydra.vpn.core.ConnectionState.CONNECTED) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.leak_connect_first), color = Danger, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        listOf("ipleak.net" to "https://ipleak.net/", "browserleaks.com" to "https://browserleaks.com/dns").forEach { (label, url) ->
            Text(
                stringResource(R.string.leak_open, label), color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickableNoRipple {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }.padding(vertical = 4.dp)
            )
        }
    }
}

/** Профили маршрутизации (Фаза 8): сохранить текущие настройки под именем, применить, удалить. */
@Composable
private fun RoutingProfilesCard(vm: MainViewModel) {
    val profiles by vm.routingProfiles.collectAsState()
    var naming by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<String?>(null) }
    InfoGroup(stringResource(R.string.profiles_title), AccentViolet) {
        Text(stringResource(R.string.profiles_desc), color = TextMuted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        if (profiles.isEmpty()) Text(stringResource(R.string.profiles_empty), color = TextSecondary, fontSize = 12.sp)
        profiles.forEach { p ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.profiles_apply), color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickableNoRipple { vm.applyRoutingProfile(p) }.padding(8.dp))
                Text(stringResource(R.string.profiles_delete), color = Danger, fontSize = 12.sp,
                    modifier = Modifier.clickableNoRipple { toDelete = p.name }.padding(8.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.profiles_save_current), color = AccentViolet, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickableNoRipple { naming = true }.padding(vertical = 4.dp))
    }

    if (naming) {
        var name by remember { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { naming = false },
            containerColor = Surface, titleContentColor = TextPrimary, textContentColor = TextSecondary,
            title = { Text(stringResource(R.string.profiles_name_title)) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                    label = { Text(stringResource(R.string.profiles_name_hint)) },
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { vm.saveRoutingProfile(name); naming = false },
                    enabled = name.isNotBlank(),
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { naming = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
    toDelete?.let { n ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { toDelete = null },
            containerColor = Surface, titleContentColor = TextPrimary, textContentColor = TextSecondary,
            title = { Text(stringResource(R.string.profiles_delete_q, n)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { vm.deleteRoutingProfile(n); toDelete = null }) {
                    Text(stringResource(R.string.profiles_delete), color = Danger)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/** Выбранные страны сверху, ниже — поиск по всем ~250 (название по-русски или ISO-код). */
@Composable
private fun GeoCountryPicker(vm: MainViewModel) {
    val selected by vm.geoCountries.collectAsState()
    val all = remember { vm.geoAvailable.map { it to ru.gidravpn.hydra.data.model.countryName(it) } }
    var query by remember { mutableStateOf("") }

    Card(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.geo_countries), color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(
            if (selected.isEmpty()) stringResource(R.string.geo_none_selected)
            else selected.sorted().joinToString(", ") { ru.gidravpn.hydra.data.model.countryName(it) },
            color = if (selected.isEmpty()) Danger else AccentCyan, fontSize = 12.sp
        )
        Spacer(Modifier.height(4.dp))
        Text(
stringResource(R.string.geo_domains_note, vm.geoWithDomains.sorted().joinToString(", ") { ru.gidravpn.hydra.data.model.countryName(it) }),
            color = TextMuted, fontSize = 11.sp
        )
        Spacer(Modifier.height(8.dp))
        androidx.compose.material3.OutlinedTextField(
            value = query, onValueChange = { query = it },
            label = { Text(stringResource(R.string.geo_search), color = TextMuted, fontSize = 12.sp) },
            singleLine = true,
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary,
                focusedBorderColor = AccentCyan, unfocusedBorderColor = Border,
                focusedContainerColor = InputBg, unfocusedContainerColor = InputBg
            ),
            modifier = Modifier.fillMaxWidth()
        )
        val q = query.trim()
        val shown = if (q.isEmpty()) all.filter { it.first in selected }
        else all.filter { (code, name) -> name.contains(q, ignoreCase = true) || code.equals(q, ignoreCase = true) }
            .sortedBy { it.second }.take(30)
        shown.forEach { (code, name) ->
            Row(
                Modifier.fillMaxWidth().clickableNoRipple { vm.toggleGeoCountry(code) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.Checkbox(
                    checked = code in selected, onCheckedChange = { vm.toggleGeoCountry(code) },
                    colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = AccentCyan)
                )
                Text(name, color = TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(
                    code.uppercase() + if (code in vm.geoWithDomains) " · IP+" + stringResource(R.string.geo_domains_short) else " · IP",
                    color = TextMuted, fontSize = 11.sp
                )
            }
        }
        if (q.isNotEmpty() && shown.isEmpty()) Text(stringResource(R.string.geo_not_found), color = TextMuted, fontSize = 12.sp)
    }
}

@Composable
private fun RoutingOptionCard(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickableNoRipple(onClick),
        borderColor = if (selected) AccentCyan else Border
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                if (subtitle.isNotEmpty()) Text(subtitle, color = TextMuted, fontSize = 11.sp)
            }
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Text("✓", color = AccentCyan, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun RoutingSaveButton(onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(12.dp)).background(CardBg)
            .border(1.dp, Border, RoundedCornerShape(12.dp))
            .clickableNoRipple(onClick).padding(horizontal = 16.dp, vertical = 14.dp)
    ) { Text(stringResource(R.string.action_save), color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun ThemeContent(vm: MainViewModel) {
    val current by vm.themeMode.collectAsState()
    val iconChoice by vm.launcherIcon.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.theme_title), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        ru.gidravpn.hydra.ui.theme.ThemeMode.entries.forEach { mode ->
            ThemeOptionCard(mode, selected = mode == current) {
                if (mode.isSupported) vm.setThemeMode(mode)
            }
        }

        Spacer(Modifier.height(8.dp))
        Label(stringResource(R.string.icon_title))
        Text(stringResource(R.string.icon_hint), color = TextMuted, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        LauncherIconChoice.entries.forEach { choice ->
            RoutingOptionCard(
                title = stringResource(
                    when (choice) {
                        LauncherIconChoice.FOLLOW_THEME -> R.string.icon_follow_theme
                        LauncherIconChoice.AMBIENT -> R.string.icon_ambient
                        LauncherIconChoice.STEALTH -> R.string.icon_stealth
                        LauncherIconChoice.OCEAN -> R.string.icon_ocean
                        LauncherIconChoice.AMBER -> R.string.icon_amber
                        LauncherIconChoice.HYDRA_ONE -> R.string.icon_hydra_one
                        LauncherIconChoice.HYDRA_TWO -> R.string.icon_hydra_two
                        LauncherIconChoice.HYDRA_THREE -> R.string.icon_hydra_three
                    }
                ),
                subtitle = "",
                selected = iconChoice == choice,
                onClick = { vm.setLauncherIcon(choice) }
            )
        }
        // 0.8.7: «Hail Hydra» — явный выключатель багрового режима (только в теме Zola). Включается режим
        // пятью касаниями эмблемы; здесь его можно увидеть и выключить. Паранойю без диалога не гасим.
        if (current == ru.gidravpn.hydra.ui.theme.ThemeMode.AMBIENT) {
            Spacer(Modifier.height(16.dp))
            val hail by vm.hailHydra.collectAsState()
            val ks by vm.killSwitch.collectAsState()
            RoutingOptionCard(
                title = stringResource(R.string.zola_hail_setting) + if (hail.crimson) " · " + stringResource(R.string.zola_hail_crimson_on) else "",
                subtitle = stringResource(R.string.zola_hail_setting_desc) +
                    if (hail.crimson && ks) "\nKill Switch: ON" else "",
                selected = hail.crimson,
                onClick = { if (hail.crimson) vm.turnOffHailHydra() },
            )
            if (hail.crimson) {
                Text(stringResource(R.string.zola_hail_hint), color = TextMuted, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun ThemeOptionCard(
    mode: ru.gidravpn.hydra.ui.theme.ThemeMode,
    selected: Boolean,
    onClick: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth().clickableNoRipple(onClick),
        borderColor = if (selected) AccentCyan else Border
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                // Живое превью герба этой темы.
                Image(
                    painter = painterResource(
                        if (mode == ru.gidravpn.hydra.ui.theme.ThemeMode.STEALTH) R.drawable.ic_hydra_stealth
                        else R.drawable.ic_hydra_ambient
                    ),
                    contentDescription = null,
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(11.dp))
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(mode.labelRes), color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(if (mode.isSupported) mode.descriptionRes else R.string.theme_unsupported),
                        color = TextMuted, fontSize = 11.sp
                    )
                }
            }
            if (selected) Text("✓", color = AccentCyan, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Локальные IPv4-адреса устройства (Wi-Fi, точка доступа), без loopback и tun самого VPN. */
private fun localAddresses(): List<Pair<String, String>> = runCatching {
    java.net.NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.name.startsWith("tun") && !it.name.startsWith("hydra") }
        .flatMap { ni ->
            ni.inetAddresses.toList()
                .filterIsInstance<java.net.Inet4Address>()
                .map { ni.name to (it.hostAddress ?: "") }
        }
        .filter { it.second.isNotBlank() }
}.getOrDefault(emptyList())

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HotspotContent(vm: MainViewModel) {
    val context = LocalContext.current
    val hs by vm.hotspot.collectAsState()
    var portText by remember(hs.port) { mutableStateOf(hs.port.toString()) }
    var userText by remember(hs.username) { mutableStateOf(hs.username) }
    var passText by remember(hs.password) { mutableStateOf(hs.password) }
    val hideSecrets by vm.hideSecrets.collectAsState()
    var showPass by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    var addresses by remember { mutableStateOf(localAddresses()) }
    // Listener привязан к 0.0.0.0, но DHCP/Wi-Fi/точка доступа могут сменить адрес уже при открытом экране.
    LaunchedEffect(hs.enabled) {
        if (!hs.enabled) {
            addresses = emptyList()
            return@LaunchedEffect
        }
        while (true) {
            addresses = localAddresses()
            kotlinx.coroutines.delay(3_000)
        }
    }

    val fieldColors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary,
        focusedBorderColor = AccentCyan, unfocusedBorderColor = Border,
        focusedContainerColor = InputBg, unfocusedContainerColor = InputBg
    )

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.hotspot_title), fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold, color = TextPrimary)

        SecurityToggleCard(
            title = stringResource(R.string.hotspot_enable),
            description = stringResource(R.string.hotspot_enable_desc),
            checked = hs.enabled,
            onCheckedChange = { vm.setHotspotEnabled(it) }
        )

        if (hs.enabled) {
            androidx.compose.material3.OutlinedTextField(
                value = portText, onValueChange = { portText = it.filter(Char::isDigit).take(5); invalid = false },
                label = { Text(stringResource(R.string.hotspot_port), color = TextMuted, fontSize = 12.sp) },
                singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
            )
            androidx.compose.material3.OutlinedTextField(
                value = userText, onValueChange = { userText = it; invalid = false },
                label = { Text(stringResource(R.string.hotspot_login), color = TextMuted, fontSize = 12.sp) },
                singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth()
            )
            androidx.compose.material3.OutlinedTextField(
                value = passText, onValueChange = { passText = it; invalid = false },
                label = { Text(stringResource(R.string.hotspot_password), color = TextMuted, fontSize = 12.sp) },
                singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth(),
                // «Скрывать ключи» (Фаза 8): пароль точками, пока не нажать «Показать».
                visualTransformation = if (hideSecrets && !showPass)
                    androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                trailingIcon = if (hideSecrets) { {
                    Text(stringResource(if (showPass) R.string.secret_hide else R.string.secret_show), color = AccentCyan,
                        fontSize = 12.sp, modifier = Modifier.clickableNoRipple { showPass = !showPass }.padding(8.dp))
                } } else null,
            )
            if (invalid) Text(stringResource(R.string.hotspot_invalid), color = Danger, fontSize = 11.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RoutingSaveButton {
                    val port = portText.toIntOrNull()
                    if (port != null && runCatching {
                        HotspotRuntime.validate(HotspotSettings(enabled = true, port = port, username = userText, password = passText))
                    }.isSuccess) {
                        vm.setHotspotPort(port)
                        vm.setHotspotCredentials(userText, passText)
                    } else invalid = true
                }
                Box(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(CardBg)
                        .border(1.dp, Border, RoundedCornerShape(12.dp))
                        .clickableNoRipple { vm.regenerateHotspotPassword() }
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Text(stringResource(R.string.hotspot_regenerate), color = TextPrimary,
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(4.dp))
            Label(stringResource(R.string.hotspot_addresses))
            if (addresses.isEmpty()) {
                Text(stringResource(R.string.hotspot_no_address), color = TextMuted, fontSize = 12.sp)
            } else {
                val copiedMsg = stringResource(R.string.hotspot_copied)
                addresses.forEach { (iface, ip) ->
                    val socks = HotspotRuntime.proxyUrl(hs, ip)
                    Card(Modifier.fillMaxWidth()) {
                        Text("$iface · $ip:${hs.port}", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("SOCKS5 / HTTP", color = TextMuted, fontSize = 11.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.hotspot_copy), color = AccentCyan, fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickableNoRipple {
                                val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                                cm?.setPrimaryClip(android.content.ClipData.newPlainText("proxy", socks))
                                android.widget.Toast.makeText(context, copiedMsg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
            }
        }

        Text(stringResource(R.string.hotspot_apply_note), color = TextMuted, fontSize = 11.sp)
        Text(stringResource(R.string.hotspot_warning), color = Danger, fontSize = 11.sp)
    }
}

@Composable
private fun LanguageContent() {
    val context = LocalContext.current
    var lang by remember { mutableStateOf(ru.gidravpn.hydra.LocaleHelper.current(context)) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.lang_title), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        listOf(
            ru.gidravpn.hydra.LocaleHelper.SYSTEM to stringResource(R.string.lang_system),
            ru.gidravpn.hydra.LocaleHelper.RU to "Русский",
            ru.gidravpn.hydra.LocaleHelper.EN to "English",
            ru.gidravpn.hydra.LocaleHelper.UK to "Українська",
            ru.gidravpn.hydra.LocaleHelper.FA to "فارسی",
            ru.gidravpn.hydra.LocaleHelper.ZH to "简体中文",
        ).forEach { (code, label) ->
            RoutingOptionCard(title = label, subtitle = "", selected = lang == code, onClick = {
                if (lang != code) {
                    lang = code
                    ru.gidravpn.hydra.LocaleHelper.applyToApp(context.applicationContext, code)
                    var c: android.content.Context = context
                    while (c is android.content.ContextWrapper) {
                        if (c is android.app.Activity) { c.recreate(); break }
                        c = c.baseContext
                    }
                }
            })
        }
        Text(stringResource(R.string.lang_hint), color = TextMuted, fontSize = 11.sp)
    }
}

@Composable
private fun BackupContent(vm: MainViewModel) {
    val message by vm.backupMessage.collectAsState()
    val context = LocalContext.current
    // Выбранный файл и раздел экрана переживают пересоздание Activity, пока открыт системный диалог (0.8.5-rc1).
    var confirmImport by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var showExportPassword by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var exportConfirmation by remember { mutableStateOf("") }
    var importPassword by remember { mutableStateOf("") }

    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val password = vm.pendingExportPassword
        vm.pendingExportPassword = null
        if (uri != null) {
            if (password != null) vm.exportBackup(uri, password) else vm.backupExportInterrupted()
        }
    }
    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        importPassword = ""
        vm.dismissBackupMessage()
        confirmImport = uri
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.set_backup), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)

        message?.let {
            Card(Modifier.fillMaxWidth().clickableNoRipple { vm.dismissBackupMessage() }, borderColor = AccentCyan) {
                Text(it, color = TextPrimary, fontSize = 13.sp)
                Text(stringResource(R.string.backup_dismiss), color = TextMuted, fontSize = 10.sp)
            }
        }

        InfoGroup(stringResource(R.string.backup_save_title), AccentCyan) {
            Text(
stringResource(R.string.backup_save_desc),
                color = TextMuted, fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
            BackupActionButton(stringResource(R.string.backup_save_btn), AccentCyan) {
                exportPassword = ""
                exportConfirmation = ""
                showExportPassword = true
            }
        }

        InfoGroup(stringResource(R.string.backup_restore_title), AccentViolet) {
            Text(
stringResource(R.string.backup_restore_desc),
                color = TextMuted, fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
            BackupActionButton(stringResource(R.string.backup_restore_btn), AccentViolet) {
                importLauncher.launchSafe(context, arrayOf("application/json", "text/plain", "application/octet-stream"))
            }
        }

        InfoGroup(stringResource(R.string.backup_reset_title), Danger) {
            Text(
stringResource(R.string.backup_reset_desc),
                color = TextMuted, fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
            BackupActionButton(stringResource(R.string.backup_reset_btn), Danger) { confirmReset = true }
        }
    }

    if (showExportPassword) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showExportPassword = false },
            containerColor = Surface, titleContentColor = TextPrimary, textContentColor = TextSecondary,
            title = { Text(stringResource(R.string.backup_password_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.backup_password_desc), fontSize = 12.sp)
                    BackupPasswordField(exportPassword, { exportPassword = it }, stringResource(R.string.backup_password_hint))
                    BackupPasswordField(exportConfirmation, { exportConfirmation = it }, stringResource(R.string.backup_password_repeat))
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = exportPassword.length >= 8 && exportPassword == exportConfirmation,
                    onClick = {
                        vm.pendingExportPassword = exportPassword
                        showExportPassword = false
                        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                        exportLauncher.launchSafe(context, "hydra-backup-$date.json")
                    },
                ) { Text(stringResource(R.string.backup_password_continue), color = AccentCyan) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showExportPassword = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    confirmImport?.let { uri ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmImport = null },
            containerColor = Surface, titleContentColor = TextPrimary, textContentColor = TextSecondary,
            title = { Text(stringResource(R.string.backup_restore_q)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.backup_restore_q_desc), fontSize = 12.sp)
                    BackupPasswordField(importPassword, { importPassword = it }, stringResource(R.string.backup_import_password_hint))
                    // Неверный пароль или повреждённая копия: причина видна здесь, файл не нужно выбирать заново.
                    message?.let { Text(it, color = Danger, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    vm.importBackup(uri, importPassword.ifEmpty { null }) { restored -> if (restored) confirmImport = null }
                }) {
                    Text(stringResource(R.string.backup_replace), color = Danger)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmImport = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
    if (confirmReset) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = Surface, titleContentColor = TextPrimary, textContentColor = TextSecondary,
            title = { Text(stringResource(R.string.backup_reset_q)) },
            text = { Text(stringResource(R.string.backup_reset_q_desc)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { vm.resetSettings(); confirmReset = false }) {
                    Text(stringResource(R.string.backup_reset_confirm), color = Danger)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun BackupPasswordField(value: String, onValueChange: (String) -> Unit, label: String) {
    androidx.compose.material3.OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(label) },
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
    )
}

@Composable
private fun BackupActionButton(text: String, color: Color, onClick: () -> Unit) {
    Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clickableNoRipple(onClick).heightIn(min = 40.dp).wrapContentHeight(Alignment.CenterVertically))
}

@Composable
private fun AboutContent(vm: MainViewModel) {
    val context = LocalContext.current
    val update by vm.update.collectAsState()
    val autoCheck by vm.updateCheckEnabled.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.set_about), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        InfoGroup("Hydra", TextSecondary) {
            Text(stringResource(R.string.about_text, ru.gidravpn.hydra.BuildConfig.VERSION_NAME),
                color = TextMuted, fontSize = 12.sp)
        }

        InfoGroup(stringResource(R.string.upd_title), AccentCyan) {
            Text(stringResource(R.string.upd_desc), color = TextMuted, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            when (val u = update) {
                is MainViewModel.UpdateUi.Checking ->
                    Text(stringResource(R.string.upd_checking), color = TextSecondary, fontSize = 13.sp)
                is MainViewModel.UpdateUi.UpToDate ->
                    Text(stringResource(R.string.upd_latest), color = Success, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                is MainViewModel.UpdateUi.Failed ->
                    Text(stringResource(R.string.upd_failed, u.reason), color = Danger, fontSize = 13.sp)
                is MainViewModel.UpdateUi.Available -> {
                    Text(stringResource(R.string.upd_available, u.release.version), color = AccentCyan,
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    val progress by vm.updateProgress.collectAsState()
                    if (u.release.apk != null) {
                        Text(
                            progress?.let { stringResource(R.string.upd_downloading, (it * 100).toInt()) } ?: stringResource(R.string.upd_install),
                            color = AccentCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickableNoRipple { if (progress == null) vm.installUpdate(u.release) }.padding(vertical = 6.dp)
                        )
                    }
                    Text(
                        stringResource(R.string.upd_open), color = AccentCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickableNoRipple {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u.release.pageUrl))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }.padding(vertical = 6.dp)
                    )
                }
                MainViewModel.UpdateUi.Idle -> {}
            }
            Text(
                stringResource(R.string.upd_check_now), color = AccentCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickableNoRipple { vm.checkForUpdates(manual = true) }.padding(vertical = 6.dp)
            )
        }
        SecurityToggleCard(
            title = stringResource(R.string.upd_auto),
            description = stringResource(R.string.upd_auto_desc),
            checked = autoCheck,
            onCheckedChange = { vm.setUpdateCheck(it) }
        )
        // Бета-тестирование (0.8.0): выключено — только выпуски; включено — уровень «релиз-кандидаты» (rcX) или «разработчик» (+ -a, -b)
        val channel by vm.updateChannel.collectAsState()
        SecurityToggleCard(
            title = stringResource(R.string.upd_beta),
            description = stringResource(R.string.upd_beta_desc),
            checked = channel != ru.gidravpn.hydra.update.UpdateChannel.STABLE,
            onCheckedChange = { on -> vm.setUpdateChannel(if (on) ru.gidravpn.hydra.update.UpdateChannel.RC else ru.gidravpn.hydra.update.UpdateChannel.STABLE) }
        )
        if (channel != ru.gidravpn.hydra.update.UpdateChannel.STABLE) Card(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.upd_beta_level), color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            listOf(
                Triple(ru.gidravpn.hydra.update.UpdateChannel.RC, R.string.upd_level_rc, R.string.upd_level_rc_desc),
                Triple(ru.gidravpn.hydra.update.UpdateChannel.DEV, R.string.upd_level_dev, R.string.upd_level_dev_desc),
            ).forEach { (c, t, d) ->
                Row(Modifier.fillMaxWidth().clickableNoRipple { vm.setUpdateChannel(c) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.RadioButton(selected = channel == c, onClick = { vm.setUpdateChannel(c) })
                    Column {
                        Text(stringResource(t), color = TextPrimary, fontSize = 13.sp)
                        Text(stringResource(d), color = TextMuted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoGroup(title: String, accent: Color, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Text(title, color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 12.dp))
        content()
    }
}
