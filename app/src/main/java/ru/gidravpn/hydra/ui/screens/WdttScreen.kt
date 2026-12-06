package ru.gidravpn.hydra.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.R
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.ui.MainViewModel
import ru.gidravpn.hydra.ui.components.BetaBadge
import ru.gidravpn.hydra.ui.components.Card
import ru.gidravpn.hydra.ui.components.Label
import ru.gidravpn.hydra.ui.components.clickableNoRipple
import ru.gidravpn.hydra.ui.theme.*
import ru.gidravpn.hydra.vpn.core.ConnectionState

/** Строк журнала на вкладке WDTT: клиент пишет много, нужны последние. */
private const val WDTT_LOG_LINES = 40

/**
 * Вкладка «WDTT» (0.8.6): подключение гостем VK Teams, состояние и журнал, сброс гостя, список серверов WDTT.
 * Туннель — тот же, что с Главной ([MainViewModel.wdttToggle]); гостя VK Teams регистрирует сам клиент.
 */
@Composable
fun WdttScreen(vm: MainViewModel) {
    val servers by vm.servers.collectAsState()
    val selectedId by vm.selectedId.collectAsState()
    val state by vm.state.collectAsState()
    val activeServer by vm.activeServer.collectAsState()
    val logs by vm.logs.collectAsState()
    val guestSaved by vm.wdttGuestSaved.collectAsState()
    val importMessage by vm.importMessage.collectAsState()
    val toggles by vm.engineToggles.collectAsState()
    var link by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.refreshWdttGuest() }

    val wdtt = remember(servers) { servers.filter { it.protocol == Protocol.WDTT } }
    val active = state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING || state == ConnectionState.RECONNECTING
    // Пока туннель поднят, отключается он сам; иначе — выбранный сервер WDTT (или единственный).
    val target = if (active) null else wdtt.firstOrNull { it.id == selectedId } ?: wdtt.singleOrNull()
    val tail = remember(logs) { logs.takeLast(WDTT_LOG_LINES) }
    val status = when (state) {
        ConnectionState.CONNECTED -> stringResource(R.string.connected)
        ConnectionState.CONNECTING -> stringResource(R.string.btn_connecting)
        ConnectionState.RECONNECTING -> stringResource(R.string.btn_reconnecting)
        ConnectionState.ERROR -> stringResource(R.string.status_error)
        ConnectionState.DISCONNECTED -> stringResource(R.string.disconnected)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tab_wdtt), fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Spacer(Modifier.width(8.dp))
            BetaBadge()
        }

        // 1. Подключение без профиля (гость VK Teams).
        Card(Modifier.fillMaxWidth()) {
            Label(stringResource(R.string.wdtt_connect_title))
            Text(stringResource(R.string.wdtt_connect_about), color = TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.info_server), color = TextMuted, fontSize = 11.sp)
            Text(target?.name ?: activeServer?.name ?: "—", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            val engineOff = toggles.isDisabled(Protocol.WDTT, ru.gidravpn.hydra.BuildConfig.XRAY_AVAILABLE)
            when {
                engineOff -> Text(stringResource(R.string.wdtt_engine_off), color = AccentViolet, fontSize = 12.sp)
                !active && target == null -> Text(stringResource(R.string.wdtt_no_servers), color = TextMuted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(Brush.horizontalGradient(listOf(AccentCyan, AccentIndigo)))
                    .let { m -> if (active || target != null) m.clickableNoRipple { vm.wdttToggle(target) } else m }
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        state == ConnectionState.CONNECTING -> stringResource(R.string.btn_connecting)
                        state == ConnectionState.RECONNECTING -> stringResource(R.string.btn_reconnecting)
                        active -> stringResource(R.string.btn_disconnect)
                        else -> stringResource(R.string.btn_connect)
                    },
                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = link, onValueChange = { link = it },
                    placeholder = { Text(stringResource(R.string.wdtt_add_hint), color = TextMuted, fontSize = 13.sp, maxLines = 1) },
                    singleLine = true, shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary,
                        focusedBorderColor = AccentCyan, unfocusedBorderColor = Border,
                        focusedContainerColor = InputBg, unfocusedContainerColor = InputBg,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                SmallButton(stringResource(R.string.import_action), AccentCyan, enabled = link.isNotBlank()) {
                    vm.importAuto(listOf(link)); link = ""
                }
            }
            importMessage?.let { msg ->
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(msg, color = TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.dismissImportMessage() }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Close, stringResource(R.string.backup_dismiss), tint = TextMuted, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // 2. Статус и журнал.
        Card(Modifier.fillMaxWidth()) {
            Label(stringResource(R.string.wdtt_status_title))
            Text("${stringResource(R.string.info_status)}: $status", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            if (tail.isEmpty()) {
                Text(stringResource(R.string.wdtt_log_empty), color = TextMuted, fontSize = 12.sp)
            } else {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF020617))
                        .border(1.dp, Border, RoundedCornerShape(12.dp)).padding(12.dp)
                ) {
                    tail.forEach { line ->
                        Text(line, color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 17.sp)
                    }
                }
            }
        }

        // 3. Сброс гостевого аккаунта.
        Card(Modifier.fillMaxWidth()) {
            Label(stringResource(R.string.wdtt_guest_title))
            Text(stringResource(R.string.wdtt_guest_about), color = TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (guestSaved) R.string.wdtt_guest_saved else R.string.wdtt_guest_none),
                    color = if (guestSaved) AccentCyan else TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                SmallButton(stringResource(R.string.wdtt_guest_reset), Danger, enabled = guestSaved && !active) { vm.resetWdttGuest() }
            }
        }

        // 4. Список серверов WDTT.
        Card(Modifier.fillMaxWidth()) {
            Label(stringResource(R.string.wdtt_servers_title))
            if (wdtt.isEmpty()) {
                Text(stringResource(R.string.wdtt_no_servers), color = TextMuted, fontSize = 12.sp)
            }
            wdtt.forEach { s ->
                val selected = s.id == selectedId
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (selected) AccentCyan.copy(alpha = 0.1f) else Color.Transparent)
                        .clickableNoRipple { vm.select(s.id) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (selected) AccentCyan else Color.Transparent)
                        .border(1.dp, if (selected) AccentCyan else TextMuted, androidx.compose.foundation.shape.CircleShape))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        Text(s.address, color = TextMuted, fontSize = 11.sp, maxLines = 1)
                    }
                    SmallButton(stringResource(if (s.pingMs >= 0) R.string.servers_ping_ms else R.string.sub_ping, s.pingMs.coerceAtLeast(0)),
                        TextSecondary) { vm.measurePing(s) }
                }
            }
        }
    }
}

/** Кнопка-«чип» как на экране журнала. */
@Composable
private fun SmallButton(text: String, color: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = if (enabled) 0.12f else 0.05f))
            .border(1.dp, color.copy(alpha = if (enabled) 0.3f else 0.1f), RoundedCornerShape(8.dp))
            .let { m -> if (enabled) m.clickableNoRipple(onClick) else m }
            .defaultMinSize(minHeight = 36.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) color else TextMuted, fontSize = 12.sp, maxLines = 1)
    }
}
