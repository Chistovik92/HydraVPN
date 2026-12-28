package ru.gidravpn.hydra.ui.screens

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.R
import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.SplitTunnel
import ru.gidravpn.hydra.data.model.SplitTunnelMode
import ru.gidravpn.hydra.data.routing.RouteConfig
import ru.gidravpn.hydra.data.routing.RouteTarget
import ru.gidravpn.hydra.data.stats.Speed
import ru.gidravpn.hydra.data.tgws.TgWsPreset
import ru.gidravpn.hydra.data.tgws.TgWsProxy
import ru.gidravpn.hydra.ui.MainViewModel
import ru.gidravpn.hydra.ui.components.BetaBadge
import ru.gidravpn.hydra.ui.components.clickableNoRipple
import ru.gidravpn.hydra.ui.components.humanBytes
import ru.gidravpn.hydra.ui.components.humanSpeed
import ru.gidravpn.hydra.ui.openTelegramProxy
import ru.gidravpn.hydra.ui.theme.AccentCyan
import ru.gidravpn.hydra.ui.theme.AccentIndigo
import ru.gidravpn.hydra.ui.theme.Bg
import ru.gidravpn.hydra.ui.theme.Border
import ru.gidravpn.hydra.ui.theme.CardBg
import ru.gidravpn.hydra.ui.theme.Danger
import ru.gidravpn.hydra.ui.theme.InputBg
import ru.gidravpn.hydra.ui.theme.MobileThemeIdentity
import ru.gidravpn.hydra.ui.theme.Success
import ru.gidravpn.hydra.ui.theme.TextMuted
import ru.gidravpn.hydra.ui.theme.TextPrimary
import ru.gidravpn.hydra.ui.theme.TextSecondary
import ru.gidravpn.hydra.ui.theme.mobileIdentity
import ru.gidravpn.hydra.vpn.core.ConnectionState
import ru.gidravpn.hydra.vpn.core.TrafficStats
import ru.gidravpn.hydra.vpn.TelegramProxyEndpoints
import ru.gidravpn.hydra.ui.ZolaConsoleCard
import ru.gidravpn.hydra.ui.ZolaCrimsonBanner
import ru.gidravpn.hydra.ui.ZolaTwoHeadsCard
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/** Мобильный тактический скролл Zola: только реальные состояния и счётчики MainViewModel. */
@Composable
fun MainScreen(vm: MainViewModel, onGoServers: () -> Unit = {}, onOpenLog: () -> Unit = {}) {
    val state by vm.state.collectAsState()
    val server by vm.selectedServer.collectAsState()
    val activeServer by vm.activeServer.collectAsState()
    val connectedSince by vm.connectedSince.collectAsState()
    val now by produceState(System.currentTimeMillis(), connectedSince) {
        while (connectedSince > 0L) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val servers by vm.servers.collectAsState()
    val toggles by vm.engineToggles.collectAsState()
    val stats by vm.stats.collectAsState()
    val speed by vm.speed.collectAsState()
    val split by vm.splitTunnel.collectAsState()
    val routeCfg by vm.routeConfig.collectAsState()
    val telegramProxy by vm.telegramProxy.collectAsState()
    val themeMode by vm.themeMode.collectAsState()
    val identity = themeMode.mobileIdentity

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        UpdateCard(vm)
        val subs by vm.subscriptions.collectAsState()
        if (subs.any { it.botPanel.isNotEmpty() }) AccountStatusCard(subs)

        MobileCoreCard(state, activeServer, identity, connectedSince, now) {
            if (server == null && state != ConnectionState.CONNECTED && state != ConnectionState.CONNECTING &&
                state != ConnectionState.RECONNECTING
            ) onGoServers() else vm.toggle()
        }
        MobileTelemetryStrip(stats, speed)
        MobileNodeAndProtocolCard(server, servers, toggles, split, vm, onGoServers)
        MobileTelegramCard(vm, state, routeCfg, telegramProxy, identity, tgError = tgWsErrorText(vm))
        MobileMultiverseTicker(identity, state, if (state == ConnectionState.CONNECTED) activeServer else server)
        // 0.8.7: ZOLA-OS — «две головы», живая консоль и плашка багрового режима. Только в теме Zola
        // (внутри каждой карточки проверка LocalZolaMode), кормятся только реальными данными.
        ZolaCrimsonBanner(vm)
        ZolaTwoHeadsCard(if (state == ConnectionState.CONNECTED) activeServer else server, servers)
        ZolaConsoleCard(vm, onOpenLog = onOpenLog)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun UpdateCard(vm: MainViewModel) {
    val update by vm.update.collectAsState()
    val dismissLabel = stringResource(R.string.a11y_dismiss)
    (update as? MainViewModel.UpdateUi.Available)?.let { available ->
        val context = LocalContext.current
        val progress by vm.updateProgress.collectAsState()
        TacticalCard(borderColor = AccentCyan) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val direct = available.release.apk != null
                Text(
                    progress?.let { stringResource(R.string.upd_downloading, (it * 100).toInt()) }
                        ?: stringResource(if (direct) R.string.upd_banner_install else R.string.upd_banner, available.release.version),
                    color = AccentCyan,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).clickableNoRipple {
                        if (progress != null) return@clickableNoRipple
                        if (direct) vm.installUpdate(available.release) else runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(available.release.pageUrl),
                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
                )
                Text(
                    "×",
                    color = TextMuted,
                    fontSize = 20.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.clickableNoRipple { vm.dismissUpdate() }
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = dismissLabel },
                )
            }
        }
    }
}

@Composable
private fun MobileCoreCard(
    state: ConnectionState,
    activeServer: ServerProfile?,
    identity: MobileThemeIdentity,
    connectedSince: Long,
    now: Long,
    onToggle: () -> Unit,
) {
    val connected = state == ConnectionState.CONNECTED
    TacticalCard(
        borderColor = if (connected) Success.copy(alpha = 0.55f) else Border,
        cutCorners = true,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            identity.projectName,
            color = TextMuted,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        ConnectButton(state, onToggle)
        Spacer(Modifier.height(12.dp))
        Text(
            connectionStatus(state),
            color = if (connected) Success else if (state == ConnectionState.ERROR) Danger else TextSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
        if (connected && activeServer != null) {
            val ping = activeServer.pingMs.takeIf { it >= 0 }
                ?.let { "LAST TCP · ${stringResource(R.string.servers_ping_ms, it)}" } ?: "LAST TCP · —"
            Text(
                listOf(mobileProtocolName(activeServer), ping).joinToString(" • "),
                color = TextMuted,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (connectedSince > 0L) {
                val elapsed = ((now - connectedSince).coerceAtLeast(0L) / 1_000L)
                Text(
                    "UPTIME · %02d:%02d:%02d".format(elapsed / 3_600, (elapsed / 60) % 60, elapsed % 60),
                    color = TextMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun ConnectButton(state: ConnectionState, onClick: () -> Unit) {
    val connected = state == ConnectionState.CONNECTED
    val connecting = state == ConnectionState.CONNECTING || state == ConnectionState.RECONNECTING
    val error = state == ConnectionState.ERROR
    val ringColor by animateColorAsState(
        when {
            connected -> Success
            connecting -> AccentIndigo
            error || state == ConnectionState.DISCONNECTED -> Danger
            else -> Border
        },
        label = "coreColor",
    )
    val label = when {
        error -> stringResource(R.string.btn_error_retry)
        connected -> stringResource(R.string.btn_disconnect)
        state == ConnectionState.RECONNECTING -> stringResource(R.string.btn_reconnecting)
        connecting -> stringResource(R.string.btn_cancel_connect)
        else -> stringResource(R.string.btn_connect)
    }
    val context = LocalContext.current
    val reducedMotion = remember {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
    val transition = rememberInfiniteTransition(label = "zolaWave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = if (reducedMotion) 0f else (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )

    Box(
        Modifier.size(172.dp).clip(CircleShape)
            .background(Brush.radialGradient(listOf(ringColor.copy(alpha = 0.16f), Color.Transparent)))
            .border(3.dp, ringColor, CircleShape)
            .clickableNoRipple(onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(12.dp)) {
            val path = Path()
            val midY = size.height / 2f
            val amplitude = when {
                reducedMotion -> 0f
                connected -> 10.dp.toPx()
                connecting -> 5.dp.toPx()
                else -> 1.5.dp.toPx()
            }
            var x = 0f
            var first = true
            while (x <= size.width) {
                val normalized = x / size.width
                val envelope = sin(normalized * PI).toFloat()
                val y = midY + sin(normalized * 14f + phase) * amplitude * envelope
                if (first) {
                    path.moveTo(x, y)
                    first = false
                } else path.lineTo(x, y)
                x += 3.dp.toPx()
            }
            drawPath(path, ringColor.copy(alpha = 0.48f), style = Stroke(width = 2.dp.toPx()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, tint = ringColor, modifier = Modifier.size(30.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                label,
                color = ringColor,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun MobileTelemetryStrip(stats: TrafficStats, speed: Speed) {
    TacticalCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("↓ ${humanSpeed(speed.down)}", color = TextPrimary, fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${stringResource(R.string.info_down)} · ${humanBytes(stats.downBytes)}", color = TextMuted,
                    fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.width(1.dp).height(32.dp).background(Border))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text("↑ ${humanSpeed(speed.up)}", color = AccentIndigo, fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${stringResource(R.string.info_up)} · ${humanBytes(stats.upBytes)}", color = TextMuted,
                    fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun MobileNodeAndProtocolCard(
    server: ServerProfile?,
    servers: List<ServerProfile>,
    toggles: EngineToggles,
    split: SplitTunnel,
    vm: MainViewModel,
    onGoServers: () -> Unit,
) {
    val protocolPriority = listOf(Protocol.TRUSTTUNNEL.id, Protocol.VLESS.id, Protocol.HYSTERIA2.id)
    val choices = servers.filter { it.protocol != null }
        .distinctBy { it.protocolId }
        .sortedWith(compareBy({ protocolPriority.indexOf(it.protocolId).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.protocol?.displayName ?: it.protocolId }))
    TacticalCard {
        Text(stringResource(R.string.main_protocol).uppercase(), color = TextMuted, fontFamily = FontFamily.Monospace,
            fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        if (choices.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                choices.forEach { choice ->
                    val selected = server?.protocolId == choice.protocolId
                    TacticalChoice(
                        text = mobileProtocolName(choice),
                        selected = selected,
                        accent = if (choice.protocol == Protocol.TRUSTTUNNEL) AccentIndigo else AccentCyan,
                        onClick = { if (!selected) vm.select(choice.id) },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(InputBg)
                .border(1.dp, Border, RoundedCornerShape(8.dp)).clickableNoRipple(onGoServers)
                .defaultMinSize(minHeight = 64.dp).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.info_server).uppercase(), color = TextMuted, fontSize = 10.sp)
                Text(server?.name ?: stringResource(R.string.main_no_server), color = TextPrimary,
                    fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (server != null) {
                    Text("${server.address}:${server.port} · ${mobileProtocolName(server)}", color = TextSecondary,
                        fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val kind = toggles.engineFor(server, ru.gidravpn.hydra.BuildConfig.XRAY_AVAILABLE)
                    if (kind != null) {
                        val name = engineName(kind) + if (toggles.isRealityViaXray(server, ru.gidravpn.hydra.BuildConfig.XRAY_AVAILABLE)) " (REALITY)" else ""
                        Text(stringResource(R.string.main_engine, name), color = TextMuted, fontSize = 10.sp)
                    }
                    // 0.8.7: кодовое имя узла ZOLA-OS — устойчивое (от того же ключа, что Earth-xxx), только украшение.
                    if (ru.gidravpn.hydra.ui.theme.LocalZolaMode.current != null) {
                        Text(
                            "${stringResource(R.string.zola_node_codename)} · ${ru.gidravpn.hydra.data.model.ZolaLore.codeNameOf(server)}",
                            color = AccentIndigo, fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 1,
                        )
                    }
                }
            }
            if (server?.protocol?.beta == true) BetaBadge()
            Icon(Icons.Filled.ChevronRight, contentDescription = stringResource(R.string.main_change), tint = AccentCyan)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                TacticalChoice(stringResource(R.string.split_all_traffic), split.mode == SplitTunnelMode.OFF, AccentCyan,
                    fillMaxWidth = true, onClick = { vm.setSplitMode(SplitTunnelMode.OFF) })
            }
            Box(Modifier.weight(1f)) {
                TacticalChoice(
                    stringResource(if (split.mode == SplitTunnelMode.EXCLUDE) R.string.split_except_selected else R.string.split_only_selected),
                    split.mode != SplitTunnelMode.OFF,
                    AccentCyan,
                    fillMaxWidth = true,
                    onClick = { if (split.mode == SplitTunnelMode.OFF) vm.setSplitMode(SplitTunnelMode.INCLUDE) },
                )
            }
        }
    }
}

@Composable
private fun TacticalChoice(
    text: String,
    selected: Boolean,
    accent: Color,
    fillMaxWidth: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        (if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) accent.copy(alpha = 0.18f) else InputBg)
            .border(1.dp, if (selected) accent else Border, RoundedCornerShape(8.dp))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) accent else TextSecondary, fontFamily = FontFamily.Monospace,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontSize = 10.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun tgWsErrorText(vm: MainViewModel): String {
    val reason by vm.telegramProxyError.collectAsState()
    return tgWsFailureText(reason)
}

/** Причина отказа TG WS из журнала — в карточку (0.8.5); без причины остаётся общая подсказка. */
@Composable
internal fun tgWsFailureText(reason: String?): String =
    if (reason == null) stringResource(R.string.tgws_runtime_unavailable)
    else stringResource(R.string.tgws_runtime_failed, reason)

@Composable
private fun MobileTelegramCard(
    vm: MainViewModel,
    state: ConnectionState,
    routeCfg: RouteConfig,
    endpoints: TelegramProxyEndpoints,
    identity: MobileThemeIdentity,
    tgError: String,
) {
    val context = LocalContext.current
    val tgOn = TgWsPreset.isApplied(routeCfg.rules)
    val connected = state == ConnectionState.CONNECTED
    var missing by remember { mutableStateOf(false) }
    TacticalCard(borderColor = if (tgOn) AccentIndigo.copy(alpha = 0.55f) else Border) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(identity.relayName, color = AccentIndigo, fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(stringResource(R.string.tgws_sub), color = TextSecondary, fontSize = 11.sp)
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = tgOn,
                onCheckedChange = { vm.toggleTgWsPreset() },
                colors = SwitchDefaults.colors(checkedThumbColor = Bg, checkedTrackColor = AccentIndigo),
            )
        }
        if (connected && tgOn) {
            if (endpoints.mtProtoPort != null) {
                Spacer(Modifier.height(10.dp))
                TelegramEndpointButton("MTProto", endpoints.mtProtoPort!!, AccentCyan) {
                    missing = !openTelegramProxy(context, TgWsProxy.mtProxyLink(endpoints.mtProtoPort!!))
                }
            }
            if (endpoints.socksPort != null) {
                Spacer(Modifier.height(8.dp))
                TelegramEndpointButton("SOCKS5", endpoints.socksPort!!, AccentIndigo) {
                    missing = !openTelegramProxy(context, TgWsProxy.socksLink(endpoints.socksPort!!))
                }
            }
            if (endpoints.mtProtoPort == null && endpoints.socksPort == null) {
                Text(tgError, color = Danger, fontSize = 10.sp,
                    modifier = Modifier.padding(top = 8.dp))
            }
        } else {
            Text(stringResource(if (tgOn) R.string.tgws_runtime_unavailable else R.string.tgp_need_on),
                color = TextMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
        }
        if (missing) Text(stringResource(R.string.tgp_missing), color = Danger, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun TelegramEndpointButton(label: String, port: Int, accent: Color, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Bg),
        shape = RoundedCornerShape(12.dp),
    ) {
        Text("$label · 127.0.0.1:$port", fontWeight = FontWeight.Bold, fontSize = 12.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MobileMultiverseTicker(identity: MobileThemeIdentity, state: ConnectionState, server: ServerProfile?) {
    TacticalCard {
        Text(
            "> [${identity.tickerName}] ${connectionStatus(state)} · ${server?.let(::mobileProtocolName) ?: stringResource(R.string.main_no_server)}",
            color = TextSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun TacticalCard(
    modifier: Modifier = Modifier,
    borderColor: Color = Border,
    cutCorners: Boolean = false,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = if (cutCorners) CutCornerShape(14.dp) else RoundedCornerShape(12.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(CardBg).border(1.dp, borderColor, shape).padding(14.dp),
        horizontalAlignment = horizontalAlignment,
        content = content,
    )
}

@Composable
private fun connectionStatus(state: ConnectionState): String = when (state) {
    ConnectionState.CONNECTED -> stringResource(R.string.connected)
    ConnectionState.CONNECTING -> stringResource(R.string.btn_connecting)
    ConnectionState.RECONNECTING -> stringResource(R.string.btn_reconnecting)
    ConnectionState.ERROR -> stringResource(R.string.status_error)
    ConnectionState.DISCONNECTED -> stringResource(R.string.disconnected)
}

private fun mobileProtocolName(server: ServerProfile): String = when (server.protocol) {
    Protocol.VLESS -> "VLESS"
    Protocol.TRUSTTUNNEL -> "TrustTunnel"
    Protocol.HYSTERIA2 -> "Hysteria2"
    else -> server.protocol?.displayName?.substringBefore(" (") ?: server.protocolId
}

private fun engineName(kind: EngineToggles.Kind) = when (kind) {
    EngineToggles.Kind.SINGBOX -> "sing-box"
    EngineToggles.Kind.XRAY -> "Xray"
    EngineToggles.Kind.AWG -> "AmneziaWG"
    EngineToggles.Kind.PPP -> "PPP"
    EngineToggles.Kind.OLCRTC -> "olcRTC"
    EngineToggles.Kind.OPENFLUX -> "OpenFlux"
    EngineToggles.Kind.WDTT -> "WDTT"
    EngineToggles.Kind.SLIPSTREAM -> "Slipstream"
    EngineToggles.Kind.TRUSTTUNNEL -> "TrustTunnel"
    EngineToggles.Kind.BYEDPI -> "ByeDPI"
}
