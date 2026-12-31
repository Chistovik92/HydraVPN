package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.core.Ping
import ru.gidravpn.hydra.desktop.i18n.Strings
import ru.gidravpn.hydra.proservers.AwgGeneration
import ru.gidravpn.hydra.proservers.AdGuardPanel
import ru.gidravpn.hydra.proservers.AdGuardTls
import ru.gidravpn.hydra.proservers.Fqdn
import ru.gidravpn.hydra.proservers.FriendlyText
import ru.gidravpn.hydra.proservers.InstallStage
import ru.gidravpn.hydra.proservers.MyServer
import ru.gidravpn.hydra.proservers.PanelCert
import ru.gidravpn.hydra.proservers.PanelKind
import ru.gidravpn.hydra.proservers.MyServersManager
import ru.gidravpn.hydra.proservers.MyServersUi
import ru.gidravpn.hydra.proservers.OfxNodeSpec
import ru.gidravpn.hydra.proservers.ServerForm
import ru.gidravpn.hydra.proservers.ServerKind
import ru.gidravpn.hydra.proservers.ServerStatus
import ru.gidravpn.hydra.proservers.ServiceForm
import ru.gidravpn.hydra.proservers.SshTarget
import ru.gidravpn.hydra.proservers.Stage
import ru.gidravpn.hydra.proservers.XuiPanel

private val Ok = Color(0xFF22C55E)

/** Действие, которое надо подтвердить (удаление, очистка, перезагрузка). */
private class Confirm(val title: String, val text: String, val button: String, val run: () -> Unit)

// ============================================================== Мои серверы (0.8.0; сервер-сначала с 0.8.0-rc4)
@Composable
internal fun MyServersScreen(c: AppController, ui: UiState) {
    val m = c.myServers
    val s by m.ui.collectAsState()
    var wizard by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    var addClientFor by remember { mutableStateOf<MyServer?>(null) }
    var loginFor by remember { mutableStateOf<MyServer?>(null) }
    var connectPanel by remember { mutableStateOf(false) }
    var addUserFor by remember { mutableStateOf<MyServer?>(null) }

    // при первом показе — проверить серверы с сохранённым входом (без журнала, по одному: операции идут по очереди)
    LaunchedEffect(Unit) {
        ui.data.myServers.filter { m.hasSavedLogin(it.id) && it.id !in s.status }.forEach { srv ->
            while (m.ui.value.busy) kotlinx.coroutines.delay(300)
            m.refresh(srv.id)
            kotlinx.coroutines.delay(300)
        }
    }

    ScrollableColumn(Modifier.fillMaxSize()) {
        Header(tr("sfd30527ac2")) {
            Button(onClick = { m.reset(); wizard = true }, enabled = !s.busy) { Text(tr("s1feff61693")) }
            OutlinedButton(onClick = { m.reset(); connectPanel = true }, enabled = !s.busy) { Text(tr("s8799dc0c6e")) }
        }
        Text(
            tr("s7cf3828f64") +
                tr("s1523f7354c") +
                tr("sf6329900c6"),
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (wizard || s.stage != Stage.IDLE) AddServerCard(m, s) { wizard = false; m.reset() }
            // ошибка/ход подключения готовой панели (без сервера в списке)
            if (!wizard && s.stage == Stage.IDLE && s.opServer == null) {
                if (s.busy) Busy(s.progress)
                s.error?.let { ErrorBox(it) }
                if (!s.busy && s.progress == tr("sb04e0bcb43")) Text(tr("s88af0b553e"), color = Ok, fontSize = 13.sp)
            }
            if (ui.data.myServers.isEmpty() && !wizard && s.stage == Stage.IDLE)
                Empty(tr("s80cd402cac"))
            ui.data.myServers.forEach { srv ->
                if (srv.broken) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(srv.name, style = MaterialTheme.typography.titleMedium)
                        Text(tr("s44eebb6a49"),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { m.forget(srv.id) }) { Text(tr("sec2c11cdfd")) }
                    }
                }
                else if (srv.panelOnly) PanelOnlyCard(c, srv, m, s, onAddUser = { addUserFor = srv }, onConfirm = { confirm = it })
                else ServerCard(c, srv, m, s,
                    onAddClient = { addClientFor = srv },
                    onAddUser = { addUserFor = srv },
                    onLogin = { loginFor = srv },
                    onConfirm = { confirm = it })
            }
        }
    }

    addClientFor?.let { srv ->
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addClientFor = null },
            title = { Text(tr("s2755b63047")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("s35f7cb84fe"), fontSize = 13.sp)
                    OutlinedTextField(name, { name = it.filter { ch -> ch.isLetterOrDigit() || ch in "-_" }.take(24) }, singleLine = true, label = { Text(tr("sfad16d8e02")) })
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && srv.clients.none { it.name == name }, onClick = { addClientFor = null; m.addClient(srv.id, name) }) { Text(tr("s559a87f7cc")) }
            },
            dismissButton = { TextButton(onClick = { addClientFor = null }) { Text(tr("s0ec753be8d")) } },
        )
    }
    if (connectPanel) ConnectPanelDialog(onClose = { connectPanel = false }) { name, address, token ->
        connectPanel = false; m.connectPanel(name, address, token)
    }
    addUserFor?.let { srv ->
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addUserFor = null },
            title = { Text(tr("s5b22c66f14")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("sb803b4af8c"), fontSize = 13.sp)
                    OutlinedTextField(name, { name = it.filter { ch -> ch.isLetterOrDigit() || ch in "-_" }.take(24) }, singleLine = true, label = { Text(tr("s6463cabce1")) })
                }
            },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { addUserFor = null; m.addPanelClient(srv.id, name) }) { Text(tr("s84370a2097")) } },
            dismissButton = { TextButton(onClick = { addUserFor = null }) { Text(tr("s0ec753be8d")) } },
        )
    }
    confirm?.let { k ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(k.title) },
            text = { Text(k.text, fontSize = 13.sp) },
            confirmButton = { TextButton(onClick = { confirm = null; k.run() }) { Text(k.button, color = Danger) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("s0ec753be8d")) } },
        )
    }
    loginFor?.let { srv ->
        LoginDialog(tr("s14b50a96e0"), srv.sshUser, srv.host, srv.sshPort, null, rememberDefault = m.hasSavedLogin(srv.id), editUser = true,
            onCancel = { loginFor = null }) { t, remember -> loginFor = null; m.changeLogin(srv.id, t, remember) }
    }
    s.login?.let { req ->
        ui.data.myServers.firstOrNull { it.id == req.serverId }?.let { srv ->
            LoginDialog(req.title.removeSuffix("…"), srv.sshUser, srv.host, srv.sshPort, req.error, rememberDefault = true, editUser = false,
                onCancel = { m.cancelLogin() }) { t, remember -> m.provideLogin(t, remember) }
        }
    }
    s.shown?.let { (name, conf) ->
        val isConf = "[Interface]" in conf
        AlertDialog(
            onDismissRequest = { m.hideShown() },
            title = { Text(tr("sbf3bc0fd28")) },
            text = {
                ScrollableColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (isConf) tr("s9081469d4d")
                        else tr("sd7ea0d2ce6"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(tr("s8eff4b28da"), fontSize = 12.sp, color = Danger)
                    SelectionContainer { Text(conf, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
                }
            },
            confirmButton = { TextButton(onClick = { setClipboard(conf); c.toast(tr("s8922542f90")) }) { Text(tr("s4a05d8619d")) } },
            dismissButton = {
                Row {
                    TextButton(onClick = { c.import(conf); m.hideShown() }) { Text(tr("s2d507ebd1c")) }
                    TextButton(onClick = { m.hideShown() }) { Text(tr("s4ae50d3073")) }
                }
            },
        )
    }
}

// ------------------------------------------------------------------------------------------------ Добавление сервера

@Composable
private fun AddServerCard(m: MyServersManager, s: MyServersUi, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var sshPort by remember { mutableStateOf("22") }
    var user by remember { mutableStateOf("root") }
    var password by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(true) }

    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("s3c250fe3b7"), style = MaterialTheme.typography.titleMedium)
            if (s.busy && s.opServer == null) Busy(s.progress)
            when (s.stage) {
                Stage.IDLE, Stage.FAILED -> {
                    s.error?.takeIf { s.opServer == null }?.let { ErrorBox(it) }
                    Text(tr("s008fce84cf"),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(host, { host = it.trim() }, Modifier.weight(1f), singleLine = true, label = { Text(tr("s77d1ad3b35")) },
                            isError = host.isNotBlank() && !MyServersManager.validHost(host))
                        OutlinedTextField(name, { name = it.take(40) }, Modifier.weight(1f), singleLine = true, label = { Text(tr("s8d8f641cb2")) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(sshPort, { sshPort = it.filter(Char::isDigit).take(5) }, Modifier.width(110.dp), singleLine = true, label = { Text(tr("sb5fcbfdc43")) })
                        OutlinedTextField(user, { user = it.trim() }, Modifier.width(140.dp), singleLine = true, label = { Text(tr("s51aff18539")) })
                        OutlinedTextField(password, { password = it }, Modifier.weight(1f), singleLine = true,
                            visualTransformation = PasswordVisualTransformation(), label = { Text(tr("s14f7c63cc1")) })
                    }
                    OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth().height(90.dp), label = { Text(tr("s88840fd848")) })
                    if (key.isNotBlank()) OutlinedTextField(passphrase, { passphrase = it }, Modifier.fillMaxWidth(), singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), label = { Text(tr("s7b65f56928")) })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(remember, { remember = it })
                        Text(tr("sd1c4483861"), fontSize = 13.sp)
                    }
                    val port = sshPort.toIntOrNull() ?: 0
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !s.busy && MyServersManager.validHost(host) && port in 1..65535 && (password.isNotEmpty() || key.isNotBlank()),
                            onClick = {
                                m.begin(ServerForm(name.ifBlank { host }, SshTarget(host, port, user.ifBlank { "root" },
                                    password.takeIf { key.isBlank() && it.isNotEmpty() }, key.takeIf { it.isNotBlank() }, passphrase.takeIf { key.isNotBlank() && it.isNotEmpty() }), remember))
                            },
                        ) { Text(tr("s6f687d29f7")) }
                        TextButton(onClick = onClose) { Text(tr("s4ae50d3073")) }
                    }
                }
                Stage.CONFIRM_FINGERPRINT -> {
                    Text(tr("sd46e709c13") +
                        tr("sd9dcf9c6a1"), fontSize = 13.sp)
                    SelectionContainer { Text(s.fingerprint, fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
                    if (s.previousFingerprint.isNotBlank()) {
                        Text(tr("s7f2a28c243") +
                            tr("s7b5d8c432c"), color = Danger, fontSize = 13.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { m.confirmFingerprint() }, enabled = !s.busy) { Text(tr("s742ed097d8")) }
                        TextButton(onClick = onClose) { Text(tr("s0ec753be8d")) }
                    }
                }
                Stage.DONE -> {
                    Text(s.progress, color = Ok, fontWeight = FontWeight.SemiBold)
                    Text(tr("s0320e09010"), fontSize = 13.sp)
                    Button(onClick = onClose) { Text(tr("s398c7d4f7b")) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ Карточка сервера

@Composable
private fun ServerCard(c: AppController, srv: MyServer, m: MyServersManager, s: MyServersUi, onAddClient: () -> Unit, onAddUser: () -> Unit, onLogin: () -> Unit, onConfirm: (Confirm) -> Unit) {
    val st = s.status[srv.id]
    val mine = s.opServer == srv.id
    val busy = s.busy
    var installKind by remember { mutableStateOf<ServerKind?>(null) }
    var rename by remember { mutableStateOf(false) }
    val pingScope = rememberCoroutineScope()
    var pingMs by remember { mutableStateOf<Int?>(null) }
    var pinging by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(srv.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                StatusChip(st)
            }
            Text("${srv.sshUser}@${srv.host}:${srv.sshPort}" + listOf(st?.osName ?: srv.osName, st?.arch ?: srv.arch).filter { it.isNotBlank() }.joinToString(" · ", " · "),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            pingMs?.let { ms ->
                Text(if (ms > 0) tr("s38830bd8df") else tr("s0495bc7cfe"), fontSize = 12.sp,
                    color = if (ms > 0) Ok else Danger)
            }
            st?.takeIf { it.error == null && it.uptimeSec > 0 }?.let {
                Text(tr("s5524d26e4c"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (srv.id in s.saved) tr("s2da0489d42") else tr("s06ce795464"),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ChipRow {
                OutlinedButton(onClick = { m.refresh(srv.id) }, enabled = !busy) { Text(tr("s52dec92eda")) }
                OutlinedButton(onClick = {
                    if (pinging) return@OutlinedButton
                    pinging = true
                    pingScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        pingMs = Ping.tcp(srv.host, srv.sshPort)
                        pinging = false
                    }
                }, enabled = !busy && !pinging) { Text(if (pinging) tr("sd23491c092") else tr("s220afdba73")) }
                OutlinedButton(onClick = onLogin, enabled = !busy) { Text(tr("s2d71ae4cc5")) }
                OutlinedButton(onClick = { rename = true }, enabled = !busy) { Text(tr("s715e8f0c32")) }
                OutlinedButton(onClick = {
                    onConfirm(Confirm(tr("s8a1b154e1d"), tr("s11e196d313"), tr("s942438813d")) { m.reboot(srv.id) })
                }, enabled = !busy) { Text(tr("s942438813d")) }
            }

            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            // нода чужой панели (0.8.2-a4): службы на ней ставит и снимает главная панель
            srv.nodeOf?.let { r ->
                Text(tr("s569b6ae617"), fontWeight = FontWeight.Medium)
                Text(tr("s4253e77b6b"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (srv.nodeOf == null) {
            AwgSection(srv, st, m, busy, onAddClient, onConfirm) { installKind = ServerKind.AMNEZIAWG }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            OfxSection(srv, st, m, busy, onConfirm) { installKind = ServerKind.OPENFLUX }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            PanelSection(c, srv, st, m, s, onAddUser, onConfirm) { k -> installKind = k }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            // 0.8.7: сертификат на свой домен для AdGuard Home — отдельный шаг после установки панели
            AdGuardTlsSection(srv, st, m, s, onConfirm) { installKind = ServerKind.ADGUARD_TLS }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            // 0.8.6: сервер Slipstream можно поставить с любой ОС; подключение к нему — из Hydra для Linux и Windows (0.8.7).
            SlipstreamSection(srv, st, m, busy, onConfirm) { installKind = ServerKind.SLIPSTREAM }
            }

            val inst = s.install?.takeIf { it.serverId == srv.id }
            if (installKind == ServerKind.ADGUARD_TLS) AdGuardTlsForm(busy, onCancel = { installKind = null }) { f -> m.prepareInstall(srv.id, f) }
            else if (installKind != null && inst == null) InstallForm(installKind!!, busy, onCancel = { installKind = null }) { f -> m.prepareInstall(srv.id, f) }
            if (inst != null) InstallPanel(inst, s, m) { installKind = null; m.closeInstall() }

            if (mine && busy && inst == null) Busy(s.progress)
            if (mine && s.log.isNotEmpty() && inst == null) LogBox(s.log)
            if (mine && s.error != null && inst == null) ErrorBox(s.error!!)

            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            ChipRow {
                TextButton(onClick = {
                    onConfirm(Confirm(tr("secc72f625e"),
                        tr("s2b7c9f5780") +
                            tr("s5b189c7fc8"),
                        tr("s98b2073ed1")) { m.wipe(srv.id) })
                }, enabled = !busy) { Text(tr("s7d2ab31c42"), color = Danger) }
                TextButton(onClick = {
                    onConfirm(Confirm(tr("s7bd84bcfbc"),
                        tr("se9fab276d8"),
                        tr("s9c7449bfd1")) { m.forget(srv.id) })
                }, enabled = !busy) { Text(tr("sec2c11cdfd")) }
            }
        }
    }
    if (rename) {
        var n by remember { mutableStateOf(srv.name) }
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text(tr("s49d01bf8b8")) },
            text = { OutlinedTextField(n, { n = it.take(40) }, singleLine = true) },
            confirmButton = { TextButton(enabled = n.isNotBlank(), onClick = { rename = false; m.rename(srv.id, n) }) { Text(tr("s4864057d62")) } },
            dismissButton = { TextButton(onClick = { rename = false }) { Text(tr("s0ec753be8d")) } },
        )
    }
}

@Composable
private fun AwgSection(srv: MyServer, st: ServerStatus?, m: MyServersManager, busy: Boolean, onAddClient: () -> Unit, onConfirm: (Confirm) -> Unit, onInstall: () -> Unit) {
    val awg = srv.awg
    Text("AmneziaWG", fontWeight = FontWeight.SemiBold)
    if (awg == null) {
        Text(tr("s58486143de"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onInstall, enabled = !busy) { Text(tr("se7c8a4fd59")) }
        return
    }
    val state = st?.takeIf { it.error == null }?.let { if (it.awgActive) tr("se23dc64895") else tr("s446bbe9031") } ?: tr("s68cf4becf4")
    Text(tr("s300df1ca68"), fontSize = 12.sp,
        color = if (st?.awgActive == true) Ok else MaterialTheme.colorScheme.onSurfaceVariant)
    Text(tr("s958f240d25"), fontSize = 13.sp)
    srv.clients.forEach { cl ->
        val peer = st?.awgPeers?.firstOrNull { it.publicKey == cl.publicKey }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.width(320.dp)) {
                Text("${cl.name} · ${cl.address.substringBefore('/')}", fontSize = 13.sp)
                peer?.let { Text(peerLine(it.latestHandshake, it.rx, it.tx), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (cl.privateKey.isEmpty()) Text(tr("sc4f2b0eb2c"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (cl.privateKey.isNotEmpty()) OutlinedButton(onClick = { m.clientConf(srv.id, cl.name)?.let { conf -> m.showConf(cl.name, conf) } }) { Text(tr("s63fb280fd3")) }
            TextButton(onClick = {
                onConfirm(Confirm(tr("s05ab761cb3"), tr("s7aa3cb6d59"), tr("s86ea33aef5")) { m.removeClient(srv.id, cl.name) })
            }, enabled = !busy && srv.clients.size > 1) { Text(tr("s86ea33aef5"), color = Danger) }
        }
    }
    ChipRow {
        OutlinedButton(onClick = onAddClient, enabled = !busy) { Text(tr("s8c5bfa4afa")) }
        OutlinedButton(onClick = { m.restartService(srv.id, ServerKind.AMNEZIAWG) }, enabled = !busy) { Text(tr("s7ff2b51c23")) }
        TextButton(onClick = {
            onConfirm(Confirm(tr("sde24feae03"),
                tr("sb68e014630"),
                tr("s86ea33aef5")) { m.uninstallService(srv.id, ServerKind.AMNEZIAWG) })
        }, enabled = !busy) { Text(tr("saad40253c7"), color = Danger) }
    }
}

@Composable
private fun OfxSection(srv: MyServer, st: ServerStatus?, m: MyServersManager, busy: Boolean, onConfirm: (Confirm) -> Unit, onInstall: () -> Unit) {
    val ofx = srv.ofx
    Text(tr("sd25008a217"), fontWeight = FontWeight.SemiBold)
    if (ofx == null) {
        Text(tr("s463ebef8d4"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onInstall, enabled = !busy) { Text(tr("s8a2b62a80f")) }
        return
    }
    val state = st?.takeIf { it.error == null }?.ofxChannels?.get(ofx.channel)
    Text(tr("se5e9b00254") + (state?.let { tr("sed75108545") } ?: ""), fontSize = 12.sp,
        color = if (state == "active") Ok else MaterialTheme.colorScheme.onSurfaceVariant)
    ChipRow {
        OutlinedButton(onClick = { m.ofxLink(srv.id)?.let { m.showConf(srv.name, it) } }) { Text(tr("se21fd4326f")) }
        OutlinedButton(onClick = { m.restartService(srv.id, ServerKind.OPENFLUX) }, enabled = !busy) { Text(tr("s7ff2b51c23")) }
        TextButton(onClick = {
            onConfirm(Confirm(tr("sf0ec1deead"), tr("sf85e406d32"),
                tr("s86ea33aef5")) { m.uninstallService(srv.id, ServerKind.OPENFLUX) })
        }, enabled = !busy) { Text(tr("sdabdc3ae43"), color = Danger) }
    }
}

/** Сервер Slipstream (0.8.6): туннель через DNS и SOCKS5 на сервере; ссылка подключения работает в Hydra для Linux и Windows (0.8.7). */
@Composable
private fun SlipstreamSection(srv: MyServer, st: ServerStatus?, m: MyServersManager, busy: Boolean, onConfirm: (Confirm) -> Unit, onInstall: () -> Unit) {
    val slip = srv.slipstream
    Text(tr("s17ec67940f"), fontWeight = FontWeight.SemiBold)
    if (slip == null) {
        Text(tr("sc147fd0788"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onInstall, enabled = !busy) { Text(tr("s2b9d844efa")) }
        return
    }
    val state = st?.takeIf { it.error == null }?.slipstreamState?.ifBlank { null }
    Text(tr("sd5ef657e3e") + (state?.let { tr("sed75108545") } ?: ""), fontSize = 12.sp,
        color = if (state == "active") Ok else MaterialTheme.colorScheme.onSurfaceVariant)
    ChipRow {
        OutlinedButton(onClick = { m.slipstreamLink(srv.id)?.let { m.showConf(srv.name, it) } }) { Text(tr("s98249c73c0")) }
        OutlinedButton(onClick = { m.restartService(srv.id, ServerKind.SLIPSTREAM) }, enabled = !busy) { Text(tr("s7ff2b51c23")) }
        TextButton(onClick = {
            onConfirm(Confirm(tr("s2b033678fb"), tr("s7339dd4e12"),
                tr("s86ea33aef5")) { m.uninstallService(srv.id, ServerKind.SLIPSTREAM) })
        }, enabled = !busy) { Text(tr("s316d331817"), color = Danger) }
    }
}

/** Панель 3x-ui на сервере, управляемом по SSH (0.8.1): сайт панели, пользователи, перезапуск, удаление. */
@Composable
private fun PanelSection(c: AppController, srv: MyServer, st: ServerStatus?, m: MyServersManager, s: MyServersUi, onAddUser: () -> Unit, onConfirm: (Confirm) -> Unit, onInstall: (ServerKind) -> Unit) {
    val p = srv.panel
    val busy = s.busy
    var pickPanel by remember { mutableStateOf(false) }
    Text(p?.let { tr("s9368b11ec1") } ?: tr("sdb79c324c1"), fontWeight = FontWeight.SemiBold)
    if (p == null) {
        Text(tr("s8e5d936652") +
            tr("sc86269d20d"),
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val foreign = (st?.xuiInstalled == true && !st.xuiByHydra && !st.xuiAlirezaByHydra) || (st?.suiInstalled == true && !st.suiByHydra)
        if (foreign) Text(tr("scc3774e110"),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChipRow {
            if (st?.xuiInstalled != true) OutlinedButton(onClick = { onInstall(ServerKind.PANEL_3XUI) }, enabled = !busy) { Text(tr("s793bf9c726")) }
            if (st?.suiInstalled != true) OutlinedButton(onClick = { onInstall(ServerKind.PANEL_SUI) }, enabled = !busy) { Text(tr("s923218b417")) }
            if (st?.xuiInstalled != true) OutlinedButton(onClick = { onInstall(ServerKind.PANEL_XUI) }, enabled = !busy) { Text(tr("sb7816ab2c7")) }
            if (st?.pgInstalled != true) OutlinedButton(onClick = { onInstall(ServerKind.PANEL_PASARGUARD) }, enabled = !busy) { Text(tr("s3d850e37ff")) }
            if (st?.rwInstalled != true) OutlinedButton(onClick = { onInstall(ServerKind.PANEL_REMNAWAVE) }, enabled = !busy) { Text(tr("s4d38d12b9f")) }
            if (st?.nexoraInstalled != true) OutlinedButton(onClick = { onInstall(ServerKind.PANEL_NEXORA) }, enabled = !busy) { Text(tr("s20554844bb")) }
            if (st?.hiddifyInstalled != true) OutlinedButton(onClick = { onInstall(ServerKind.PANEL_HIDDIFY) }, enabled = !busy) { Text(tr("sa55966079d")) }
            if (st?.wdttInstalled != true) OutlinedButton(onClick = { onInstall(ServerKind.PANEL_WDTT) }, enabled = !busy) { Text(tr("s9de6bdd0ed")) }
            if (st?.adguardInstalled != true) OutlinedButton(onClick = { onInstall(ServerKind.PANEL_ADGUARD) }, enabled = !busy) { Text(tr("s8bb647b11d")) }
            if (!srv.hasServices) OutlinedButton(onClick = { pickPanel = true }, enabled = !busy) { Text(tr("s9550a53290")) }
        }
        if (pickPanel) {
            val panels = m.nodePanels(srv.id)
            AlertDialog(onDismissRequest = { pickPanel = false },
                title = { Text(tr("s231b432048")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (panels.isEmpty()) Text(tr("s8511ff3c01") +
                            tr("s9ca49e7533"), fontSize = 13.sp)
                        else {
                            Text(tr("s8e989b371e") +
                                tr("sb5af4e9500"), fontSize = 13.sp)
                            panels.forEach { main ->
                                OutlinedButton(onClick = { pickPanel = false; m.installNode(srv.id, main.id) }) { Text("${main.panel?.kind?.title} · ${main.name} (${main.host})") }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { pickPanel = false }) { Text(tr("s0ec753be8d")) } })
        }
        return
    }
    val kind = ServerKind.ofPanel(p.kind)
    val state = st?.takeIf { it.error == null }?.xuiState?.takeIf { it.isNotBlank() }
    Text(tr("sb30c413e3e") + (state?.let { tr("sed75108545") } ?: ""), fontSize = 12.sp,
        color = if (state == "active") Ok else MaterialTheme.colorScheme.onSurfaceVariant)
    PanelBody(c, srv, m, s, onAddUser)
    PanelBackupsSection(srv, m, s)
    ChipRow {
        OutlinedButton(onClick = { m.restartService(srv.id, kind) }, enabled = !busy) { Text(tr("s7ff2b51c23")) }
        TextButton(onClick = {
            onConfirm(Confirm(tr("s49852f86f6"), tr("sc1a675bfc1") +
                    tr("s6ab3ee26e6"),
                tr("s86ea33aef5")) { m.uninstallService(srv.id, kind) })
        }, enabled = !busy) { Text(tr("s2b14238589"), color = Danger) }
    }
}

/** Общее для панели на своём сервере и подключённой готовой: адрес, вход на сайт, пользователи. */
@Composable
private fun PanelBody(c: AppController, srv: MyServer, m: MyServersManager, s: MyServersUi, onAddUser: () -> Unit) {
    val p = srv.panel ?: return
    val busy = s.busy
    val ssh = srv.fingerprint.isNotBlank()
    val local = p.local && ssh
    val tunnel = s.tunnels[srv.id]
    var openWhenReady by remember { mutableStateOf(false) }
    // сайт панели внутри Hydra (0.8.2-a2): адрес открытого окна; в браузере — как раньше
    var inApp by remember { mutableStateOf<String?>(null) }
    var viaBrowser by remember { mutableStateOf(false) }
    var askLocal by remember { mutableStateOf<Boolean?>(null) }
    var createConn by remember { mutableStateOf(false) }
    val browser = { url: String ->
        if (p.password.isNotBlank()) { copySecret(p.password); c.toast(tr("s941659d78a")) }
        openUrl(url)
    }
    val open = { url: String ->
        if (!viaBrowser && PanelWebFx.available && PanelWebFx.start()) {
            if (url.contains("://127.0.0.1:")) runCatching { java.net.URL(url).port }.getOrNull()?.let { PanelWebFx.tunnelPorts += it }
            inApp = url
        } else browser(url)
        viaBrowser = false
    }
    // закрытая извне панель (0.8.1-rc2): сайт — через SSH-туннель; адрес туннеля приходит после подключения к серверу
    LaunchedEffect(tunnel, openWhenReady) { if (openWhenReady && tunnel != null) { openWhenReady = false; open(tunnel) } }
    SelectionContainer { Text(tr("s838970ab03") + (if (p.username.isNotBlank()) "\nЛогин: ${p.username}" else ""), fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
    if (local) Text(tr("s2993eff639") +
        if (XuiPanel.isHttps(p.baseUrl)) tr("s4358ba4e2b") + (if (p.fqdn.isNotBlank()) tr("saaee140914") else tr("s46a09ec521")) +
            tr("s068089ff16") else "",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
    // 0.8.7: домен панели из анкеты и срок сертификата Let's Encrypt (из последней проверки сервера; Remnawave — файлы в томе Caddy, срок не читается)
    if (p.fqdn.isNotBlank()) {
        val exp = s.status[srv.id]?.certExpiry ?: 0L
        Text(tr("s3645c95beb") + (if (exp > 0) tr("s422d7717bd") else "") +
            tr("sac7460a402") + (if (exp > 0 && exp - System.currentTimeMillis() < 20L * 24 * 3600 * 1000) tr("seeaa9b3f08") else ""),
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (tunnel != null) Text(tr("s014d631697"), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
    if (p.kind == ru.gidravpn.hydra.proservers.PanelKind.WDTT) {
        // 0.8.6-b: вход в админ-панель сервера WDTT — по токену; сертификат самоподписанный, его отпечаток сверяют при предупреждении браузера
        val (token, pin) = ru.gidravpn.hydra.proservers.WdttServerPanel.adminAccess(p)
        if (pin.isNotBlank()) Text(tr("sc28279f535"),
            fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        if (token.isNotBlank()) OutlinedButton(onClick = { copySecret(token); c.toast(tr("s6f812f4479")) }) { Text(tr("s0cc6b437ca")) }
    }
    // PasarGuard слушает только 127.0.0.1 сервера: http:// идёт внутри SSH-туннеля — предупреждение не нужно
    if (!XuiPanel.isHttps(p.baseUrl) && p.kind.hydraSiteAccess) {
        Text(tr("sa4c1586fde") +
            tr("sc4536246da"),
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // сертификат ставится по SSH — только у панели на своём сервере (у подключённой по токену SSH нет); с rc2 — у всех трёх
        if (ssh) OutlinedButton(onClick = { m.enablePanelHttps(srv.id) }, enabled = !busy) { Text(tr("s5e1984ec3d")) }
    }
    ChipRow {
        Button(onClick = {
            when {
                !local -> open(p.baseUrl)
                tunnel != null -> open(tunnel)
                else -> { openWhenReady = true; m.openPanelTunnel(srv.id) }
            }
        }, enabled = !(local && tunnel == null && busy)) { Text(tr("s3d7591a462")) }
        OutlinedButton(onClick = {
            viaBrowser = true
            when {
                !local -> open(p.baseUrl)
                tunnel != null -> open(tunnel)
                else -> { openWhenReady = true; m.openPanelTunnel(srv.id) }
            }
        }, enabled = !(local && tunnel == null && busy)) { Text(tr("s711069e542")) }
        if (p.password.isNotBlank()) OutlinedButton(onClick = { copySecret(p.password); c.toast(tr("sc2c865222d")) }) { Text(tr("s1d06afde02")) }
        if (tunnel != null) OutlinedButton(onClick = { m.closePanelTunnel(srv.id) }) { Text(tr("sce44c84e0c")) }
        if (ssh && p.kind.hydraSiteAccess) OutlinedButton(onClick = { askLocal = !p.local }, enabled = !busy) { Text(if (p.local) tr("s4fc1e39ec7") else tr("s793abdfb19")) }
        // пользователи через API: 3x-ui (токен), с rc2 — s-ui и x-ui (по SSH); у остальных — на сайте панели
        if (ru.gidravpn.hydra.proservers.OtherPanelUsers.supported(srv)) {
            OutlinedButton(onClick = { m.loadPanelClients(srv.id) }, enabled = !busy) { Text(tr("s0f0b8f55ed")) }
            OutlinedButton(onClick = onAddUser, enabled = !busy) { Text(tr("s1a5565a6ec")) }
        }
        if (ru.gidravpn.hydra.proservers.OtherPanelConnections.canCreate(srv)) OutlinedButton(onClick = { createConn = true }, enabled = !busy) { Text(tr("se99ba57c31")) }
    }
    if (!ru.gidravpn.hydra.proservers.OtherPanelUsers.supported(srv)) Text(tr("s795ae6d220"),
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    inApp?.let { url ->
        PanelWebWindow(p, srv.name, url, onFailed = { if (p.password.isNotBlank()) copySecret(p.password) }) {
            inApp = null
            if (url.contains("://127.0.0.1:")) m.closePanelTunnel(srv.id)
        }
    }
    if (createConn) {
        var type by remember { mutableStateOf(ru.gidravpn.hydra.proservers.XuiConnection.VLESS_GRPC_REALITY) }
        var port by remember { mutableStateOf((20000 + java.security.SecureRandom().nextInt(40000)).toString()) }
        var mask by remember { mutableStateOf(XuiPanel.RealityMask.VK) }
        var customDomain by remember { mutableStateOf("") }
        var node by remember { mutableStateOf<String?>(null) }
        val https = XuiPanel.isHttps(p.baseUrl)
        AlertDialog(onDismissRequest = { createConn = false },
            title = { Text(tr("s3ac2eb2a75")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("sb707929188"), fontSize = 13.sp)
                    ChipRow { ru.gidravpn.hydra.proservers.OtherPanelConnections.typesFor(p.kind).forEach { t -> FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.title) }) } }
                    if (p.kind == PanelKind.XUI3 && p.nodes.isNotEmpty()) ChipRow {
                        Text(tr("s3ca1e5ff75"), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                        FilterChip(selected = node == null, onClick = { node = null }, label = { Text(tr("sc7d4dda69a")) })
                        p.nodes.forEach { n -> FilterChip(selected = node == n.serverId, onClick = { node = n.serverId }, label = { Text(n.name) }) }
                    }
                    if (type.reality) {
                        ChipRow {
                            Text(tr("s685e71f826"), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                            XuiPanel.RealityMask.entries.forEach { r -> FilterChip(selected = mask == r, onClick = { mask = r }, label = { Text(if (r == XuiPanel.RealityMask.CUSTOM) tr("s133e85006a") else r.sni) }) }
                        }
                        if (mask == XuiPanel.RealityMask.CUSTOM) OutlinedTextField(customDomain, { customDomain = it.trim() }, singleLine = true,
                            label = { Text(tr("s133e85006a")) }, placeholder = { Text("example.com") },
                            supportingText = { Text(tr("s44a63017a4")) })
                    }
                    OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, singleLine = true, label = { Text(tr("s84543ec4ee")) })
                    if (type.udp) Text(tr("s362ac210c7"),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (type.needsCert && !https) Text(tr("sa41732cc90"), fontSize = 12.sp, color = Danger)
                }
            },
            confirmButton = { TextButton(enabled = (port.toIntOrNull() ?: 0) in 1..65535 && (!type.needsCert || https) &&
                (mask != XuiPanel.RealityMask.CUSTOM || XuiPanel.normalizeRealityDomain(customDomain) != null),
                onClick = { createConn = false; m.createPanelConnection(srv.id, type, port.toInt(), mask, node, customDomain) }) { Text(tr("s84370a2097")) } },
            dismissButton = { TextButton(onClick = { createConn = false }) { Text(tr("s0ec753be8d")) } })
    }
    askLocal?.let { close ->
        AlertDialog(onDismissRequest = { askLocal = null },
            title = { Text(if (close) tr("se78ec24d3a") else tr("s1d8ffe8713")) },
            text = { Text(if (close) tr("sdcd8459318")
                else tr("sa5f2f317cd")) },
            confirmButton = { TextButton(onClick = { askLocal = null; m.setPanelLocal(srv.id, close) }) { Text(if (close) tr("s4ae50d3073") else tr("s1259571a15")) } },
            dismissButton = { TextButton(onClick = { askLocal = null }) { Text(tr("s0ec753be8d")) } })
    }
    if (ssh && ru.gidravpn.hydra.proservers.PanelNodes.supports(p.kind)) PanelNodesSection(srv, m, s)
    // Панели без нод (s-ui, x-ui, WDTT): сказать прямо, чтобы кнопки «Добавить ноду» не искали
    else if (ssh && p.local) Text(tr("s396478db5a"),
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    s.panelClients[srv.id]?.let { emails ->
        if (emails.isEmpty()) Text(tr("se8f2dbea1a"), fontSize = 12.sp)
        emails.forEach { email ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("• $email", Modifier.width(200.dp), fontSize = 13.sp)
                OutlinedButton(onClick = { m.showPanelLinks(srv.id, email) }, enabled = !busy) { Text(tr("s046e475e5a")) }
                TextButton(onClick = { m.removePanelClient(srv.id, email) }, enabled = !busy) { Text(tr("s86ea33aef5"), color = Danger) }
            }
        }
    }
}

/**
 * Ноды панели (0.8.2-a4): список, «Добавить ноду» (второй сервер из «Моих серверов»), «Убрать». Подключения Hydra работают и на
 * ноде; у 3x-ui на новой ноде Hydra сразу создаёт подключение VLESS + gRPC + REALITY.
 */
@Composable
private fun PanelNodesSection(srv: MyServer, m: MyServersManager, s: MyServersUi) {
    val p = srv.panel ?: return
    var pick by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<ru.gidravpn.hydra.proservers.PanelNode?>(null) }
    Text(tr("sfea63eff37"), fontWeight = FontWeight.Medium, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    if (p.nodes.isEmpty()) Text(tr("s2cce22d97b"),
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    p.nodes.forEach { n ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("• ${n.name} — ${n.host}", Modifier.width(260.dp), fontSize = 13.sp)
            TextButton(onClick = { remove = n }, enabled = !s.busy) { Text(tr("s9c7449bfd1"), color = Danger) }
        }
    }
    OutlinedButton(onClick = { pick = true }, enabled = !s.busy) { Text(tr("se3efcedeb2")) }
    if (pick) {
        val list = m.nodeCandidates(srv.id)
        AlertDialog(onDismissRequest = { pick = false },
            title = { Text(tr("sdc91246ac2")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (list.isEmpty()) Text(tr("s52d72fd038"), fontSize = 13.sp)
                    else {
                        Text(tr("s7d97e65987"), fontSize = 13.sp)
                        ru.gidravpn.hydra.proservers.PanelNodes.planPreview(p.kind, srv.name).forEach { Text("• ${it.title}", fontSize = 12.sp) }
                        list.forEach { cand -> OutlinedButton(onClick = { pick = false; m.addPanelNode(srv.id, cand.id) }) { Text("${cand.name} (${cand.host})") } }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pick = false }) { Text(tr("s0ec753be8d")) } })
    }
    remove?.let { n ->
        AlertDialog(onDismissRequest = { remove = null },
            title = { Text(tr("s25a804ba96")) },
            text = { Text(tr("s5f98d91fc7")) },
            confirmButton = { TextButton(onClick = { remove = null; m.removePanelNode(srv.id, n.serverId) }) { Text(tr("s9c7449bfd1"), color = Danger) } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text(tr("s0ec753be8d")) } })
    }
}

/**
 * Восстановление базы панели из копии (0.8.2-rc2, A3): копии лежат в `/root/hydra-backups` (Hydra делает их перед удалением и
 * очисткой сервера). Выбор копии → подтверждение → Hydra проверяет копию, сохраняет текущую базу и подменяет её.
 */
@Composable
private fun PanelBackupsSection(srv: MyServer, m: MyServersManager, s: MyServersUi) {
    val p = srv.panel ?: return
    if (srv.fingerprint.isBlank() || !ru.gidravpn.hydra.proservers.PanelBackups.supports(p.kind)) return
    var open by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf<ru.gidravpn.hydra.proservers.PanelBackups.Backup?>(null) }
    OutlinedButton(onClick = { open = true; m.loadBackups(srv.id) }, enabled = !s.busy) { Text(tr("s8bde9383d7")) }
    if (open) {
        val list = s.backups[srv.id]
        AlertDialog(onDismissRequest = { open = false },
            title = { Text(tr("se9d5ab7540")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when {
                        list == null -> Text(tr("s51dac5bb50"), fontSize = 13.sp)
                        list.isEmpty() -> Text(tr("s52acd032af"), fontSize = 13.sp)
                        else -> {
                            Text(tr("sdeb82d7b55"), fontSize = 13.sp)
                            list.forEach { b -> OutlinedButton(onClick = { open = false; pick = b }) { Text(b.title) } }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(tr("s4ae50d3073")) } })
    }
    pick?.let { b ->
        AlertDialog(onDismissRequest = { pick = null },
            title = { Text(tr("s80b768d666")) },
            text = { Text(tr("s69cfaaec80")) },
            confirmButton = { TextButton(onClick = { pick = null; m.restoreBackup(srv.id, b.file) }) { Text(tr("s29f3b29df0"), color = Danger) } },
            dismissButton = { TextButton(onClick = { pick = null }) { Text(tr("s0ec753be8d")) } })
    }
}

/** Готовая панель, подключённая по адресу и токену (без SSH): только API панели. */
@Composable
private fun PanelOnlyCard(c: AppController, srv: MyServer, m: MyServersManager, s: MyServersUi, onAddUser: () -> Unit, onConfirm: (Confirm) -> Unit) {
    val st = s.status[srv.id]
    val mine = s.opServer == srv.id
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(srv.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                StatusChip(st)
            }
            Text(tr("sd57b79705b"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PanelBody(c, srv, m, s, onAddUser)
            if (mine && s.busy) Busy(s.progress.ifBlank { tr("s5e61e8aa29") })
            if (mine && s.error != null) ErrorBox(s.error!!)
            ChipRow {
                OutlinedButton(onClick = { m.refresh(srv.id) }, enabled = !s.busy) { Text(tr("s52dec92eda")) }
                TextButton(onClick = {
                    onConfirm(Confirm(tr("s7bd84bcfbc"), tr("sa5619e6206"), tr("s9c7449bfd1")) { m.forget(srv.id) })
                }, enabled = !s.busy) { Text(tr("sec2c11cdfd")) }
            }
        }
    }
}

/** «У меня уже есть панель» (0.8.1-a): адрес и токен доступа 3x-ui — без установки и без входа на сервер. */
@Composable
private fun ConnectPanelDialog(onClose: () -> Unit, onOk: (name: String, address: String, token: String) -> Unit) {
    var name by remember { mutableStateOf(tr("s196c2d6502")) }
    var address by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    val plain = address.isNotBlank() && !XuiPanel.isHttps(XuiPanel.normalizeUrl(address).orEmpty())
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr("s722de7713a")) },
        text = {
            Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("s2a46cbd3b0"), fontSize = 13.sp)
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(tr("s3de49828e8")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(address, { address = it }, singleLine = true, label = { Text(tr("s609581d9d2")) },
                    placeholder = { Text(tr("sb62310a512")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(token, { token = it }, singleLine = true, label = { Text(tr("s2dcc40c473")) },
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Text(tr("s75b3236d51"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (plain) Text(tr("s1433bf8b51"), fontSize = 12.sp, color = Danger)
            }
        },
        confirmButton = { TextButton(enabled = address.isNotBlank() && token.isNotBlank(), onClick = { onOk(name, address, token) }) { Text(tr("s124298ec71")) } },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("s0ec753be8d")) } },
    )
}

private val MASK_RU = tr("sf239337536") +
    tr("s792cf34161")
private val MASK_FOREIGN = tr("s120ba06def")

/** Пароль панели в буфер на 30 секунд: потом очищается, если там всё ещё он. */
private fun copySecret(text: String) {
    setClipboard(text)
    kotlin.concurrent.thread(isDaemon = true, name = "clipboard-clear") {
        Thread.sleep(30_000)
        if (runCatching { clipboard() }.getOrNull() == text) setClipboard("")
    }
}

@Composable
private fun InstallForm(kind: ServerKind, busy: Boolean, onCancel: () -> Unit, onNext: (ServiceForm) -> Unit) {
    var gen by remember { mutableStateOf(AwgGeneration.V2_0) }
    var awgPort by remember { mutableStateOf("51820") }
    var openFw by remember { mutableStateOf(false) }
    var channel by remember { mutableStateOf("hydra") }
    var yandex by remember { mutableStateOf("") }
    var mailru by remember { mutableStateOf("") }
    var accessPort by remember { mutableStateOf("443") }
    var sslIp by remember { mutableStateOf(true) }
    var mask by remember { mutableStateOf(XuiPanel.RealityMask.VK) }
    var customDomain by remember { mutableStateOf("") }
    var transport by remember { mutableStateOf(XuiPanel.Transport.GRPC) }
    var slipDomain by remember { mutableStateOf("") }
    var slipSocks by remember { mutableStateOf(ru.gidravpn.hydra.proservers.SlipstreamServerSpec.DEFAULT_SOCKS_PORT.toString()) }
    // 0.8.7: домен панели — сертификат Let's Encrypt на него (кроме WDTT: там админ-панель защищена токеном и закреплённым отпечатком)
    var fqdn by remember { mutableStateOf("") }
    var publicSite by remember { mutableStateOf(false) }
    val domainField = kind.panel?.let { PanelCert.supports(it) } == true
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(when (kind) { ServerKind.AMNEZIAWG -> tr("s7c212b7719"); ServerKind.OPENFLUX -> tr("sbae04f6f09"); ServerKind.SLIPSTREAM -> tr("sd9d5f79de2"); ServerKind.ADGUARD_TLS -> "Свой домен и сертификат для AdGuard Home"; else -> tr("s02b5810e07") }, fontWeight = FontWeight.SemiBold)
            if (kind == ServerKind.PANEL_SUI || kind == ServerKind.PANEL_XUI) {
                Text(tr("s9bb6a470b6"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(sslIp, { sslIp = it }); Text(tr("s97d1208d2c"), fontSize = 13.sp)
                }
            }
            if (kind == ServerKind.PANEL_REMNAWAVE) {
                Text(tr("sde765fdab4") +
                    tr("s9289410b12"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (kind == ServerKind.PANEL_PASARGUARD) {
                Text(tr("s96812a1fe4") +
                    tr("s02772c55d5"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (kind == ServerKind.PANEL_HIDDIFY) {
                Text(tr("s814bdaedd8") +
                    tr("s1db3afe9f9"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (kind == ServerKind.PANEL_WDTT) {
                Text(tr("s656c554683") +
                    tr("s0e057c6523") +
                    tr("sb544c36966"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (kind == ServerKind.PANEL_ADGUARD) {
                Text(tr("s9b3583f4bf") +
                    tr("sc85bc5dd34") +
                    tr("s1c51785560"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (kind == ServerKind.SLIPSTREAM) {
                Text(tr("s2cb52cb1d3") +
                    tr("sa0ffaf3889") +
                    tr("sde33c4b458"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (kind == ServerKind.PANEL_3XUI) {
                Text(tr("s610be08a8f") +
                    tr("s8ae7fce03b"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(accessPort, { accessPort = it.filter(Char::isDigit).take(5) }, Modifier.width(220.dp), singleLine = true, label = { Text(tr("se7af70c4a9")) })
                ChipRow {
                    Text(tr("s14e275e442"), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    XuiPanel.Transport.entries.forEach { t -> FilterChip(selected = transport == t, onClick = { transport = t }, label = { Text(if (t == XuiPanel.Transport.GRPC) tr("sfaf48babf5") else t.title) }) }
                }
                ChipRow {
                    Text(tr("s685e71f826"), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    XuiPanel.RealityMask.entries.forEach { r -> FilterChip(selected = mask == r, onClick = { mask = r }, label = { Text(if (r == XuiPanel.RealityMask.CUSTOM) tr("s133e85006a") else r.sni) }) }
                }
                if (mask == XuiPanel.RealityMask.CUSTOM) OutlinedTextField(customDomain, { customDomain = it.trim() }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(tr("s133e85006a")) }, placeholder = { Text("example.com") }, supportingText = { Text(tr("sa039abd75c")) })
                else Text(if (mask == XuiPanel.RealityMask.GITHUB) MASK_FOREIGN else MASK_RU, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(sslIp, { sslIp = it }); Text(tr("sdf15a90588"), fontSize = 13.sp)
                }
            } else if (kind == ServerKind.AMNEZIAWG) {
                ChipRow {
                    Text(tr("seb707b0c73"), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    AwgGeneration.entries.forEach { g -> FilterChip(selected = gen == g, onClick = { gen = g }, label = { Text(if (g == AwgGeneration.V2_0) tr("sea7ecc4c26") else g.label) }) }
                }
                Text(genHint(gen), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(awgPort, { awgPort = it.filter(Char::isDigit).take(5) }, Modifier.width(160.dp), singleLine = true, label = { Text(tr("s30bfb8bf12")) })
            } else if (kind == ServerKind.OPENFLUX) {
                Text(tr("s07ec0143a2"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(channel, { channel = it.lowercase().filter { ch -> ch.isLetterOrDigit() || ch == '-' }.take(31) }, Modifier.width(260.dp), singleLine = true, label = { Text(tr("s612d14bf18")) })
                OutlinedTextField(yandex, { yandex = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s7ff7c2c7c3")) })
                OutlinedTextField(mailru, { mailru = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s06833752da")) })
            } else if (kind == ServerKind.SLIPSTREAM) {
                OutlinedTextField(slipDomain, { slipDomain = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s46b485092a")) },
                    placeholder = { Text("tunnel.example.com") }, supportingText = { Text(tr("s8759928990")) })
                OutlinedTextField(slipSocks, { slipSocks = it.filter(Char::isDigit).take(5) }, Modifier.width(200.dp), singleLine = true, label = { Text(tr("sdca5c315a6")) })
            }
            if (domainField) {
                // 0.8.7: подсказка честная — A-запись и порт 80 (HTTP-01); DNS-01 через токен Cloudflare не поддерживается;
                // что именно произойдёт с доменом — те же фразы, что и в предпросмотре плана (FriendlyText.planSentences)
                OutlinedTextField(fqdn, { fqdn = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("s08110d0291")) },
                    placeholder = { Text("panel.example.com") },
                    supportingText = { Text(if (Fqdn.valid(fqdn)) Fqdn.HINT else Fqdn.INVALID, fontSize = 12.sp) },
                    isError = !Fqdn.valid(fqdn))
                Text(tr("s13c5a30622") +
                    (FriendlyText.planSentences(kind, openFw, Strings.lang, fqdn = fqdn.ifBlank { "panel.example.com" }).lastOrNull() ?: "") +
                    tr("sc33c514c5b") +
                    tr("se400ca2c80"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (kind == ServerKind.PANEL_REMNAWAVE && fqdn.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(publicSite, { publicSite = it }); Text(tr("s277d98bf6b"), fontSize = 13.sp)
                    }
                }
                if (kind == ServerKind.PANEL_ADGUARD && fqdn.isNotBlank()) {
                    Text(tr("s43af58a41e"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(openFw, { openFw = it }); Text(tr("sd6d34efce5"), fontSize = 13.sp)
            }
            val aport = awgPort.toIntOrNull() ?: 0
            val ok = when (kind) {
                ServerKind.AMNEZIAWG -> aport in 1024..65535
                ServerKind.OPENFLUX -> OfxNodeSpec.validChannel(channel)
                ServerKind.PANEL_3XUI -> (accessPort.toIntOrNull() ?: 0) in 1..65535 && (mask != XuiPanel.RealityMask.CUSTOM || XuiPanel.normalizeRealityDomain(customDomain) != null) && Fqdn.valid(fqdn)
                // 0.8.7: домен панели, если указан, должен быть корректным — иначе кнопка неактивна
                ServerKind.PANEL_SUI, ServerKind.PANEL_XUI, ServerKind.PANEL_PASARGUARD, ServerKind.PANEL_REMNAWAVE, ServerKind.PANEL_NEXORA, ServerKind.PANEL_HIDDIFY, ServerKind.PANEL_WDTT, ServerKind.PANEL_ADGUARD -> Fqdn.valid(fqdn)
                // 0.8.6: та же проверка, что и в плане установки (домен + порт SOCKS5)
                ServerKind.SLIPSTREAM -> runCatching { ru.gidravpn.hydra.proservers.SlipstreamServerSpec.create(slipDomain, slipSocks.toIntOrNull() ?: 0) }.isSuccess
                ServerKind.ADGUARD_TLS -> true
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = ok && !busy, onClick = { onNext(ServiceForm(kind, gen, aport, openFw, channel, yandex, mailru, accessPort = accessPort.toIntOrNull() ?: 443, sslIp = sslIp, mask = mask, transport = transport, customDomain = customDomain,
                    slipstreamDomain = slipDomain, slipstreamSocksPort = slipSocks.toIntOrNull() ?: ru.gidravpn.hydra.proservers.SlipstreamServerSpec.DEFAULT_SOCKS_PORT,
                    fqdn = if (domainField) fqdn else "", publicSite = publicSite && domainField)) }) { Text(tr("s3d8a08a17f")) }
                TextButton(onClick = onCancel) { Text(tr("s0ec753be8d")) }
            }
        }
    }
}

@Composable
private fun InstallPanel(i: ru.gidravpn.hydra.proservers.InstallUi, s: MyServersUi, m: MyServersManager, onClose: () -> Unit) {
    var details by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(when (i.form.kind) {
                ServerKind.AMNEZIAWG -> tr("s0700b851dc")
                ServerKind.OPENFLUX -> tr("s8a49ee5def")
                ServerKind.SLIPSTREAM -> tr("sd9d5f79de2")
                ServerKind.ADGUARD_TLS -> "Свой домен и сертификат для AdGuard Home"
                else -> tr("s1306707115")
            }, fontWeight = FontWeight.SemiBold)
            when (i.stage) {
                InstallStage.CHECKING -> Busy(s.progress.ifBlank { tr("sc497e683f2") })
                InstallStage.READY -> {
                    i.preflight?.let { pre ->
                        FriendlyText.checklist(pre, Strings.lang).forEach { item ->
                            Text((if (item.ok) "✓ " else "✗ ") + item.title, color = if (item.ok) Ok else Danger, fontSize = 13.sp)
                            if (!item.ok) Text(item.help, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp))
                        }
                    }
                    Text(tr("s6f8212ca52"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    FriendlyText.planSentences(i.form.kind, i.form.openFirewall, Strings.lang, https = i.form.sslIp, fqdn = i.form.fqdn).forEachIndexed { n, t -> Text("${n + 1}. $t", fontSize = 13.sp) }
                    TextButton(onClick = { details = !details }) { Text(if (details) tr("s96b64a24aa") else tr("s8ea5fcca20")) }
                    if (details) SelectionContainer {
                        Column {
                            i.plan.forEachIndexed { n, st ->
                                Text("${n + 1}. ${st.title}", fontSize = 12.sp)
                                (st.command ?: st.upload?.let { tr("sf4bff8c7f5") })?.let { Text("   $it", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { m.runInstall() }, enabled = i.preflight?.ok == true && !s.busy) { Text(tr("sce88d35b18")) }
                        TextButton(onClick = onClose) { Text(tr("s0ec753be8d")) }
                    }
                }
                InstallStage.RUNNING -> {
                    Busy(s.progress)
                    LogBox(s.log)
                    OutlinedButton(onClick = { m.stop() }) { Text(tr("sd4f447c130")) }
                }
                InstallStage.DONE -> {
                    Text(if (i.form.kind == ServerKind.ADGUARD_TLS) "Готово: сертификат выпущен и продлевается сам — адреса DoH/DoT на карточке сервера (кнопка «Проверить»)."
                        else if (i.form.kind.panel != null && i.form.kind != ServerKind.PANEL_3XUI) tr("s67e1825a03")
                        else tr("s3ec46681cf"), color = Ok, fontSize = 13.sp)
                    LogBox(s.log)
                    Button(onClick = onClose) { Text(tr("s4ae50d3073")) }
                }
                InstallStage.FAILED -> {
                    s.error?.let { ErrorBox(it) }
                    LogBox(s.log)
                    Button(onClick = onClose) { Text(tr("s4ae50d3073")) }
                }
            }
            if (i.stage == InstallStage.CHECKING || i.stage == InstallStage.READY) s.error?.let { ErrorBox(it) }
        }
    }
}

/** Форма «Свой домен и сертификат» для AdGuard Home: отдельный шаг после установки панели (0.8.7). */
@Composable
private fun AdGuardTlsForm(busy: Boolean, onCancel: () -> Unit, onNext: (ServiceForm) -> Unit) {
    var hosts by remember { mutableStateOf("") }
    var method by remember { mutableStateOf(AdGuardTls.METHOD_HTTP) }
    var token by remember { mutableStateOf("") }
    var doh by remember { mutableStateOf(false) }
    var dot by remember { mutableStateOf(true) }
    var doq by remember { mutableStateOf(false) }
    var openWeb by remember { mutableStateOf(false) }
    val list = hosts.split(',', ' ', ';', '\n').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    val hostsOk = list.isNotEmpty() && list.size <= AdGuardTls.MAX_HOSTS && list.distinct().size == list.size && list.all(AdGuardTls::validHost)
    val methodOk = method == AdGuardTls.METHOD_HTTP || (method == AdGuardTls.METHOD_CLOUDFLARE && AdGuardTls.validToken(token))
    val ok = hostsOk && methodOk && (doh || dot || doq) && (!openWeb || doh)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Свой домен и сертификат для AdGuard Home", fontWeight = FontWeight.SemiBold)
            Text("Hydra выпустит настоящий сертификат Let's Encrypt для вашего домена и включит выбранные службы шифрованного DNS (DoH, DoT, DNS-over-QUIC). " +
                "Домен должен уже указывать на этот сервер, AdGuard Home должна быть установлена. Секреты хранятся на сервере файлами с правами только для root; продление — автоматически раз в сутки.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(hosts, { hosts = it.lowercase() }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Домены (через запятую, до ${AdGuardTls.MAX_HOSTS})") }, placeholder = { Text("dns.example.com") },
                supportingText = { Text("Первый домен — основной, он же в адресах DoH и DoT. без https:// и порта") },
                isError = hosts.isNotBlank() && !hostsOk)
            Text("Способ проверки домена:", fontSize = 13.sp)
            ChipRow {
                FilterChip(selected = method == AdGuardTls.METHOD_HTTP, onClick = { method = AdGuardTls.METHOD_HTTP }, label = { Text("Через сайт (HTTP-01)") })
                FilterChip(selected = method == AdGuardTls.METHOD_CLOUDFLARE, onClick = { method = AdGuardTls.METHOD_CLOUDFLARE }, label = { Text("Cloudflare (DNS-01)") })
            }
            Text(if (method == AdGuardTls.METHOD_CLOUDFLARE)
                "Нужен токен Cloudflare с правами Zone:Read и DNS:Edit для этого домена — он сохранится на сервере файлом 0600 и используется для продления."
                else "Порт 80 должен быть доступен из интернета (файрвол сервера и облачный файрвол).",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (method == AdGuardTls.METHOD_CLOUDFLARE)
                OutlinedTextField(token, { token = it.trim() }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Токен Cloudflare") }, isError = token.isNotBlank() && !AdGuardTls.validToken(token))
            Text("Какие службы включить:", fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(doh, { doh = it }); Text("DoH — https://$hosts/dns-query (443/tcp)", fontSize = 13.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(dot, { dot = it }); Text("DoT — tls://$hosts (853/tcp)", fontSize = 13.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(doq, { doq = it }); Text("DNS-over-QUIC (853/udp)", fontSize = 13.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(openWeb, { openWeb = it }); Text("DoH на всех адресах сервера (иначе — только через туннель Hydra; требует ufw или firewalld)", fontSize = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = ok && !busy, onClick = {
                    onNext(ServiceForm(ServerKind.ADGUARD_TLS, tlsHosts = hosts, tlsMethod = method,
                        tlsCloudflareToken = token, tlsDoh = doh, tlsDot = dot, tlsDoq = doq, tlsOpenWeb = openWeb))
                }) { Text(tr("s3d8a08a17f")) }
                TextButton(onClick = onCancel) { Text(tr("s0ec753be8d")) }
            }
        }
    }
}

/** Адреса и откат для настроенного «Своего домена» на карточке сервера. */
@Composable
private fun AdGuardTlsSection(srv: MyServer, st: ServerStatus?, m: MyServersManager, s: MyServersUi, onConfirm: (Confirm) -> Unit, onInstall: () -> Unit) {
    val ep = st?.adguardTls
    Text("Свой домен и сертификат AdGuard Home", fontWeight = FontWeight.SemiBold)
    if (ep?.configured != true) {
        Text("Не настроен. Можно выпустить настоящий сертификат Let's Encrypt на свой домен и включить шифрованный DNS (DoH, DoT, DNS-over-QUIC).",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (srv.panel?.kind == PanelKind.ADGUARD)
            OutlinedButton(onClick = onInstall, enabled = !s.busy) { Text("Настроить свой домен") }
        return
    }
    SelectionContainer {
        Column {
            ep.dohUrl?.let { Text("DoH: $it", fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
            ep.dotUrl?.let { Text("DoT: $it", fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
        }
    }
    ChipRow {
        ep.dohUrl?.let { OutlinedButton(onClick = { copySecret(it) }) { Text("Скопировать DoH") } }
        ep.dotUrl?.let { OutlinedButton(onClick = { copySecret(it) }) { Text("Скопировать DoT") } }
        TextButton(onClick = {
            onConfirm(Confirm("Убрать свой домен и сертификат AdGuard Home с «${srv.name}»?",
                "Сертификат, ключи ACME и таймер продления будут удалены, порты шифрованного DNS закроются, если их открывала Hydra. Сам AdGuard Home и обычный DNS продолжат работать.",
                tr("s86ea33aef5")) { m.uninstallService(srv.id, ServerKind.ADGUARD_TLS) })
        }, enabled = !s.busy) { Text("Убрать сертификат", color = Danger) }
    }
}

@Composable
private fun StatusChip(st: ServerStatus?) {
    val (text, color) = when {
        st == null -> tr("s35d45c3776") to MaterialTheme.colorScheme.onSurfaceVariant
        st.error != null -> tr("sfe81cd4e60") to Danger
        else -> tr("sabb33556ec") to Ok
    }
    Text(text, fontSize = 12.sp, color = color)
}

@Composable
private fun Busy(text: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text(text, fontSize = 13.sp)
}

@Composable
private fun ErrorBox(raw: String) {
    val f = FriendlyText.explain(raw, Strings.lang)
    var details by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Danger.copy(alpha = 0.08f))) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(f.title, color = Danger, fontWeight = FontWeight.SemiBold)
            Text(f.advice, fontSize = 13.sp)
            Row {
                TextButton(onClick = { details = !details }) { Text(if (details) tr("s33a1559451") else tr("sed2f45185b")) }
                TextButton(onClick = { setClipboard(f.raw) }) { Text(tr("sd4991ece43")) }
            }
            if (details) SelectionContainer { Text(f.raw, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
        }
    }
}

private fun genHint(g: AwgGeneration) = when (g) {
    AwgGeneration.V1_0 -> tr("sb2b2dabb1e")
    AwgGeneration.V1_5 -> tr("s4d769d086b")
    AwgGeneration.V2_0 -> tr("s9279bfa9e4")
    AwgGeneration.V3 -> tr("sea6e57684e")
}

internal fun uptime(sec: Long): String = when {
    sec >= 86_400 -> tr("sdc68b1efec")
    sec >= 3600 -> tr("sd27b9a8952")
    else -> tr("s6e93689683")
}

internal fun peerLine(handshake: Long, rx: Long, tx: Long): String {
    if (handshake <= 0) return tr("s13eb72c5ab")
    val ago = (System.currentTimeMillis() / 1000 - handshake).coerceAtLeast(0)
    val t = when { ago < 180 -> tr("sabb33556ec"); ago < 3600 -> tr("sd59ef09bbe"); ago < 86_400 -> tr("s2dac2a95e0"); else -> tr("s1b3c389fdd") }
    return tr("s9a33a26779")
}

@Composable
private fun LogBox(lines: List<String>) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        SelectionContainer {
            Column(Modifier.padding(8.dp).heightIn(max = 180.dp).verticalScroll(rememberScrollState(Int.MAX_VALUE))) {
                lines.takeLast(200).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
            }
        }
    }
}

@Composable
private fun LoginDialog(
    title: String, user: String, host: String, port: Int, error: String?, rememberDefault: Boolean, editUser: Boolean,
    onCancel: () -> Unit, onOk: (SshTarget, Boolean) -> Unit,
) {
    var u by remember { mutableStateOf(user) }
    var password by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(rememberDefault) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { Text(it, color = Danger, fontSize = 13.sp) }
                Text(tr("s9d3d073d09"), fontSize = 12.sp)
                if (editUser) OutlinedTextField(u, { u = it.trim() }, singleLine = true, label = { Text(tr("s51aff18539")) })
                OutlinedTextField(password, { password = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text(tr("s14f7c63cc1")) })
                OutlinedTextField(key, { key = it }, Modifier.height(80.dp), label = { Text(tr("s440ec2b7bc")) })
                if (key.isNotBlank()) OutlinedTextField(passphrase, { passphrase = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text(tr("s7b65f56928")) })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(remember, { remember = it }); Text(tr("s14444dcf7d"), fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = password.isNotEmpty() || key.isNotBlank(), onClick = {
                onOk(SshTarget(host, port, u.ifBlank { user }, password.takeIf { key.isBlank() && it.isNotEmpty() }, key.takeIf { it.isNotBlank() },
                    passphrase.takeIf { key.isNotBlank() && it.isNotEmpty() }), remember)
            }) { Text(tr("s939e95a11d")) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(tr("s0ec753be8d")) } },
    )
}