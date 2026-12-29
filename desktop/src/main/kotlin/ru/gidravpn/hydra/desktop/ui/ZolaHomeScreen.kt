package ru.gidravpn.hydra.desktop.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerLocation
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.ZolaConsole
import ru.gidravpn.hydra.data.model.ZolaLore
import ru.gidravpn.hydra.data.tgws.TgWsPreset
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.ConnectionMode
import ru.gidravpn.hydra.desktop.Os
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.Status
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.operationalProxyEndpoint
import ru.gidravpn.hydra.desktop.core.DesktopConfig
import kotlin.math.PI
import kotlin.math.sin

/** Тактический dashboard 0.8.5. Все состояния и числа приходят только из [UiState]. */
@Composable
internal fun ZolaHomeScreen(
    c: AppController,
    ui: UiState,
    onRelaunchAdmin: () -> Unit,
    openServers: () -> Unit,
    openLog: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 780.dp) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ZolaHomeMain(c, ui, onRelaunchAdmin, openServers, Modifier.weight(1.15f).fillMaxHeight())
                val rightScroll = rememberScrollState()
                ScrollBox(Modifier.weight(0.9f).fillMaxHeight(), state = rightScroll) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rightScroll),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // 0.8.6-b2: аккаунт перенесён из левой колонки — иначе «Главная» не помещается в окно по высоте.
                    if (ui.data.subscriptions.any { it.botPanel.isNotEmpty() }) AccountStatus(ui)
                    ZolaTelemetryPanel(ui)
                    ZolaTelegramPanel(c, ui)
                    ZolaLogPanel(ui, openLog)
                    // 0.8.7, слой 3.3: терминал Золы. На ПК режима Hail Hydra нет, поэтому запрос канала остаётся без
                    // обратного вызова — команда отвечает отказом и ничего не включает.
                    ZolaTerminalPanel(ui.terminalFacts())
                }
                }
            }
        } else {
            ScrollableColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ui.update?.let { UpdateBanner(c, ui, it) }
                ZolaCorePanel(c, ui, openServers)
                ZolaNodePanel(c, ui, onRelaunchAdmin, openServers)
                if (ui.data.subscriptions.any { it.botPanel.isNotEmpty() }) AccountStatus(ui)
                ZolaTelemetryPanel(ui)
                ZolaTelegramPanel(c, ui)
                ZolaLogPanel(ui, openLog)
                // Терминал Золы (слой 3.3); на ПК режима Hail Hydra нет — /hydra отвечает отказом и ничего не включает.
                ZolaTerminalPanel(ui.terminalFacts())
            }
        }
    }
}

@Composable
private fun ZolaHomeMain(
    c: AppController,
    ui: UiState,
    onRelaunchAdmin: () -> Unit,
    openServers: () -> Unit,
    modifier: Modifier,
) {
    ScrollableColumn(
        modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ui.update?.let { UpdateBanner(c, ui, it) }
        ZolaCorePanel(c, ui, openServers)
        ZolaNodePanel(c, ui, onRelaunchAdmin, openServers)
    }
}

@Composable
private fun ZolaCorePanel(c: AppController, ui: UiState, openServers: () -> Unit) {
    val settings = ui.data.settings
    val ringColor = when (ui.status) {
        Status.CONNECTED -> Accent
        Status.CONNECTING, Status.STOPPING -> Warn
        Status.ERROR, Status.DISCONNECTED -> Danger
    }
    val action = when (ui.status) {
        Status.CONNECTED -> "ОТКЛЮЧИТЬ"
        Status.CONNECTING -> "ОТМЕНА"
        Status.STOPPING -> "ОСТАНОВКА"
        Status.ERROR -> "ПОВТОРИТЬ"
        Status.DISCONNECTED -> if (ui.selected == null) "ВЫБРАТЬ УЗЕЛ" else "АКТИВИРОВАТЬ"
    }
    val tapRing = { if (ui.selected == null && !ui.active) openServers() else c.toggle() }
    val keyboard = settings.keyboardControl
    val ringFocus = remember { FocusRequester() }
    LaunchedEffect(keyboard) { if (keyboard) runCatching { ringFocus.requestFocus() } }
    val ringInput = if (keyboard) {
        Modifier.focusRequester(ringFocus).clickable(enabled = ui.status != Status.STOPPING, onClick = tapRing)
    } else {
        Modifier.pointerInput(ui.status, ui.selected, ui.active) {
            detectTapGestures { if (ui.status != Status.STOPPING) tapRing() }
        }
    }
    val reducedMotion = remember { desktopReducedMotion() }
    // 0.8.5-rc1: волна идёт, только когда ядро чем-то занято. В простое бесконечная анимация перерисовывала
    // окно каждые кадр всё время, что Hydra свернута в трей/висит на рабочем столе.
    val busy = ui.status == Status.CONNECTING || ui.status == Status.STOPPING || ui.status == Status.CONNECTED
    val phase = zolaPhase(animate = !reducedMotion && busy)

    ZolaPanel(
        borderColor = if (ui.status == Status.CONNECTED) Accent.copy(alpha = 0.6f) else ZolaBorder,
        cutCorners = true,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "ZOLA CONSCIOUSNESS MATRIX // PROJECT INSIGHT",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier.size(178.dp).clip(CircleShape)
                .background(Brush.radialGradient(listOf(ringColor.copy(alpha = 0.15f), Color.Transparent)))
                .border(3.dp, ringColor, CircleShape)
                .then(ringInput)
                .semantics { contentDescription = action },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize().padding(16.dp)) {
                val path = Path()
                val midY = size.height / 2f
                val amplitude = when {
                    reducedMotion -> 0f
                    ui.status == Status.CONNECTED -> 10.dp.toPx()
                    ui.status == Status.CONNECTING -> 5.dp.toPx()
                    else -> 1.5.dp.toPx()
                }
                var x = 0f
                var first = true
                val step = 3.dp.toPx().coerceAtLeast(1f)
                while (x <= size.width) {
                    val normalized = x / size.width
                    val envelope = sin(normalized * PI).toFloat()
                    val y = midY + sin(normalized * 14f + phase) * amplitude * envelope
                    if (first) {
                        path.moveTo(x, y)
                        first = false
                    } else path.lineTo(x, y)
                    x += step
                }
                drawPath(path, ringColor.copy(alpha = 0.5f), style = Stroke(width = 2.dp.toPx()))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    action,
                    color = ringColor,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    if (ui.status == Status.CONNECTED) "КОНТУР ЗАМКНУТ" else "УПРАВЛЕНИЕ ЯДРОМ",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            ui.statusText,
            color = if (ui.status == Status.ERROR) Danger else MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        ui.selected?.let { server ->
            Text(
                protocolName(server) + " · " + actualEngineText(c, ui, server),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        ui.serverPingMs?.let {
            Text(
                "Пинг до сервера: $it мс",
                color = Accent,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        operationalProxyEndpoint(ui)?.let { endpoint ->
            Text(
                "LOCAL PROXY · $endpoint",
                color = MaterialTheme.colorScheme.secondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (ui.blocked) {
            OutlinedButton(onClick = { c.disconnect() }, modifier = Modifier.padding(top = 10.dp)) {
                Text("Снять блокировку (kill switch)")
            }
        }
    }
}

@Composable
private fun ZolaNodePanel(
    c: AppController,
    ui: UiState,
    onRelaunchAdmin: () -> Unit,
    openServers: () -> Unit,
) {
    val settings = ui.data.settings
    val priority = listOf(Protocol.TRUSTTUNNEL.id, Protocol.VLESS.id, Protocol.HYSTERIA2.id)
    val choices = ui.data.servers
        .filter { DesktopConfig.isSupported(it, c.trustTunnelAvailable) && it.protocol != null }
        .distinctBy { it.protocolId }
        .sortedWith(compareBy({ priority.indexOf(it.protocolId).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.protocol?.displayName ?: it.protocolId }))
    ZolaPanel {
        Text("ПРОТОКОЛ КАНАЛА", color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        Spacer(Modifier.height(8.dp))
        if (choices.isEmpty()) {
            Text("Поддерживаемых серверов пока нет.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        } else {
            ChipRow {
                choices.forEach { choice ->
                    ZolaChoice(
                        text = protocolName(choice),
                        selected = ui.selected?.protocolId == choice.protocolId,
                        accent = if (choice.protocol == Protocol.TRUSTTUNNEL) MaterialTheme.colorScheme.secondary else Accent,
                        enabled = !ui.active,
                        onClick = { if (ui.selected?.id != choice.id) c.select(choice.id) },
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, ZolaBorder, RoundedCornerShape(8.dp))
                .clickable(enabled = !ui.active, onClick = openServers)
                .padding(12.dp),
        ) {
            Text("АКТИВНЫЙ УЗЕЛ", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            val server = ui.selected
            if (server == null) {
                Text("Не выбран — открыть реестр узлов", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            } else {
                ServerNameRow(server) {
                    Text(ServerLocation.bareName(server), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("${server.address}:${server.port} · ${protocolName(server)}", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // 0.8.7: кодовое имя узла ZOLA-OS (устойчивое) и «две головы» — только реальная цепочка, иначе честное «резерва нет».
                val head = ru.gidravpn.hydra.data.model.ZolaLore.secondHeadOf(server, ui.data.servers)
                Text(
                    "CODENAME · ${ru.gidravpn.hydra.data.model.ZolaLore.codeNameOf(server)}  //  " +
                        (if (head.exists) "ВТОРАЯ ГОЛОВА: ${head.node?.name} (глубина ${head.chainDepth})" else "ДВЕ ГОЛОВЫ: РЕЗЕРВА НЕТ"),
                    color = if (head.exists) MaterialTheme.colorScheme.secondary else ZolaDim,
                    fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                val noEngine = server.protocol != Protocol.PPTP &&
                    DesktopConfig.engineFor(server, settings, c.xrayAvailable, c.trustTunnelAvailable) == null
                Text(actualEngineText(c, ui, server), color = if (noEngine) Danger else ZolaDim, fontSize = 11.sp)
                DesktopConfig.realityWarning(server, settings, c.xrayAvailable)?.let {
                    Text(it, color = Danger, fontSize = 11.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                ZolaChoice("SYSTEM PROXY", settings.mode == ConnectionMode.PROXY, Accent, fillMaxWidth = true) {
                    c.setConnectionMode(ConnectionMode.PROXY)
                }
            }
            Box(Modifier.weight(1f)) {
                ZolaChoice("PROJECT INSIGHT · TUN", settings.mode == ConnectionMode.TUN, Accent, fillMaxWidth = true) {
                    c.setConnectionMode(ConnectionMode.TUN)
                }
            }
        }
        if (c.elevationAvailable || c.isElevated) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (c.isElevated) "ROOT / ADMIN" else "Обычные права", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                    if (!c.isElevated) Text("Для TUN потребуется подтверждение Windows", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                }
                Switch(
                    checked = c.isElevated,
                    enabled = !c.isElevated && c.elevationAvailable,
                    onCheckedChange = { if (it) onRelaunchAdmin() },
                )
            }
        }
        if (ui.needsElevation) {
            Text("Windows не разрешила создать TUN-адаптер без прав администратора.", color = Danger, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            ChipRow {
                Button(onClick = onRelaunchAdmin) { Text("Перезапустить от администратора") }
                OutlinedButton(onClick = { c.setConnectionMode(ConnectionMode.PROXY) }) { Text("Подключить как прокси") }
            }
        }
    }
}

private data class TrafficSample(val down: Long, val up: Long)

@Composable
private fun ZolaTelemetryPanel(ui: UiState) {
    var samples by remember { mutableStateOf(emptyList<TrafficSample>()) }
    LaunchedEffect(ui.connectedId) { samples = emptyList() }
    LaunchedEffect(ui.active, ui.downSpeed, ui.upSpeed) {
        if (ui.active) samples = (samples + TrafficSample(ui.downSpeed, ui.upSpeed)).takeLast(48)
    }
    val uploadColor = MaterialTheme.colorScheme.secondary
    val downloadColor = Accent
    ZolaPanel {
        Text("ТЕЛЕМЕТРИЯ ПОТОКА // ZOLA TAPE DRIVE", color = Accent, fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold, fontSize = 11.sp)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("↓ ${speed(ui.downSpeed)}", color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("всего ${bytes(ui.downTotal)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("↑ ${speed(ui.upSpeed)}", color = uploadColor, fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("всего ${bytes(ui.upTotal)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        Canvas(Modifier.fillMaxWidth().height(82.dp)) {
            val grid = ZolaDim.copy(alpha = 0.16f)
            for (i in 0..3) {
                val y = size.height * i / 3f
                drawLine(grid, Offset(0f, y), Offset(size.width, y), 1f)
            }
            if (samples.isNotEmpty()) {
                val peak = samples.maxOf { maxOf(it.down, it.up) }.coerceAtLeast(1L).toFloat()
                val downPath = Path()
                val upPath = Path()
                samples.forEachIndexed { index, sample ->
                    val x = if (samples.size == 1) size.width else size.width * index / (samples.size - 1f)
                    val downY = size.height - size.height * (sample.down.toFloat() / peak) * 0.9f
                    val upY = size.height - size.height * (sample.up.toFloat() / peak) * 0.9f
                    if (index == 0) {
                        downPath.moveTo(x, downY)
                        upPath.moveTo(x, upY)
                    } else {
                        downPath.lineTo(x, downY)
                        upPath.lineTo(x, upY)
                    }
                }
                drawPath(downPath, downloadColor, style = Stroke(width = 1.6.dp.toPx()))
                drawPath(upPath, uploadColor, style = Stroke(width = 1.6.dp.toPx()))
            }
        }
        Text("↓ входящий  ·  ↑ исходящий", color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontFamily = FontFamily.Monospace, fontSize = 9.sp)
    }
}

@Composable
private fun ZolaTelegramPanel(c: AppController, ui: UiState) {
    val routes = ui.data.settings.routing.routes
    val tgOn = TgWsPreset.isApplied(routes.rules)
    val byeDpi = routes.dpi.enabled || ui.selected?.protocol == Protocol.BYEDPI
    val proxy = ui.telegramProxy
    val relayColor = MaterialTheme.colorScheme.secondary
    ZolaPanel(borderColor = relayColor.copy(alpha = 0.5f)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("TESSERACT RELAY // TG-WS", color = relayColor, fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("Telegram по WebSocket", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            }
            Switch(
                checked = tgOn,
                onCheckedChange = { c.toggleTgWsPreset() },
                colors = SwitchDefaults.colors(checkedThumbColor = MaterialTheme.colorScheme.background, checkedTrackColor = relayColor),
            )
        }
        Spacer(Modifier.height(8.dp))
        proxy.tgWsMtPort?.let { port ->
            OutlinedButton(onClick = { c.openTelegramProxy(port) }, modifier = Modifier.fillMaxWidth()) {
                Text("MTProto · 127.0.0.1:$port", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        proxy.tgWsSocksPort?.let { port ->
            OutlinedButton(onClick = { c.openTelegramProxy(port) }, modifier = Modifier.fillMaxWidth()) {
                Text("SOCKS5 · 127.0.0.1:$port", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (proxy.tgWsMtPort == null && proxy.tgWsSocksPort == null) proxy.dpiPort?.let { port ->
            OutlinedButton(onClick = { c.openTelegramProxy(port) }, modifier = Modifier.fillMaxWidth()) {
                Text("SOCKS5 · 127.0.0.1:$port · DPI", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (proxy.endpointPort == null) {
            Text(
                when {
                    tgOn || byeDpi -> "Локальный прокси появится после подключения Hydra."
                    else -> "Включите TG WS или обход DPI на вкладке «Маршруты»."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
        }
        proxy.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 11.sp) }
    }
}

@Composable
private fun ZolaLogPanel(ui: UiState, openLog: () -> Unit) {
    ZolaPanel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // 0.8.7: терминал «ZOLA TAPE BANKS» — живая консоль по тому же редьюсеру, что на Android и iOS.
            Text("${ZolaLore.TAPE_TITLE} // КАНАЛ TVA", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            TextButton(onClick = openLog) { Text("Весь журнал →", fontSize = 11.sp) }
        }
        // Лента кормится только реальными событиями: строками журнала ядра и сменой состояния соединения.
        // Первый снимок журнала — история, а не событие; новые строки ищутся по содержимому (журнал ограничен 400 строк).
        var tape by remember { mutableStateOf(emptyList<ZolaConsole.Line>()) }
        LaunchedEffect(ui) {
            var prevLog = ui.log
            var prevStatus = ui.status
            var prevJournal = ui.journal
            snapshotFlow { Triple(ui.log, ui.status, ui.journal) }.collect { (log, status, journalLines) ->
                val fresh = if (log.size >= prevLog.size && log.subList(0, prevLog.size) == prevLog) log.subList(prevLog.size, log.size) else emptyList()
                if (status != prevStatus) tape = ZolaConsole.reduce(tape, ZolaConsole.Event.State(status.name, ui.selected?.name))
                fresh.forEach { tape = ZolaConsole.reduce(tape, ZolaConsole.Event.Log(it)) }
                prevLog = log
                prevStatus = status
                // 0.8.7: «Журнал наблюдений» — реальная синхронизация подписки и проверка обновлений.
                val freshJournal = if (journalLines.size >= prevJournal.size && journalLines.subList(0, prevJournal.size) == prevJournal) {
                    journalLines.subList(prevJournal.size, journalLines.size)
                } else emptyList()
                freshJournal.forEach { tape = ZolaConsole.reduce(tape, ZolaConsole.Event.Journal(it)) }
                prevJournal = journalLines
            }
        }
        if (tape.isEmpty()) {
            Text("Записей пока нет.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        } else {
            tape.takeLast(5).forEach { line ->
                val color = when (line.tag) {
                    ZolaConsole.Tag.INSIGHT -> Danger
                    ZolaConsole.Tag.ZOLA_AI -> ZolaDim
                    ZolaConsole.Tag.TVA_MONITOR -> MaterialTheme.colorScheme.secondary
                }
                Text("> ${ZolaConsole.label(line.tag)} ${line.text}", color = color, fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ZolaPanel(
    modifier: Modifier = Modifier,
    borderColor: Color = ZolaBorder,
    cutCorners: Boolean = false,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = if (cutCorners) CutCornerShape(14.dp) else RoundedCornerShape(10.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, borderColor, shape).padding(16.dp),
        horizontalAlignment = horizontalAlignment,
        content = content,
    )
}

@Composable
private fun ZolaChoice(
    text: String,
    selected: Boolean,
    accent: Color,
    enabled: Boolean = true,
    fillMaxWidth: Boolean = false,
    onClick: () -> Unit,
) {
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        selected -> accent
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        (if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier)
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, if (selected) accent else ZolaBorder, RoundedCornerShape(7.dp))
            .selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = onClick)
            .defaultMinSize(minHeight = 38.dp)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = contentColor, fontFamily = FontFamily.Monospace,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontSize = 10.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun zolaPhase(animate: Boolean): Float {
    if (!animate) return 0f
    val transition = rememberInfiniteTransition(label = "zolaWave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    return phase
}

/** Windows сообщает об отключении анимаций через SPI_GETCLIENTAREAANIMATION; на остальных ОС API недоступно. */
internal fun desktopReducedMotion(): Boolean {
    System.getProperty("hydra.reduceMotion")?.toBooleanStrictOrNull()?.let { return it }
    if (Platform.os != Os.WINDOWS) return false
    return runCatching { WindowsMotion.animationsDisabled() }.getOrDefault(false)
}

private object WindowsMotion {
    @Suppress("FunctionName")
    private interface User32Motion : StdCallLibrary {
        fun SystemParametersInfoW(action: Int, parameter: Int, value: Pointer, update: Int): Boolean
    }

    private val user32 by lazy { Native.load("user32", User32Motion::class.java) }

    fun animationsDisabled(): Boolean {
        val enabled = IntByReference(1)
        val queried = user32.SystemParametersInfoW(0x1042, 0, enabled.pointer, 0)
        return queried && enabled.value == 0
    }
}

private fun actualEngineText(c: AppController, ui: UiState, server: ServerProfile): String =
    if (server.protocol == Protocol.PPTP) "Windows RAS"
    else DesktopConfig.engineText(server, ui.data.settings, c.xrayAvailable, c.trustTunnelAvailable, ::engineLabel)

private fun protocolName(server: ServerProfile): String = when (server.protocol) {
    Protocol.VLESS -> "VLESS"
    Protocol.TRUSTTUNNEL -> "TrustTunnel"
    Protocol.HYSTERIA2 -> "Hysteria2"
    else -> server.protocol?.displayName?.substringBefore(" (") ?: server.protocolId.uppercase()
}.let { it + domainTag(server) }

private fun speed(bytesPerSecond: Long): String = bytes(bytesPerSecond) + "/с"
