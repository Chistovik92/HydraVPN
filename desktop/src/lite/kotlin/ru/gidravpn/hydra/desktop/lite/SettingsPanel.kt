package ru.gidravpn.hydra.desktop.lite

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.model.HotspotSettings
import ru.gidravpn.hydra.data.model.MtuPreset
import ru.gidravpn.hydra.data.model.TlsFragmentMode
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.ConnectionMode
import ru.gidravpn.hydra.desktop.HYDRA_DNS
import ru.gidravpn.hydra.desktop.Os
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.displayLanShare
import ru.gidravpn.hydra.desktop.displayProxyEndpoint
import ru.gidravpn.hydra.desktop.core.Autostart
import ru.gidravpn.hydra.desktop.i18n.AppLang
import ru.gidravpn.hydra.desktop.i18n.Strings
import ru.gidravpn.hydra.desktop.i18n.tr
import java.awt.Component
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.swing.ButtonGroup
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JOptionPane

/** Настройки: те же разделы, что в обычной Hydra. */
internal class SettingsPanel(private val c: AppController) : Renderable {
    private val quiet = Quiet()
    private val hint = note(tr("s7041f1744e"), Warn)

    // ---- режим
    private val proxy = Radio(tr("s689d8ea522"), quiet) { c.updateSettings { it.copy(mode = ConnectionMode.PROXY) } }
    private val tun = Radio(tr("s45aacf1ae2"), quiet) { c.updateSettings { it.copy(mode = ConnectionMode.TUN) } }
    private val tunNote = note(when (Platform.os) {
        Os.WINDOWS -> tr("s7f254393a4")
        Os.LINUX -> tr("s574d4f82d0")
        Os.MACOS -> tr("sf4ae8e5758")
    })

    // ---- движки
    private val singBox = Check("sing-box — VLESS/REALITY, VMess, Trojan, Shadowsocks, Hysteria2, TUIC, WireGuard", quiet) { c.setEngine(EngineToggles.Kind.SINGBOX, it) }
    private val xray = Check("Xray-core — VLESS (XTLS Vision, REALITY, XHTTP), VMess, Trojan, Shadowsocks", quiet) { c.setEngine(EngineToggles.Kind.XRAY, it) }
    private val preferXray = Check(tr("sbc34a7da75"), quiet) { v -> c.updateSettings { it.copy(preferXray = v) } }
    private val olcRtc = Check(tr("s35d957ef84"), quiet) { c.setEngine(EngineToggles.Kind.OLCRTC, it) }
    private val openFlux = Check(tr("s62f8653ef3"), quiet) { c.setEngine(EngineToggles.Kind.OPENFLUX, it) }
    private val wdtt = Check(tr("s0b20f828b0"), quiet) { c.setEngine(EngineToggles.Kind.WDTT, it) }
    private val enginesNote = note("")

    // ---- оформление (0.7.9): темы и иконки как на Android
    private val langBox = javax.swing.JComboBox(AppLang.entries.map { it.label }.toTypedArray()).apply {
        addActionListener { if (!quiet.on) c.updateSettings { it.copy(language = AppLang.entries[selectedIndex]) } }
    }
    private val themeBox = javax.swing.JComboBox(ru.gidravpn.hydra.desktop.AppTheme.entries.map { it.title }.toTypedArray()).apply {
        addActionListener { if (!quiet.on) c.updateSettings { it.copy(theme = ru.gidravpn.hydra.desktop.AppTheme.entries[selectedIndex]) } }
    }
    private val iconBox = javax.swing.JComboBox(ru.gidravpn.hydra.desktop.AppIcon.entries.map { it.title }.toTypedArray()).apply {
        addActionListener { if (!quiet.on) c.updateSettings { it.copy(appIcon = ru.gidravpn.hydra.desktop.AppIcon.entries[selectedIndex]) } }
    }

    // ---- безопасность
    private val kill = Check(tr("s595c18e77d"), quiet) { v -> c.updateSettings { it.copy(killSwitch = v) } }
    private val reconnect = Check(tr("sb6f815298e"), quiet) { v -> c.updateSettings { it.copy(autoReconnect = v) } }
    private val keyboard = Check(tr("sf58f37d58c"), quiet) { v -> c.updateSettings { it.copy(keyboardControl = v) } }
    private val autoConnect = Check(tr("sbc46833445"), quiet) { v -> c.updateSettings { it.copy(autoConnect = v) } }
    private val login = Check(tr("s46ea29fa3b"), quiet) { c.setLaunchAtLogin(it) }

    // ---- прокси
    private val port = Field(6, quiet) { t -> t.filter(Char::isDigit).toIntOrNull()?.takeIf { it in 1024..65535 }?.let { p -> c.updateSettings { it.copy(proxyPort = p) } } }
    private val sysProxy = Check(tr("s1316234e0b"), quiet) { v -> c.updateSettings { it.copy(setSystemProxy = v) } }

    // ---- раздача в сеть
    private val lan = Check(tr("s14bfcf02d9"), quiet) { c.setLanShare(it) }
    private val lanPort = Field(6, quiet) { t -> t.filter(Char::isDigit).toIntOrNull()?.takeIf { it in HotspotSettings.PORT_RANGE }?.let { p -> c.updateLanShare { it.copy(port = p) } } }
    private val lanUser = Field(12, quiet) { t -> if (t.isNotBlank()) c.updateLanShare { it.copy(username = t.trim().take(64)) } }
    private val lanPass = Field(16, quiet) { t -> c.updateLanShare { it.copy(password = t.take(128)) } }
    private val lanBox = column()
    private val lanInfo = note("")

    // ---- аккаунт бота
    private val botServer = Field(24, quiet)
    private val botCode = Field(10, quiet)
    private val botBox = column()
    private val botInfo = bold("")
    private val botLogin = button(tr("s124298ec71")) {
        val code = botCode.text.filter(Char::isDigit)
        if (botServer.text.isBlank() || code.length != 8) c.toast(tr("s5c0ad9f50a"))
        else { c.linkBot(botServer.text, code); botCode.text = "" }
    }
    private val botSync = button(tr("sa84897a3d8")) { c.syncBot() }
    private val botOff = button(tr("s94d07a2171")) { c.unlinkBot() }

    // ---- DNS
    private val dnsPresets = listOf("1.1.1.1" to "Cloudflare", "8.8.8.8" to "Google", "9.9.9.9" to "Quad9", "94.140.14.14" to "AdGuard", "system" to tr("seca17171d2"))
    private val dnsRadios = dnsPresets.map { (v, label) -> Radio(label, quiet) { c.setDns(v) } } +
        Radio(tr("s532eb4d9cb"), quiet) { c.setDns(HYDRA_DNS) }
    private val dnsOwn = Field(28, quiet)
    private val dnsBad = note(tr("s12f2a3b753"), Danger)

    // ---- туннель
    private val frag = TlsFragmentMode.entries.map { m ->
        Radio(when (m) { TlsFragmentMode.OFF -> tr("sd934aed196"); TlsFragmentMode.RECORD -> tr("s45ca4cb417"); TlsFragmentMode.TCP -> tr("s76464d15b8") }, quiet) { c.updateRouting { it.copy(tlsFragment = m) } }
    }
    private val mtu = MtuPreset.entries.map { m ->
        Radio(if (m == MtuPreset.AUTO) tr("s16171136df") else "${m.value}", quiet) { c.updateRouting { it.copy(mtu = m) } }
    }
    private val ipv6 = Check(tr("s350b4afa58"), quiet) { v -> c.updateRouting { it.copy(ipv6 = v) } }

    // ---- обновления
    private val checkUpdates = Check(tr("s1d9b2181ed"), quiet) { v -> c.updateSettings { it.copy(checkUpdates = v) } }

    private val root: javax.swing.JScrollPane = page(
        hint,
        section(tr("s4e38b3e4d6"), proxy, tun, tunNote),
        section(tr("s846ecbb224"), note(tr("sfdaf5828c0")),
            singBox, xray, preferXray, olcRtc, openFlux, wdtt, enginesNote),
        section(tr("sd4fab13964"), kill, reconnect, keyboard, autoConnect, login),
        section(tr("s2a1fdbf518"), row(JLabel(tr("sc6e46f1755")), port), sysProxy),
        section(tr("s41f20eb8e6"),
            note(when {
                !c.elevationAvailable -> tr("sf565655395")
                c.isElevated -> tr("s6cf12f825a")
                else -> tr("s2c9f694241") +
                    tr("s44abd67972")
            }),
            button(tr("se51601547c")) { c.relaunchElevated() }.apply { isVisible = c.elevationAvailable && !c.isElevated }),
        section(tr("s535acec8f5"),
            note(tr("s01504ada1c") +
                tr("s03a2100b9f")),
            lan, lanBox),
        section(tr("sfe930606db"), botBox),
        section("DNS", row(*dnsRadios.take(3).toTypedArray()), row(*dnsRadios.drop(3).toTypedArray()),
            JLabel(tr("sa915310468")),
            row(dnsOwn, button(tr("s4864057d62")) { if (!c.setDns(dnsOwn.text)) dnsBad.isVisible = true else dnsBad.isVisible = false }), dnsBad),
        section(tr("s19d3437fad"),
            JLabel(tr("sd4182d6823")), row(*frag.toTypedArray()),
            JLabel(tr("sc26c7c91b3")), row(*mtu.toTypedArray()), ipv6),
        section(tr("sf1f7f75e1d"), note(tr("s0634d24b33")),
            row(button("ipleak.net") { openUrl("https://ipleak.net/") }, button("browserleaks.com") { openUrl("https://browserleaks.com/dns") })),
        section(tr("s72f931bda2"),
            note(tr("s2f1f7c28c7")),
            row(button(tr("sd0842e143b")) { chooseFile(save = true)?.let { c.exportBackup(it) } },
                restoreButton())),
        section(tr("settings.appearance"), row(JLabel(tr("settings.language")), langBox),
            row(JLabel(tr("s46efae26e0")), themeBox), row(JLabel(tr("sc60ed042c3")), iconBox),
            note(tr("s6f0109d49e"))),
        section(tr("s3da0b9ef71"),
            JLabel("Hydra ${Platform.version} (Classic) · sing-box (Windows 7: 1.14.7) · Xray-core 26.12.31 · ${System.getProperty("os.name")} ${System.getProperty("os.arch")}"),
            note(t("sc0ec7ea586", "Данные: {0}", Platform.dataDir.absolutePath)),
            note(tr("s32cda44d58") +
                tr("s156b8fedc3") +
                tr("s14e64043b6") +
                tr("s9c638f397e")),
            checkUpdates, row(button(tr("s0a06d8686a")) { c.checkForUpdates(manual = true) })),
    )
    val component: Component get() = root

    private fun restoreButton() = button(tr("sd4ecec4250")) {
        val f = chooseFile(save = false) ?: return@button
        val ok = JOptionPane.showConfirmDialog(root, t("s8f60abcff8", "Текущие серверы, подписки и настройки будут заменены содержимым файла «{0}».", f.name),
            tr("s9e0b2925a5"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE)
        if (ok == JOptionPane.OK_OPTION) c.importBackup(f)
    }

    init {
        ButtonGroup().also { it.add(proxy); it.add(tun) }
        ButtonGroup().also { g -> dnsRadios.forEach { g.add(it) } }
        ButtonGroup().also { g -> frag.forEach { g.add(it) } }
        ButtonGroup().also { g -> mtu.forEach { g.add(it) } }
        dnsBad.isVisible = false
        lanBox.add(row(JLabel(tr("sc6e46f1755")), lanPort, JLabel(tr("s18739fc825")), lanUser))
        lanBox.add(row(JLabel(tr("sfb125cf3ca")), lanPass, button(tr("s5e611d705a")) { c.regenerateLanPassword() }))
        lanBox.add(lanInfo)
    }

    private fun chooseFile(save: Boolean): File? {
        val ch = JFileChooser()
        ch.dialogTitle = if (save) tr("s123ed53cbd") else tr("sa92df67def")
        if (save) ch.selectedFile = File("hydra-backup.json")
        val r = if (save) ch.showSaveDialog(root) else ch.showOpenDialog(root)
        return if (r == JFileChooser.APPROVE_OPTION) ch.selectedFile else null
    }

    private fun localIps(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .map { it.hostAddress }
            .distinct()
    }.getOrDefault(emptyList())

    override fun render(ui: UiState) {
        val s = ui.data.settings
        val r = s.routing
        hint.isVisible = ui.active || ui.blocked
        proxy.text = t("s448015cec7", "Системный прокси — HTTP/SOCKS5 на {0}, права администратора не нужны", displayProxyEndpoint(ui))
        proxy.set(s.mode == ConnectionMode.PROXY); tun.set(s.mode == ConnectionMode.TUN)

        val xrayBuilt = c.xrayAvailable
        singBox.set(s.singBoxEnabled)
        xray.set(s.xrayEnabled && xrayBuilt, xrayBuilt)
        xray.text = if (xrayBuilt) "Xray-core — VLESS (XTLS Vision, REALITY, XHTTP), VMess, Trojan, Shadowsocks" else tr("sf480385e3d")
        preferXray.set(s.preferXray, xrayBuilt && s.xrayEnabled && s.singBoxEnabled)
        olcRtc.set(s.olcRtcEnabled && c.olcRtcAvailable, c.olcRtcAvailable)
        if (!c.olcRtcAvailable) olcRtc.text = tr("s0a446e424f")
        openFlux.set(s.openFluxEnabled && c.openFluxAvailable, c.openFluxAvailable)
        if (!c.openFluxAvailable) openFlux.text = tr("s715b81ec68")
        wdtt.set(s.wdttEnabled && c.wdttAvailable, c.wdttAvailable)
        if (!c.wdttAvailable) wdtt.text = tr("sf6d9625306")
        enginesNote.text = when {
            !s.singBoxEnabled && !(s.xrayEnabled && xrayBuilt) -> tr("se0a46b1a38")
            !s.singBoxEnabled -> tr("s5167bb58c7")
            else -> ""
        }
        enginesNote.isVisible = enginesNote.text.isNotEmpty()

        kill.set(s.killSwitch); reconnect.set(s.autoReconnect); keyboard.set(s.keyboardControl); autoConnect.set(s.autoConnect)
        login.set(s.launchAtLogin, Autostart.available)
        port.sync(s.proxyPort.toString()); sysProxy.set(s.setSystemProxy)

        val l = s.lanShare
        val shownLan = displayLanShare(ui)
        lan.set(l.enabled)
        lanBox.isVisible = l.enabled || shownLan != null
        lanPort.sync(l.port.toString()); lanUser.sync(l.username); lanPass.sync(l.password)
        lanInfo.text = buildList {
            if (l.enabled && s.mode == ConnectionMode.PROXY && l.port == s.proxyPort) add(tr("s525d9f2a5f"))
            else if (l.enabled && !l.isUsable) add(t("s77fd672f1f", "Раздача не поднимется, пока не заданы порт, логин и пароль (от {0} символов).", HotspotSettings.MIN_PASSWORD))
            if (shownLan?.isUsable == true) localIps().takeIf { it.isNotEmpty() }?.let { ips ->
                add(tr("sdb5c2e0057") + ips.joinToString(tr("s8bad5b26cf")) { "$it:${shownLan.port}" } + t("sf2c902f7f8", ", логин «{0}».", shownLan.username))
            }
        }.joinToString(" ")

        renderBot(ui)

        dnsPresets.forEachIndexed { i, (v, _) -> dnsRadios[i].set(r.dns == v) }
        dnsRadios.last().set(r.dns == HYDRA_DNS, c.hydraDnsAvailable)
        dnsRadios.last().isVisible = c.hydraDnsAvailable
        dnsOwn.sync(r.dns.takeIf { it != HYDRA_DNS && dnsPresets.none { p -> p.first == it } } ?: "")

        TlsFragmentMode.entries.forEachIndexed { i, m -> frag[i].set(r.tlsFragment == m) }
        MtuPreset.entries.forEachIndexed { i, m -> mtu[i].set(r.mtu == m) }
        ipv6.set(r.ipv6)
        checkUpdates.set(s.checkUpdates)
        quiet.run {
            langBox.selectedIndex = s.language.ordinal
            themeBox.selectedIndex = s.theme.ordinal
            iconBox.selectedIndex = s.appIcon.ordinal
        }
    }

    private var botLinked: Any? = Unit

    private fun renderBot(ui: UiState) {
        val link = ui.data.bot
        // Раздел перестраиваем только при входе/выходе: иначе поля теряли бы фокус при каждом обновлении состояния.
        if (botLinked != (link != null) || botBox.componentCount == 0) {
            botLinked = link != null
            botBox.removeAll()
            if (link != null) {
                botBox.add(botInfo)
                botBox.add(row(botSync, botOff))
            } else {
                botBox.add(note(tr("s3ee49c0190")))
                botBox.add(row(JLabel(tr("s7b2bfebb52")), botServer))
                botBox.add(row(JLabel(tr("s2f497b3113")), botCode, botLogin))
            }
            botBox.revalidate(); botBox.repaint()
        }
        if (link != null) {
            botInfo.text = (if (link.username.isNotBlank()) t("s6891210420", "Подключено как @{0}", link.username) else tr("sefcc53f85e")) +
                (link.panels?.let { t("s38a1bc157c", " · панелей: {0}", it) } ?: "") + " · ${link.server}"
            botSync.isEnabled = !ui.botBusy; botOff.isEnabled = !ui.botBusy
        } else {
            botLogin.isEnabled = !ui.botBusy
        }
    }
}
