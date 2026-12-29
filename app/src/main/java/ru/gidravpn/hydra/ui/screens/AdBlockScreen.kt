package ru.gidravpn.hydra.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.R
import ru.gidravpn.hydra.data.model.AdBlockMode
import ru.gidravpn.hydra.data.model.AdBlockStatus
import ru.gidravpn.hydra.data.model.AdGuardDnsFilter
import ru.gidravpn.hydra.ui.MainViewModel
import ru.gidravpn.hydra.ui.components.Card
import ru.gidravpn.hydra.ui.components.clickableNoRipple
import ru.gidravpn.hydra.ui.theme.AccentCyan
import ru.gidravpn.hydra.ui.theme.Border
import ru.gidravpn.hydra.ui.theme.Danger
import ru.gidravpn.hydra.ui.theme.TextMuted
import ru.gidravpn.hydra.ui.theme.TextPrimary
import ru.gidravpn.hydra.ui.theme.TextSecondary

/** Что делает кнопка «Подключить» на экране блокировки. */
internal enum class AdBlockConnectAction { CONNECT, GO_SERVERS, NONE }

/**
 * Кнопка показывается только в состоянии «включено, туннеля нет». С выбранным сервером — обычное подключение
 * (оно поднимется уже с правилами). Без сервера — ведём на список серверов, как главная страница: раньше кнопка
 * звала `toggle()`, тот без сервера лишь писал в журнал «сервер не выбран», и нажатие выглядело неработающим
 * (аудит Android 0.8.7).
 */
internal fun adBlockConnectAction(status: AdBlockStatus, server: ru.gidravpn.hydra.data.model.ServerProfile?): AdBlockConnectAction =
    if (status != AdBlockStatus.NOT_CONNECTED) AdBlockConnectAction.NONE
    else if (server != null) AdBlockConnectAction.CONNECT
    else AdBlockConnectAction.GO_SERVERS

/**
 * «Блокировка рекламы» (0.8.7): экран включения блокировки рекламы и трекеров внутри туннеля Hydra.
 * Переключатель сохраняет желание пользователя; строка статуса — только правду о работающем туннеле
 * ([MainViewModel.adBlockStatus]): «работает» показывается, лишь когда правило есть в его конфиге.
 */
@Composable
internal fun AdBlockContent(vm: MainViewModel, onGoServers: () -> Unit = {}) {
    val enabled by vm.dnsAdblock.collectAsState()
    val mode by vm.adblockMode.collectAsState()
    val status by vm.adBlockStatus.collectAsState()
    val server by vm.selectedServer.collectAsState()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.dns_adguard_title), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)

        Card(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickableNoRipple { vm.setDnsAdblock(!enabled) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.dns_adguard_switch), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    Text(stringResource(R.string.dns_adguard_switch_sub), color = TextMuted, fontSize = 11.sp)
                }
                Switch(checked = enabled, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = AccentCyan))
            }
        }

        // Режим (0.8.7): rule_set в sing-box (как раньше) или «Полный фильтр (dnsproxy)» — сайдкар, который
        // работает и на движках без sing-box (PPP). Выбор — только при включённой блокировке.
        if (enabled) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.dns_adguard_mode_title), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                    ModeRow(
                        title = stringResource(R.string.dns_adguard_mode_ruleset),
                        sub = stringResource(R.string.dns_adguard_mode_ruleset_sub),
                        selected = mode == AdBlockMode.RULE_SET, enabled = true,
                    ) { vm.setAdblockMode(AdBlockMode.RULE_SET) }
                    val binary = ru.gidravpn.hydra.vpn.dns.DnsProxyAvailability.BINARY
                    ModeRow(
                        title = stringResource(R.string.dns_adguard_mode_dnsproxy),
                        sub = stringResource(if (binary) R.string.dns_adguard_mode_dnsproxy_sub else R.string.dns_adguard_mode_dnsproxy_nobuild),
                        selected = mode == AdBlockMode.DNSPROXY, enabled = binary,
                    ) { vm.setAdblockMode(AdBlockMode.DNSPROXY) }
                }
            }
        }

        val dnsProxy = mode == AdBlockMode.DNSPROXY
        val statusRes = when (status) {
            AdBlockStatus.OFF -> R.string.dns_adguard_status_off
            AdBlockStatus.UNSUPPORTED_BUILD ->
                if (dnsProxy) R.string.dns_adguard_mode_dnsproxy_nobuild else R.string.dns_adguard_status_build
            AdBlockStatus.UNSUPPORTED_ENGINE ->
                if (dnsProxy) R.string.dns_adguard_status_engine_dnsproxy else R.string.dns_adguard_status_engine
            AdBlockStatus.NOT_CONNECTED -> R.string.dns_adguard_status_idle
            AdBlockStatus.PENDING -> R.string.dns_adguard_status_pending
            AdBlockStatus.ACTIVE -> if (dnsProxy) R.string.dns_adguard_status_active_dnsproxy else R.string.dns_adguard_status_active
            AdBlockStatus.FAILED -> R.string.dns_adguard_status_failed
        }
        val statusColor = when (status) {
            AdBlockStatus.ACTIVE -> AccentCyan
            AdBlockStatus.OFF -> TextSecondary
            AdBlockStatus.UNSUPPORTED_BUILD, AdBlockStatus.UNSUPPORTED_ENGINE, AdBlockStatus.FAILED -> Danger
            else -> TextPrimary
        }
        Text(stringResource(statusRes), color = statusColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)

        // Без туннеля блокировка не действует — предлагаем обычное подключение (оно уже будет с правилами).
        // Без выбранного сервера подключаться нечем — ведём на список серверов (как главная страница).
        when (adBlockConnectAction(status, server)) {
            AdBlockConnectAction.CONNECT -> Button(
                onClick = { vm.toggle() },
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
            ) { Text(stringResource(R.string.dns_adguard_connect), color = androidx.compose.ui.graphics.Color.Black) }
            AdBlockConnectAction.GO_SERVERS -> Button(
                onClick = onGoServers,
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
            ) { Text(stringResource(R.string.main_no_server), color = androidx.compose.ui.graphics.Color.Black) }
            AdBlockConnectAction.NONE -> Unit
        }

        Text(
            stringResource(
                R.string.dns_adguard_what, AdGuardDnsFilter.VERSION, AdGuardDnsFilter.LAST_MODIFIED, AdGuardDnsFilter.DOMAIN_COUNT,
            ),
            color = TextMuted, fontSize = 12.sp
        )
        Text(stringResource(R.string.dns_adguard_tunnel_note), color = TextMuted, fontSize = 12.sp)
        Text(stringResource(R.string.dns_adguard_split_note), color = TextMuted, fontSize = 12.sp)
        Text(stringResource(R.string.dns_adguard_presets_note), color = TextMuted, fontSize = 12.sp)
    }
}

/** Строка выбора режима: маркер-кружок, название и пояснение; [enabled] = false — серым, без нажатия. */
@Composable
private fun ModeRow(title: String, sub: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val tint = if (enabled) TextPrimary else TextMuted
    Row(
        Modifier.fillMaxWidth().then(if (enabled) Modifier.clickableNoRipple(onClick) else Modifier).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier.width(18.dp).height(18.dp).clip(RoundedCornerShape(9.dp))
                .border(2.dp, if (selected) AccentCyan else Border, RoundedCornerShape(9.dp))
                .background(if (selected) AccentCyan else androidx.compose.ui.graphics.Color.Transparent)
        )
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = tint)
            Text(sub, color = TextMuted, fontSize = 11.sp)
        }
    }
}
