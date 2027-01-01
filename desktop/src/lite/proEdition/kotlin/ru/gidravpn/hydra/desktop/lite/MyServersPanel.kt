package ru.gidravpn.hydra.desktop.lite

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.i18n.Strings
import ru.gidravpn.hydra.proservers.UiLang
import ru.gidravpn.hydra.proservers.AwgGeneration
import ru.gidravpn.hydra.proservers.FriendlyText
import ru.gidravpn.hydra.proservers.InstallStage
import ru.gidravpn.hydra.proservers.MyServer
import ru.gidravpn.hydra.proservers.MyServersUi
import ru.gidravpn.hydra.proservers.OfxNodeSpec
import ru.gidravpn.hydra.proservers.PanelNodes
import ru.gidravpn.hydra.proservers.ServerForm
import ru.gidravpn.hydra.proservers.ServerKind
import ru.gidravpn.hydra.proservers.ServiceForm
import ru.gidravpn.hydra.proservers.SshTarget
import ru.gidravpn.hydra.proservers.Stage
import ru.gidravpn.hydra.proservers.UiLang as ProUiLang
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.SwingUtilities

/** «Мои серверы» в Classic: только Swing и общий MyServersManager, без Compose/JavaFX. */
internal class MyServersPanel(private val c: AppController, scope: CoroutineScope) : JPanel(BorderLayout()), Renderable {
    private val m = c.myServers
    private val content = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS) }
    private var app: UiState? = null
    private var state = MyServersUi()
    private var loginShown: String? = null
    private var shownConfig: String? = null
    private var openWhenReady: String? = null

    init {
        add(JScrollPane(JPanel(BorderLayout()).apply { add(content, BorderLayout.NORTH) }).apply {
            border = BorderFactory.createEmptyBorder()
            verticalScrollBar.unitIncrement = 16
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        }, BorderLayout.CENTER)
        scope.launch(Dispatchers.Swing) { m.ui.collect { state = it; rebuild(); dialogs(); openReadyTunnel() } }
    }

    override fun render(ui: UiState) {
        val old = app
        app = ui
        if (old?.data?.myServers != ui.data.myServers) rebuild()
    }

    private fun rebuild() {
        val servers = app?.data?.myServers.orEmpty()
        content.removeAll()
        content.add(column(
            row(button(tr("s1feff61693")) { addServer() }, button(tr("s8799dc0c6e")) { connectPanel() }),
            note(tr("s61f1a15edc")),
            gap = 8,
        ).apply { border = BorderFactory.createEmptyBorder(12, 14, 6, 14) })
        if (state.stage != Stage.IDLE && state.opServer == null) content.add(section(tr("s1568da76bb"), wizard()))
        if (servers.isEmpty() && state.stage == Stage.IDLE) content.add(note(tr("sfc547dc09d")))
        servers.forEach { content.add(serverCard(it)) }
        state.error?.takeIf { state.opServer == null && state.stage == Stage.IDLE }?.let { content.add(errorArea(it)) }
        content.revalidate()
        content.repaint()
    }

    private fun wizard(): Component = when (state.stage) {
        Stage.CONFIRM_FINGERPRINT -> column(
            note(tr("s0ff4b54188")),
            JTextArea(state.fingerprint).apply { isEditable = false; lineWrap = true },
            if (state.previousFingerprint.isBlank()) JLabel("") else note(t("s5180e83608", "ВНИМАНИЕ: отпечаток изменился! Раньше: {0}", state.previousFingerprint), Danger),
            row(button(tr("s742ed097d8")) { m.confirmFingerprint() }, button(tr("s0ec753be8d")) { m.reset() }),
        )
        Stage.DONE -> column(note(state.progress), button(tr("s398c7d4f7b")) { m.reset() })
        else -> column(note(state.progress.ifBlank { state.error.orEmpty() }), button(tr("s4ae50d3073")) { m.reset() })
    }

    private fun serverCard(srv: MyServer): Component {
        val st = state.status[srv.id]
        val busy = state.busy
        val parts = mutableListOf<Component>()
        parts += row(bold(srv.name), JLabel(if (st?.error != null) tr("sfe81cd4e60") else if (st != null) tr("sabb33556ec") else tr("sc592c9063a")))
        parts += note("${srv.sshUser}@${srv.host}:${srv.sshPort}" + (srv.nodeOf?.let { t("sd87ff2429c", " · нода {0} панели «{1}»", it.kind.title, it.mainName) }.orEmpty()))
        st?.takeIf { it.error == null && it.uptimeSec > 0 }?.let { parts += note(t("sf1e18f3044", "Нагрузка {0} · память {1} · диск {2}", it.load, it.mem, it.disk)) }
        parts += row(
            button(tr("s52dec92eda")) { m.refresh(srv.id) }.apply { isEnabled = !busy },
            button(tr("sce88d35b18")) { install(srv) }.apply { isEnabled = !busy && srv.nodeOf == null && !srv.panelOnly },
            button(tr("s9550a53290")) { installNode(srv) }.apply { isEnabled = !busy && !srv.hasServices && srv.nodeOf == null && !srv.panelOnly },
            button(tr("s2d71ae4cc5")) { login(srv) }.apply { isEnabled = !busy && !srv.panelOnly },
        )
        srv.awg?.let { awg ->
            parts += note(t("s0bc39dc961", "AmneziaWG {0} · UDP {1} · устройств: {2}", awg.generation.label, awg.port, srv.clients.size))
            parts += row(button(tr("s8c5bfa4afa")) { addClient(srv) }.apply { isEnabled = !busy },
                button(tr("sc90e94ae31")) { m.restartService(srv.id, ServerKind.AMNEZIAWG) }.apply { isEnabled = !busy })
            srv.clients.forEach { cl -> parts += row(JLabel("• ${cl.name} · ${cl.address}"),
                button(tr("s63fb280fd3")) { m.clientConf(srv.id, cl.name)?.let { m.showConf(cl.name, it) } }.apply { isEnabled = cl.privateKey.isNotBlank() }) }
        }
        srv.ofx?.let { ofx ->
            parts += note(t("sdff12a1b4b", "OpenFlux · канал {0} · TCP {1}", ofx.channel, ofx.port))
            parts += row(button(tr("s046e475e5a")) { m.ofxLink(srv.id)?.let { m.showConf(srv.name, it) } },
                button(tr("sc8d9229fa7")) { m.restartService(srv.id, ServerKind.OPENFLUX) }.apply { isEnabled = !busy })
        }
        srv.panel?.let { p ->
            parts += note(t("s8bb005f913", "Панель {0} {1} · {2}", p.kind.title, p.version, p.baseUrl))
            parts += row(button(tr("s3d7591a462")) { openPanel(srv) },
                button(tr("s1a5565a6ec")) { addPanelUser(srv) }.apply { isEnabled = !busy },
                button(tr("s0f0b8f55ed")) { m.loadPanelClients(srv.id) }.apply { isEnabled = !busy },
                button(tr("s2a985b0748")) { attachNode(srv) }.apply { isEnabled = !busy && srv.fingerprint.isNotBlank() && PanelNodes.supports(p.kind) })
            p.nodes.forEach { n -> parts += row(JLabel(t("s8be440f0c4", "• нода {0} ({1})", n.name, n.host)), button(tr("s9c7449bfd1")) {
                if (confirmDelete(t("sf3073819b6", "Убрать ноду «{0}» и удалить её службы?", n.name))) m.removePanelNode(srv.id, n.serverId)
            }.apply { isEnabled = !busy }) }
            state.panelClients[srv.id]?.forEach { email -> parts += row(JLabel("• $email"), button(tr("s046e475e5a")) { m.showPanelLinks(srv.id, email) }) }
        }
        if (srv.broken) parts += note(tr("s1ec34ba854"), Danger)
        val install = state.install?.takeIf { it.serverId == srv.id }
        if (install != null) parts += installPanel(install)
        if (state.opServer == srv.id) {
            if (busy && install == null) parts += note(state.progress)
            state.error?.takeIf { install == null }?.let { parts += errorArea(it) }
            if (state.log.isNotEmpty() && install == null) parts += logArea(state.log)
        }
        parts += row(button(tr("s942438813d")) {
            if (confirmDelete(t("s4ed61ce536", "Перезагрузить сервер «{0}»?", srv.name))) m.reboot(srv.id)
        }.apply { isEnabled = !busy && !srv.panelOnly }, button(tr("sd93b3beadf")) {
            if (confirmDelete(tr("s2556be3ed0"))) m.wipe(srv.id)
        }.apply { isEnabled = !busy && !srv.panelOnly; foreground = Danger }, button(tr("sec2c11cdfd")) {
            if (confirmDelete(tr("sca24de1b45"))) m.forget(srv.id)
        }.apply { isEnabled = !busy })
        return section(srv.name, *parts.toTypedArray()).apply {
            alignmentX = Component.LEFT_ALIGNMENT
            maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
            border = BorderFactory.createCompoundBorder(BorderFactory.createEmptyBorder(4, 12, 4, 12), border)
        }
    }

    private fun installPanel(i: ru.gidravpn.hydra.proservers.InstallUi): Component {
        val parts = mutableListOf<Component>(bold(t("s85d215da97", "Установка {0}", i.form.kind.panel?.title ?: i.form.kind.name)))
        when (i.stage) {
            InstallStage.CHECKING -> parts += note(state.progress)
            InstallStage.READY -> {
                i.preflight?.let { pre -> FriendlyText.checklist(pre, ProUiLang.of(Strings.lang)).forEach { parts += note((if (it.ok) "✓ " else "✗ ") + it.title + if (it.ok) "" else " — ${it.help}", if (it.ok) Muted else Danger) } }
                FriendlyText.planSentences(i.form.kind, i.form.openFirewall, ProUiLang.of(Strings.lang), https = i.form.sslIp).forEach { parts += note("• $it") }
                i.plan.forEach { parts += note(t("s0c9d5dd641", "Команда: {0}", it.title)) }
                parts += row(button(tr("sce88d35b18")) { m.runInstall() }.apply { isEnabled = i.preflight?.ok == true && !state.busy }, button(tr("s0ec753be8d")) { m.closeInstall() })
            }
            InstallStage.RUNNING -> { parts += note(state.progress); parts += logArea(state.log); parts += button(tr("sd4f447c130")) { m.stop() } }
            InstallStage.DONE -> { parts += note(tr("scbdfd0ab89")); parts += logArea(state.log); parts += button(tr("s4ae50d3073")) { m.closeInstall() } }
            InstallStage.FAILED -> { state.error?.let { parts += errorArea(it) }; parts += logArea(state.log); parts += button(tr("s4ae50d3073")) { m.closeInstall() } }
        }
        return section(tr("sd93e6092b2"), *parts.toTypedArray())
    }

    private fun addServer() {
        val host = JTextField(22); val port = JTextField("22", 5); val user = JTextField("root", 10)
        val password = JPasswordField(16); val remember = JCheckBox(tr("s83645e34ce"), true)
        val form = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS); add(row(JLabel(tr("s71bd042bc6")), host)); add(row(JLabel(tr("sf74252617d")), port, JLabel(tr("sfed2441dd2")), user)); add(row(JLabel(tr("sfb125cf3ca")), password)); add(remember) }
        if (JOptionPane.showConfirmDialog(this, form, tr("s1feff61693"), JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return
        val p = port.text.toIntOrNull() ?: 0
        if (!ru.gidravpn.hydra.proservers.MyServersManager.validHost(host.text.trim()) || p !in 1..65535 || password.password.isEmpty()) {
            JOptionPane.showMessageDialog(this, tr("sa22856b85d")); return
        }
        m.reset(); m.begin(ServerForm(host.text.trim(), SshTarget(host.text.trim(), p, user.text.ifBlank { "root" }, String(password.password)), remember.isSelected))
    }

    private fun login(srv: MyServer) {
        val user = JTextField(srv.sshUser, 12); val password = JPasswordField(18); val remember = JCheckBox(tr("sd37de3ad18"), m.hasSavedLogin(srv.id))
        if (JOptionPane.showConfirmDialog(this, row(JLabel(tr("sfed2441dd2")), user, JLabel(tr("sfb125cf3ca")), password, remember), tr("s2d71ae4cc5"), JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
            m.changeLogin(srv.id, SshTarget(srv.host, srv.sshPort, user.text, String(password.password)), remember.isSelected)
    }

    private fun connectPanel() {
        val address = JTextField(28); val token = JTextField(28); val name = JTextField(16)
        val form = column(row(JLabel(tr("s37e1ddf1dc")), name), row(JLabel(tr("s15c75f45df")), address), row(JLabel(tr("s311a6c3c5b")), token))
        if (JOptionPane.showConfirmDialog(this, form, tr("s8799dc0c6e"), JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
            m.connectPanel(name.text, address.text, token.text)
    }

    private fun install(srv: MyServer) {
        val kinds = ServerKind.entries.toTypedArray()
        val choice = JComboBox(kinds)
        val port = JTextField("51820", 6); val channel = JTextField("hydra", 12); val fw = JCheckBox(tr("s33d9528b97"))
        if (JOptionPane.showConfirmDialog(this, column(row(JLabel(tr("se754a68bd7")), choice), row(JLabel(tr("s5758bfb748")), port, JLabel(tr("sbc1cd4a4dd")), channel), fw), t("s082544258f", "Установить на {0}", srv.name), JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return
        val kind = choice.selectedItem as ServerKind
        if (kind == ServerKind.OPENFLUX && !OfxNodeSpec.validChannel(channel.text)) { JOptionPane.showMessageDialog(this, tr("s49e446e37e")); return }
        m.prepareInstall(srv.id, ServiceForm(kind = kind, generation = AwgGeneration.V2_0, awgPort = port.text.toIntOrNull() ?: 51820, openFirewall = fw.isSelected, channel = channel.text))
    }

    private fun installNode(srv: MyServer) {
        val panels = m.nodePanels(srv.id)
        if (panels.isEmpty()) { JOptionPane.showMessageDialog(this, tr("s9542b5ec9c")); return }
        choose(tr("s9550a53290"), panels, tr("se81ff33118")) { m.installNode(srv.id, it.id) }
    }

    private fun attachNode(srv: MyServer) {
        val candidates = m.nodeCandidates(srv.id)
        if (candidates.isEmpty()) { JOptionPane.showMessageDialog(this, tr("sc83501ad5b")); return }
        choose(t("se4a9734412", "Подключить ноду к {0}", srv.panel?.kind?.title), candidates, tr("s2f70ba1941")) { m.addPanelNode(srv.id, it.id) }
    }

    private fun choose(title: String, servers: List<MyServer>, text: String, action: (MyServer) -> Unit) {
        val selected = JOptionPane.showInputDialog(this, text, title, JOptionPane.PLAIN_MESSAGE, null, servers.map { "${it.name} (${it.host})" }.toTypedArray(), null) as? String ?: return
        servers.firstOrNull { "${it.name} (${it.host})" == selected }?.let(action)
    }

    private fun addClient(srv: MyServer) {
        val name = JOptionPane.showInputDialog(this, tr("s78eab1ab88"))?.trim().orEmpty()
        if (name.matches(Regex("[A-Za-z0-9_-]{1,24}")) && srv.clients.none { it.name == name }) m.addClient(srv.id, name)
        else if (name.isNotEmpty()) JOptionPane.showMessageDialog(this, tr("sd8735de699"))
    }

    private fun addPanelUser(srv: MyServer) {
        val name = JOptionPane.showInputDialog(this, tr("s7548eeac3b"))?.trim().orEmpty()
        if (name.isNotBlank()) m.addPanelClient(srv.id, name)
    }

    private fun openPanel(srv: MyServer) {
        val p = srv.panel ?: return
        if (!p.local || srv.fingerprint.isBlank()) return openUrl(p.baseUrl)
        state.tunnels[srv.id]?.let { return openUrl(it) }
        openWhenReady = srv.id
        m.openPanelTunnel(srv.id)
    }

    private fun openReadyTunnel() {
        val id = openWhenReady ?: return
        if (id !in (app?.data?.myServers.orEmpty().map { it.id })) { openWhenReady = null; return }
        val error = state.error
        if (state.opServer == id && error != null) { openWhenReady = null; return }
        state.tunnels[id]?.let { openWhenReady = null; openUrl(it) }
    }

    private fun dialogs() {
        state.login?.let { req ->
            if (loginShown == req.serverId + req.title + req.error) return
            loginShown = req.serverId + req.title + req.error
            SwingUtilities.invokeLater {
                val password = JPasswordField(20); val remember = JCheckBox(tr("sd37de3ad18"), true)
                val ok = JOptionPane.showConfirmDialog(this, column(note(req.error ?: req.title), row(JLabel(tr("sfb125cf3ca")), password), remember), tr("s689b6b774c"), JOptionPane.OK_CANCEL_OPTION)
                val srv = app?.data?.myServers?.firstOrNull { it.id == req.serverId }
                if (ok == JOptionPane.OK_OPTION && srv != null) m.provideLogin(SshTarget(srv.host, srv.sshPort, srv.sshUser, String(password.password)), remember.isSelected) else m.cancelLogin()
            }
        }
        if (state.login == null) loginShown = null
        state.shown?.let { (name, conf) ->
            if (shownConfig == conf) return
            shownConfig = conf
            SwingUtilities.invokeLater {
                val area = JTextArea(conf, 16, 60).apply { isEditable = false; lineWrap = true }
                JOptionPane.showMessageDialog(this, JScrollPane(area), t("sd1c2a66161", "Подключение «{0}» — ключ доступа, не публикуйте", name), JOptionPane.INFORMATION_MESSAGE)
                m.hideShown()
            }
        }
        if (state.shown == null) shownConfig = null
    }

    private fun logArea(lines: List<String>) = JScrollPane(JTextArea(lines.takeLast(30).joinToString("\n"), 8, 65).apply { isEditable = false; lineWrap = true }).apply {
        alignmentX = Component.LEFT_ALIGNMENT; maximumSize = Dimension(Int.MAX_VALUE, 150)
    }
    private fun errorArea(text: String) = note(FriendlyText.explain(text, ProUiLang.of(Strings.lang)).let { "${it.title}. ${it.advice}" }, Danger)
}
