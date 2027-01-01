package ru.gidravpn.hydra.desktop.lite

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import ru.gidravpn.hydra.data.dpi.DpiProbe
import ru.gidravpn.hydra.data.dpi.DpiStrategies
import ru.gidravpn.hydra.data.geo.CustomGeoSource
import ru.gidravpn.hydra.data.geo.GeoKind
import ru.gidravpn.hydra.data.geo.GeoSources
import ru.gidravpn.hydra.data.model.Engine
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.routing.RouteGroup
import ru.gidravpn.hydra.data.routing.RouteKind
import ru.gidravpn.hydra.data.routing.RouteRule
import ru.gidravpn.hydra.data.routing.RouteTarget
import ru.gidravpn.hydra.data.routing.viaOf
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.DpiProbeUi
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import java.awt.Component
import java.awt.Dimension
import javax.swing.DefaultListModel
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JScrollPane
import javax.swing.ListSelectionModel

/**
 * Hydra Classic, вкладка «Обход DPI»: подбор обхода ByeDPI, правила «что → через какой выход», группы, цепочки и geo-базы
 * (0.7.13). Те же настройки и тот же код, что в обычной Hydra, — только интерфейс на Swing.
 */
internal class DpiPanel(private val c: AppController, private val onRelaunchAdmin: () -> Unit = {}) : Renderable {
    private val quiet = Quiet()
    private var servers: List<ServerProfile> = emptyList()
    private var groups: List<RouteGroup> = emptyList()
    private var uiNow: UiState? = null

    private fun targetName(t: String): String = when (t) {
        RouteTarget.PROXY -> "VPN"
        RouteTarget.DIRECT -> tr("s1667336ad3")
        RouteTarget.DPI -> tr("s391eb47591")
        RouteTarget.TGWS -> tr("s43af6af559")
        RouteTarget.BLOCK -> tr("s00eb06d58a")
        else -> RouteTarget.nodeId(t)?.let { id -> servers.firstOrNull { it.id == id }?.name } ?: groups.firstOrNull { it.tag == t }?.let { "◎ ${it.name}" } ?: t
    }

    private val kinds = RouteKind.entries.filter { it != RouteKind.APP }
    private val kindLabels = mapOf(
        RouteKind.PROCESS to tr("s87163ce62b"), RouteKind.DOMAIN to tr("s98bda38eab"), RouteKind.SUFFIX to tr("s6af929c79f"), RouteKind.KEYWORD to tr("sb259f34c88"),
        RouteKind.REGEX to "Regex", RouteKind.CIDR to tr("sc294cfe718"), RouteKind.SRC_CIDR to tr("sf4ad4c044e"), RouteKind.PORT to tr("s84543ec4ee"),
        RouteKind.PROTOCOL to tr("s382265bc87"), RouteKind.NETWORK to tr("s9296726d5c"), RouteKind.GEOIP to tr("s312b34bcdf"), RouteKind.GEOSITE to tr("s2e809a857d"),
    )
    private fun nodes() = servers.filter { it.protocol?.engine == Engine.SINGBOX || it.protocol?.engine == Engine.OPENFLUX || it.protocol?.engine == Engine.OLCRTC }
    private fun allTargets() = listOf(RouteTarget.PROXY, RouteTarget.DIRECT, RouteTarget.DPI, RouteTarget.TGWS, RouteTarget.BLOCK) + groups.map { it.tag } + nodes().map { RouteTarget.node(it.id) }

    // ---- мастер подбора
    private val wizGroups = linkedMapOf(
        "youtube" to JCheckBox("YouTube", true), "discord" to JCheckBox("Discord", true),
        "telegram" to JCheckBox("Telegram", true), "general" to JCheckBox(tr("sfdd17d17b5"), false),
    )
    private val wizSite = Field(24, quiet)
    /** Уровень скана (0.8.6, blockcheck2 `SCANLEVEL`): быстро / стандартно / принудительно. */
    private val wizLevel = JComboBox(arrayOf(tr("s0837cd790d"), tr("s55be208191"), tr("s5f65e69123")))
    /** Как обращаться к сайтам (blockcheck2: отдельные проверки https tls 1.2 / tls 1.3 / http3). */
    private val wizProto = JComboBox(DpiProbe.Protocol.entries.map { p -> protoTitle(p) + if (DpiProbe.supports(p)) "" else tr("s0f8c3b1e97") }.toTypedArray())
    private val wizStatus = note("")
    private val wizBaseline = note("")
    /** Диагноз мастера (blockcheck2): группы, где что-то не так. */
    private val wizDiag = note("")
    private val resModel = DefaultListModel<DpiProbe.Result>()
    private val resList = JList(resModel).apply { visibleRowCount = 3; selectionMode = ListSelectionModel.SINGLE_SELECTION }
    private val wizWarn = note(tr("sbb27ae0a5c"), Warn)
    private val zapret2Hint = note(tr("sdca74c9728"), Warn)

    // ---- обход DPI
    private val dpiOn = Check(tr("s7931cdefd9"), quiet) { v -> c.setDpi { it.copy(enabled = v) } }
    private val strategy = Field(40, quiet)
    private val presets = JComboBox<String>()
    /**
     * Движок (0.8.6): ByeDPI или SpoofDPI; 0.8.6-b2 — ещё пакетные zapret и zapret2, где входят в сборку. Список заполняется
     * в [render] (состав зависит от сборки), значения — [engineIds].
     */
    private val engineBox = JComboBox<String>()
    private var engineIds: List<String> = emptyList()
    /** Настройки прокси-движка профиля «Обход DPI» (ByeDPI / SpoofDPI); скрыты, когда выбран пакетный движок. */
    private val proxyBox = javax.swing.JPanel()
    /** Разделы пакетных движков — по одному на движок; виден тот, что выбран в списке «Движок». */
    private val packetPanels = ru.gidravpn.hydra.desktop.core.ZapretEngine.entries.associateWith { e -> PacketPanel(c, e, onRelaunchAdmin) }
    private val saveProfile = button(tr("s968e2ba949")) { resList.selectedValue?.let { c.addByeDpiProfile(it.strategy, c.dpiProbe.value.engine) } }

    // ---- правила
    private val ruleModel = DefaultListModel<RouteRule>()
    private val ruleList = JList(ruleModel).apply { visibleRowCount = 6 }
    private val ruleKind = JComboBox(kinds.map { kindLabels.getValue(it) }.toTypedArray())
    private val ruleValue = Field(22, quiet)
    private val ruleTarget = JComboBox<String>()
    private val ruleNot = JCheckBox(tr("se31b8b4f7b"))
    private val ruleGroup = Field(8, quiet)

    // ---- группы
    private val groupModel = DefaultListModel<RouteGroup>()
    private val groupList = JList(groupModel).apply { visibleRowCount = 3 }
    private val groupName = Field(14, quiet)
    private val groupType = JComboBox(arrayOf(tr("s3c61b73be4"), tr("sd4c081c257")))
    private val memberModel = DefaultListModel<String>()
    private val memberList = JList(memberModel).apply { visibleRowCount = 5; selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION }

    // ---- цепочки
    private val chainServer = JComboBox<String>()
    private val chainVia = JComboBox<String>()
    private val chainInfo = note("")

    // ---- geo
    private val geoAuto = Check(tr("s6fcdbbe8f7"), quiet) { v -> c.setGeo { it.copy(autoUpdate = v) } }
    private val geoHours = JComboBox(arrayOf("6", "12", "24", "72", "168"))
    private val geoIp = JComboBox(GeoSources.ALL.map { it.title }.toTypedArray())
    private val geoSite = JComboBox(GeoSources.ALL.map { it.title }.toTypedArray())
    private val geoName = Field(16, quiet)
    private val geoExtraInfo = note("")
    private val geoEntries = DefaultListModel<String>()
    private val geoEntryList = JList(geoEntries).apply { visibleRowCount = 5 }
    private val customKind = JComboBox(arrayOf("geoip", "geosite"))
    private val customType = JComboBox(arrayOf(CustomGeoSource.TYPE_LIST, CustomGeoSource.TYPE_SRS, CustomGeoSource.TYPE_DAT))
    private val customName = Field(12, quiet)
    private val customUrl = Field(30, quiet)

    private val hint = note("", Warn)

    private val root: JScrollPane = page(
        hint,
        section(tr("sc71e239917"),
            note(tr("s1ae673a07a")),
            wizWarn,
            zapret2Hint,
            row(*wizGroups.values.toTypedArray()),
            row(JLabel(tr("se18d44a49e")), wizSite),
            row(JLabel(tr("s04e0e7104e")), wizLevel),
            row(JLabel(tr("s826ce55f89")), wizProto),
            row(button(tr("s14f145ccd3")) { startProbe() }, button(tr("sd4f447c130")) { c.cancelProbe() }),
            wizStatus, wizBaseline, wizDiag,
            JScrollPane(resList).apply { alignmentX = Component.LEFT_ALIGNMENT; preferredSize = Dimension(300, 70) },
            row(button(tr("s611690b86f")) {
                // Результат пакетного движка сохраняется как его «Своя» стратегия, прокси-движка — применяется к профилю «Обход DPI».
                resList.selectedValue?.let { r -> c.dpiProbe.value.packetEngine?.let { c.usePacketStrategy(r.strategy, it) } ?: c.useDpiStrategy(r.strategy) }
            },
                // Стратегия принадлежит движку, для которого её нашёл мастер; профиль «Обход DPI» — только для прокси-движков.
                saveProfile),
        ),
        section(tr("s291cff92bb"),
            note(tr("s406a627d11") +
                tr("s11751cceca")),
            row(JLabel(tr("s30eff38d4b")), engineBox),
            proxyBox.apply {
                layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
                alignmentX = Component.LEFT_ALIGNMENT
                fun put(gap: Int, p: Component) {
                    if (componentCount > 0) add(javax.swing.Box.createVerticalStrut(gap))
                    add(p)
                    (p as? javax.swing.JComponent)?.alignmentX = Component.LEFT_ALIGNMENT
                }
                put(6, dpiOn)
                put(6, row(JLabel(tr("s46d4c22cbf")), strategy))
                put(8, row(button(tr("s768af67762")) { c.setDpi { it.copy(strategy = strategy.text.trim().ifBlank { defaultStrategy(it.engine) }) } },
                    button(tr("s1e1b748f14")) { c.addByeDpiProfile(uiNow?.data?.settings?.routing?.routes?.dpi?.strategy ?: DpiStrategies.DEFAULT) }))
                put(8, row(presets, button(tr("sd146162700")) { currentPresets().getOrNull(presets.selectedIndex)?.let { s -> c.setDpi { it.copy(strategy = s) } } }))
            },
        ),
        // Пакетные движки (0.8.6-b2) — раздел выбранного показывается сразу за настройками профиля «Обход DPI».
        *ru.gidravpn.hydra.desktop.core.ZapretEngine.entries.map { packetPanels.getValue(it).component }.toTypedArray(),
        section(tr("s83ac19a751"),
            note(tr("s12c0fc7d81")),
            JScrollPane(ruleList).apply { alignmentX = Component.LEFT_ALIGNMENT; preferredSize = Dimension(300, 100) },
            row(button(tr("sa4f57fc17c")) { ruleList.selectedValuesList.forEach { c.removeRouteRule(it) } }),
            row(JLabel(tr("s0f10a24e3c")), ruleKind, ruleValue),
            row(JLabel(tr("s76a2341853")), ruleTarget, ruleNot, JLabel(tr("sdd5241a9bc")), ruleGroup),
            row(button(tr("s3d573025c3")) { addRule() }, button(tr("sfd15ad8643")) { c.applyBlockedRuPreset() }, button(tr("sa3677fe345")) { c.toggleTgWsPreset() }),
        ),
        section(tr("s34cb2e0c00"),
            note(tr("s2bbe2a7d4d")),
            JScrollPane(groupList).apply { alignmentX = Component.LEFT_ALIGNMENT; preferredSize = Dimension(300, 60) },
            row(button(tr("sbd9f50b52e")) { groupList.selectedValuesList.forEach { c.removeRouteGroup(it) } }),
            row(JLabel(tr("s37e1ddf1dc")), groupName, groupType),
            JScrollPane(memberList).apply { alignmentX = Component.LEFT_ALIGNMENT; preferredSize = Dimension(300, 90) },
            row(button(tr("sf837fc45f8")) { addGroup() }),
        ),
        section(tr("se9e2f280ba"),
            note(tr("s44c15d1f73")),
            row(JLabel(tr("s3ca1e5ff75")), chainServer),
            row(JLabel(tr("s54efdea2d7")), chainVia, button(tr("s768af67762")) { applyChain() }),
            chainInfo,
        ),
        section(tr("sca9dc7d056"),
            note(tr("s45d7cab0a6")),
            row(geoAuto, JLabel(tr("sdf85d3619a")), geoHours, JLabel(tr("s285cc40014"))),
            row(JLabel(tr("sf8bc632e29")), geoIp),
            row(JLabel(tr("s344ff21d12")), geoSite),
            row(button(tr("s2b2dff43bf")) { c.updateGeo(manual = true) }),
            row(JLabel(tr("s788d3c4f5f")), geoName, button("+ IP") { addExtra(false) }, button(tr("sead8ef8ea8")) { addExtra(true) }),
            geoExtraInfo,
            note(tr("sfc8cf2c336")),
            row(customKind, customType, JLabel(tr("s8a8da4ff76")), customName),
            row(JLabel("URL:"), customUrl, button(tr("s4864057d62")) { addCustom() }),
            JScrollPane(geoEntryList).apply { alignmentX = Component.LEFT_ALIGNMENT; preferredSize = Dimension(300, 90) },
            row(button(tr("s4a83113cc1")) { selectedGeo()?.let { (k, n) -> c.rollbackGeo(k, n) } },
                button(tr("sbd9f50b52e")) { selectedGeo()?.let { (k, n) -> c.removeGeo(k, n) } }),
        ),
    )
    val component: Component get() = root

    init {
        ruleList.cellRenderer = javax.swing.ListCellRenderer { _, r, _, sel, _ ->
            JLabel((if (r.invert) tr("sd3fe4abc97") else "") + "${kindLabels[r.kind]}  ${r.value}" + (if (r.group.isNotBlank()) " [${r.group}]" else "") + "  →  ${targetName(r.target)}").apply {
                isOpaque = true; background = if (sel) ruleList.selectionBackground else ruleList.background
            }
        }
        groupList.cellRenderer = javax.swing.ListCellRenderer { _, g, _, sel, _ ->
            JLabel(t("s46fd8dc988", "◎ {0} · {1}: ", g.name, if (g.type == RouteGroup.TYPE_URLTEST) tr("s0000000001") else tr("s0000000002")) + g.members.joinToString { targetName(it) }).apply {
                isOpaque = true; background = if (sel) groupList.selectionBackground else groupList.background
            }
        }
        resList.cellRenderer = javax.swing.ListCellRenderer { _, r, _, sel, _ ->
            JLabel(t("s18f0eb0015", "<html><b>{0} из {1} ({2}%)</b> ", r.ok, r.total, r.percent) + r.groups.joinToString(" · ") { "${it.name} ${it.ok}/${it.total}" } + "<br><font size='-2' color='#667075'>${r.strategy.take(90)}</font></html>").apply {
                isOpaque = true; background = if (sel) resList.selectionBackground else resList.background
            }
        }
        geoHours.addActionListener { if (!quiet.on) c.setGeo { it.copy(intervalHours = (geoHours.selectedItem as String).toInt()) } }
        geoIp.addActionListener { if (!quiet.on) c.setGeo { it.copy(ipSource = GeoSources.ALL[geoIp.selectedIndex].id) } }
        geoSite.addActionListener { if (!quiet.on) c.setGeo { it.copy(siteSource = GeoSources.ALL[geoSite.selectedIndex].id) } }
        scopeLaunchProbeCollector()
        // Смена движка (0.8.6-b2): прокси — ByeDPI / SpoofDPI, пакетный — zapret / zapret2; контроллер сам решает, менять ли стратегию.
        engineBox.addActionListener { if (!quiet.on) engineIds.getOrNull(engineBox.selectedIndex)?.let { c.setDpiEngine(it) } }
        wizLevel.addActionListener { if (!quiet.on) c.setProbe { it.copy(scan = ru.gidravpn.hydra.data.dpi.DpiScanLevel.entries.getOrElse(wizLevel.selectedIndex) { ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK }) } }
        wizProto.addActionListener { if (!quiet.on) c.setProbe { it.copy(protocol = DpiProbe.Protocol.entries.getOrElse(wizProto.selectedIndex) { DpiProbe.Protocol.AUTO }) } }
    }

    private fun scopeLaunchProbeCollector() {
        // Состояние мастера обновляется потоком контроллера — подписываемся в потоке Swing.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Swing).launch { c.dpiProbe.collect { st -> renderProbe(st) } }
    }

    private fun renderProbe(st: DpiProbeUi) {
        wizStatus.text = when {
            st.error != null -> st.error
            st.running -> t("sc6c8edf9b6", "Проверено {0} из {1}…", st.done, st.total)
            st.finished -> when {
                // Выбранного протокола платформа не умеет — честно, без поддельных результатов.
                !st.unavailable.isEmpty() && st.results.isEmpty() && st.baseline == null -> tr("s40bef1954b")
                // Всё открывается без обхода (quick / standard стратегии не проверяют).
                st.results.isEmpty() && (st.baseline?.percent ?: 0) >= 95 -> tr("sa037d95ac1")
                (st.results.firstOrNull()?.ok ?: 0) == 0 -> tr("s580bde6d5c")
                else -> tr("s7e514302dc")
            }
            else -> ""
        }
        wizDiag.text = diagnosis(st)
        wizBaseline.text = st.baseline?.let { b ->
            if (b.percent >= 95) t("s948f691697", "Без обхода уже открывается {0}% сайтов — скорее всего, обход вам не нужен.", b.percent) else t("sbb8407c3fa", "Без обхода открывается только {0}% сайтов.", b.percent)
        }.orEmpty()
        resModel.clear(); st.results.forEach { resModel.addElement(it) }
    }

    private fun startProbe() {
        val picked = wizGroups.filter { it.value.isSelected }.keys
        val level = ru.gidravpn.hydra.data.dpi.DpiScanLevel.entries.getOrElse(wizLevel.selectedIndex) { ru.gidravpn.hydra.data.dpi.DpiScanLevel.QUICK }
        val proto = DpiProbe.Protocol.entries.getOrElse(wizProto.selectedIndex) { DpiProbe.Protocol.AUTO }
        when (val choice = choice()) {
            is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Proxy -> c.probeDpi(wizSite.text, level, proto, picked)
            is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet -> c.probePacket(choice.engine, wizSite.text, level, proto, picked)
        }
    }

    /** Что выбрано в списке «Движок». */
    private fun choice(): ru.gidravpn.hydra.desktop.core.DpiEngineChoice {
        val s = uiNow?.data?.settings
        return ru.gidravpn.hydra.desktop.core.dpiEngineChoice(s?.dpiEngine.orEmpty(), s?.routing?.routes?.dpi?.engine ?: ru.gidravpn.hydra.data.dpi.DpiEngine.BYEDPI)
    }

    private fun protoTitle(p: DpiProbe.Protocol): String = when (p) {
        DpiProbe.Protocol.AUTO -> tr("s44df921578")
        DpiProbe.Protocol.TLS12 -> tr("s5969c26603")
        DpiProbe.Protocol.TLS13 -> tr("sf9c45a2415")
        DpiProbe.Protocol.HTTP3 -> tr("sca674b5877")
    }

    /** Диагноз мастера одной строкой на каждую проблему (те же тексты, что в обычном окне Hydra). */
    private fun diagnosis(st: DpiProbeUi): String {
        if (!(st.finished || st.unresolved.isNotEmpty())) return ""
        val lines = mutableListOf<String>()
        val names = { s: Set<String> -> s.joinToString(", ") { groupLabel(it) } }
        if (st.ipBlocked.isNotEmpty()) lines += t("s9aaecf2759", "{0}: серверы не отвечают даже на уровне TCP — провайдер блокирует по IP. Обход DPI здесь не поможет, подключитесь через VPN-сервер.", names(st.ipBlocked))
        if (st.dnsHijack.isNotEmpty()) lines += t("s896d56a92c", "{0}: DNS отдаёт только заглушки вместо адресов — провайдер подменяет DNS. Обход DPI это не исправит: выберите шифрованный «DNS (внутри туннеля)».", names(st.dnsHijack))
        if (st.dnsMismatch.isNotEmpty()) lines += t("scf0100f5d0", "{0}: системный DNS отвечает иначе, чем публичный (8.8.8.8, 1.1.1.1), — ни один адрес сайта не совпал. Провайдер может подменять DNS. Обход DPI это не исправит: выберите шифрованный «DNS (внутри туннеля)».", names(st.dnsMismatch))
        if (st.httpRedirect.isNotEmpty()) lines += t("s72fbd2526f", "{0}: по обычному HTTP провайдер отвечает редиректом на чужой сайт — DPI подменяет ответы, обход нужен.", names(st.httpRedirect))
        if (st.unresolved.isNotEmpty()) lines += t("s041bcff34c", "{0}: домены не разрешаются в IP-адреса. Проверьте подключение и DNS.", names(st.unresolved))
        // 0.8.6 (blockcheck2, check_dpi_ip_block): подмена IP; curl_test_https_tls12 / tls13 без обхода.
        if (st.ipSubstituted.isNotEmpty()) lines += t("s3be689c041", "{0}: открывается, если соединяться с чужим адресом — провайдер блокирует по IP, а не по имени. Стратегии обхода DPI здесь не помогут, подключитесь через VPN-сервер.", names(st.ipSubstituted))
        if (st.sniBlock.isNotEmpty()) lines += t("s73a645dff8", "{0}: адреса отвечают, но соединение режется по имени домена — именно для этого нужны стратегии обхода DPI.", names(st.sniBlock))
        if (st.tls12Opens.isNotEmpty()) lines += t("s68f2dfbec9", "{0}: без обхода сайт открывается по принудительному TLS 1.2, но не по TLS 1.3 — DPI режет соединения TLS 1.3.", names(st.tls12Opens))
        if (st.tls13Opens.isNotEmpty()) lines += t("sd433d57997", "{0}: без обхода сайт открывается по принудительному TLS 1.3, но не по TLS 1.2 — DPI режет соединения TLS 1.2.", names(st.tls13Opens))
        if (st.cleanUnavailable) lines += t("scb69688e80", "{0} не открывается без обхода — проверка подмены IP пропущена.", uiNow?.data?.settings?.routing?.routes?.dpi?.probe?.cleanHost ?: DpiProbe.CLEAN_HOST)
        return lines.joinToString("\n")
    }

    /** Название группы сайтов (как в чекбоксах мастера) либо её ключ. */
    private fun groupLabel(g: String): String = when (g) {
        "youtube" -> "YouTube"; "discord" -> "Discord"; "telegram" -> "Telegram"; "general" -> tr("sfdd17d17b5"); else -> g
    }

    private fun addRule() {
        val v = ruleValue.text.trim()
        if (v.isEmpty()) return
        val target = allTargets().getOrNull(ruleTarget.selectedIndex) ?: return
        c.addRouteRule(RouteRule(kinds[ruleKind.selectedIndex], v, target, ruleNot.isSelected, ruleGroup.text.trim()))
        ruleValue.text = ""
    }

    private fun addGroup() {
        val name = groupName.text.trim()
        val members = memberList.selectedValuesList.mapNotNull { label -> membersFor().firstOrNull { targetName(it) == label } }
        if (name.isEmpty() || members.isEmpty()) return
        c.addRouteGroup(RouteGroup(name, if (groupType.selectedIndex == 0) RouteGroup.TYPE_URLTEST else RouteGroup.TYPE_SELECTOR, members))
        groupName.text = ""
    }

    private fun membersFor() = listOf(RouteTarget.PROXY, RouteTarget.DIRECT, RouteTarget.DPI) + nodes().map { RouteTarget.node(it.id) }

    private fun chainable() = servers.filter { it.protocolId in setOf("vless", "vmess", "trojan", "ss") }

    private fun applyChain() {
        val s = chainable().getOrNull(chainServer.selectedIndex) ?: return
        val options = listOf<String?>(null, RouteTarget.DPI) + nodes().filter { it.id != s.id }.map { RouteTarget.node(it.id) }
        c.setServerVia(s, options.getOrNull(chainVia.selectedIndex))
    }

    private fun addExtra(site: Boolean) {
        val n = geoName.text.trim().lowercase()
        if (n.isEmpty()) return
        c.setGeo { if (site) it.copy(extraSite = (it.extraSite + n).distinct()) else it.copy(extraIp = (it.extraIp + n).distinct()) }
        geoName.text = ""
    }

    private fun addCustom() {
        val n = customName.text.trim().lowercase(); val u = customUrl.text.trim()
        if (n.isEmpty() || !u.startsWith("https://")) return
        val kind = if (customKind.selectedIndex == 0) GeoKind.IP else GeoKind.SITE
        val type = customType.selectedItem as String
        c.setGeo { it.copy(custom = it.custom.filterNot { x -> x.kind == kind && x.name == n } + CustomGeoSource(kind, n, u, type)) }
        customName.text = ""; customUrl.text = ""
    }

    private fun selectedGeo(): Pair<GeoKind, String>? = geoEntryList.selectedValue?.substringBefore(' ')?.let { key ->
        GeoKind.fromDir(key.substringBefore('/'))?.let { it to key.substringAfter('/') }
    }

    private fun currentPresets() = DpiStrategies.presets(
        (choice() as? ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Proxy)?.engine ?: uiNow?.data?.settings?.routing?.routes?.dpi?.engine ?: ru.gidravpn.hydra.data.dpi.DpiEngine.BYEDPI,
    )

    /** Стратегия по умолчанию движка. */
    private fun defaultStrategy(engine: ru.gidravpn.hydra.data.dpi.DpiEngine) = DpiStrategies.defaultFor(engine)

    override fun render(ui: UiState) {
        uiNow = ui
        servers = ui.data.servers
        val r = ui.data.settings.routing
        groups = r.routes.groups
        hint.text = if (ui.active) tr("s7041f1744e") else ""
        hint.isVisible = ui.active
        val dpiOk = Platform.bundledDpi(r.routes.dpi.engine) != null
        // Движок в списке (0.8.6-b2): ByeDPI, SpoofDPI и пакетные zapret / zapret2, где входят в сборку.
        val choice = choice()
        val engines = ru.gidravpn.hydra.data.dpi.DpiEngine.entries.map { it.id to it.label } +
            ru.gidravpn.hydra.desktop.core.ZapretEngine.entries
                .filter { c.packetAvailable(it) || (choice is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet && choice.engine == it) }
                .map { it.id to it.title }
        quiet.run {
            if (engines.map { it.first } != engineIds) {
                engineIds = engines.map { it.first }
                engineBox.removeAllItems(); engines.forEach { engineBox.addItem(it.second) }
            }
            engineBox.selectedIndex = engineIds.indexOf(when (choice) {
                is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Proxy -> choice.engine.id
                is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet -> choice.engine.id
            }).coerceAtLeast(0)
        }
        val proxyChoice = choice as? ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Proxy
        wizWarn.text = when (choice) {
            is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Proxy -> t("s70a8b2c1bf", "{0} не вошёл в эту сборку — подбор недоступен.", choice.engine.label)
            is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet -> t("s415042182c", "{0} не вошёл в эту сборку — подбор недоступен.", choice.engine.title)
        }
        wizWarn.isVisible = when (choice) {
            is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Proxy -> !dpiOk
            is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet -> !c.packetAvailable(choice.engine)
        }
        // 0.8.6: пакетный движок правит пакеты всех программ — и проверки мастера; результат тогда ничего не говорит о стратегии.
        zapret2Hint.isVisible = ui.zapret2Running
        // Профиль «Обход DPI» — для прокси-движков; результат пакетного движка сохраняется в его «Свою» стратегию.
        saveProfile.isEnabled = c.dpiProbe.value.packetEngine == null

        proxyBox.isVisible = proxyChoice != null
        ru.gidravpn.hydra.desktop.core.ZapretEngine.entries.forEach { e ->
            val show = choice is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet && choice.engine == e
            packetPanels.getValue(e).component.isVisible = show
            if (show) packetPanels.getValue(e).render(ui)
        }

        dpiOn.set(r.routes.dpi.enabled, dpiOk)
        strategy.sync(r.routes.dpi.strategy)
        quiet.run {
            wizLevel.selectedIndex = ru.gidravpn.hydra.data.dpi.DpiScanLevel.entries.indexOf(r.routes.dpi.probe.scan)
            wizProto.selectedIndex = DpiProbe.Protocol.entries.indexOf(r.routes.dpi.probe.protocol)
            presets.removeAllItems(); currentPresets().forEach { s -> presets.addItem(s.take(90)) }
            presets.selectedItem = presets.itemCount.let { n -> if (r.routes.dpi.strategy in currentPresets()) r.routes.dpi.strategy.take(90) else null }
        }

        fillModel(ruleModel, r.routes.rules.filter { it.kind != RouteKind.APP })
        fillModel(groupModel, r.routes.groups)

        quiet.run {
            val prevT = ruleTarget.selectedIndex
            ruleTarget.removeAllItems(); allTargets().forEach { ruleTarget.addItem(targetName(it)) }
            if (prevT in 0 until ruleTarget.itemCount) ruleTarget.selectedIndex = prevT
            memberModel.clear(); membersFor().forEach { memberModel.addElement(targetName(it)) }
            val prevS = chainServer.selectedIndex
            chainServer.removeAllItems(); chainable().forEach { chainServer.addItem(it.name) }
            if (prevS in 0 until chainServer.itemCount) chainServer.selectedIndex = prevS
            chainVia.removeAllItems()
            chainVia.addItem(tr("s1667336ad3")); chainVia.addItem(tr("s391eb47591"))
            chainable().getOrNull(chainServer.selectedIndex)?.let { s -> nodes().filter { it.id != s.id }.forEach { chainVia.addItem(it.name) } }
            geoHours.selectedItem = r.geo.intervalHours.toString()
            geoIp.selectedIndex = GeoSources.ALL.indexOfFirst { it.id == r.geo.ipSource }.coerceAtLeast(0)
            geoSite.selectedIndex = GeoSources.ALL.indexOfFirst { it.id == r.geo.siteSource }.coerceAtLeast(0)
        }
        chainInfo.text = chainable().joinToString("\n") { s ->
            t("s931632c271", "{0}: {1}", s.name, viaOf(s)?.let { targetName(it) } ?: tr("s0000000003"))
        }
        geoAuto.set(r.geo.autoUpdate)
        geoExtraInfo.text = (r.geo.extraIp.map { "geoip: $it" } + r.geo.extraSite.map { "geosite: $it" } + r.geo.custom.map { "${it.kind.dir}/${it.name} ← ${it.url}" })
            .joinToString("\n").ifEmpty { tr("sdef58b0488") }
        val df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
        geoEntries.clear()
        Platform.geoStore.entries().forEach { e ->
            geoEntries.addElement(t("s0c190c18ae", "{0}/{1} · {2} · {3} КБ · {4}", e.kind.dir, e.name, e.source, e.size / 1024, df.format(java.util.Date(e.updatedAt))) + if (e.hasPrev) tr("s04806cbd98") else "")
        }
    }

    private fun <T> fillModel(model: DefaultListModel<T>, items: List<T>) {
        if ((0 until model.size()).map { model.getElementAt(it) } == items) return
        model.clear(); items.forEach { model.addElement(it) }
    }
}
