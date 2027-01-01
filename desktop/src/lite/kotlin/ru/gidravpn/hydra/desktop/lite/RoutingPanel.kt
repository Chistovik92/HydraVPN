package ru.gidravpn.hydra.desktop.lite

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import ru.gidravpn.hydra.data.model.GeoRoutingMode
import ru.gidravpn.hydra.data.model.NetRuleType
import ru.gidravpn.hydra.data.model.NetworkRule
import ru.gidravpn.hydra.data.model.SplitTunnelMode
import ru.gidravpn.hydra.data.model.countryName
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.RoutingProfile
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.core.Processes
import java.awt.Component
import java.awt.Dimension
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File
import javax.swing.ButtonGroup
import javax.swing.DefaultListModel
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JScrollPane
import javax.swing.ListSelectionModel

/**
 * Маршрутизация: по приложениям (процессам), по сайтам и IP, по странам, профили — то же, что экран «Маршруты»
 * в обычной Hydra. Правила сохраняются в тех же файлах, поэтому настройки переносятся между сборками.
 */
internal class RoutingPanel(private val c: AppController) : Renderable {
    private val quiet = Quiet()
    private val hint = note("", Warn)

    // ---- по приложениям
    private val appRadios = modeRadios(tr("s2afea4996a"), tr("s69aae6e68c"), tr("s49693145da")) { m -> c.setAppMode(m) }
    private val appModel = DefaultListModel<String>()
    private val appList = JList(appModel).apply { visibleRowCount = 5 }
    private val appInput = Field(26, quiet)
    private val appBox = column()
    private val appEmpty = note(tr("s2b5b0259fe"), Warn)

    // ---- по сайтам и IP
    private val netRadios = modeRadios(tr("sd934aed196"), tr("sc7ed1bba81"), tr("s4f23f277a0")) { m -> c.setNetMode(m) }
    private val netModel = DefaultListModel<NetworkRule>()
    private val netList = JList(netModel).apply { visibleRowCount = 5 }
    private val netInput = Field(26, quiet)
    private val netTypes = listOf<Pair<NetRuleType?, String>>(
        null to tr("s5695330ffb"), NetRuleType.DOMAIN_SUFFIX to tr("sfa3b9864e1"), NetRuleType.DOMAIN to tr("sf50ff16f92"),
        NetRuleType.DOMAIN_KEYWORD to tr("s448a277e65"), NetRuleType.IP_CIDR to tr("s62a90f58b5"),
    )
    private val netType = JComboBox(netTypes.map { it.second }.toTypedArray())
    private val netBox = column()
    private val netEmpty = note(tr("s0479a95e34"), Warn)

    // ---- по странам
    private val geoDir = Platform.geoDir()
    private val geoCodes: List<Pair<String, String>> = geoDir?.let { File(it, "geoip").list()?.filter { n -> n.endsWith(".srs") }?.map { n -> n.removeSuffix(".srs") } }
        .orEmpty().sorted().map { it to countryName(it) }
    private val geoDomains: Set<String> = geoDir?.let { File(it, "geosite").list()?.map { n -> n.removeSuffix(".srs") }?.toSet() }.orEmpty()
    private val geoRadios = listOf(
        Radio(tr("sd934aed196"), quiet) { c.updateRouting { it.copy(geoMode = GeoRoutingMode.OFF) } },
        Radio(tr("s8a9c6e86c8"), quiet) { c.updateRouting { it.copy(geoMode = GeoRoutingMode.DIRECT) } },
        Radio(tr("s0233c7c774"), quiet) { c.updateRouting { it.copy(geoMode = GeoRoutingMode.VIA_PROXY) } },
    )
    private val geoSearch = Field(20, quiet) { refreshGeo() }
    private val geoModel = DefaultListModel<String>()
    private val geoList = JList(geoModel).apply { visibleRowCount = 7 }
    private val geoChosen = note("")
    private val geoBox = column()
    private var uiNow: UiState? = null

    // ---- профили
    private val profModel = DefaultListModel<RoutingProfile>()
    private val profList = JList(profModel).apply { visibleRowCount = 4; selectionMode = ListSelectionModel.SINGLE_SELECTION }

    private val root: javax.swing.JScrollPane = page(
        hint,
        section(tr("sa4b7d533a2"),
            note(tr("s83a2be4e85")),
            JScrollPane(profList).apply { alignmentX = Component.LEFT_ALIGNMENT; preferredSize = Dimension(300, 70) },
            row(
                button(tr("s768af67762")) { profList.selectedValue?.let { c.applyProfile(it.name) } },
                button(tr("s86ea33aef5")) { profList.selectedValue?.let { c.deleteProfile(it.name) } },
                button(tr("s56992a26ce")) {
                    val n = JOptionPane.showInputDialog(root, tr("s60140c77ca"), tr("sb64aab4daa"), JOptionPane.PLAIN_MESSAGE)
                    if (!n.isNullOrBlank()) c.saveProfile(n.trim().take(40))
                },
            ),
        ),
        section(tr("s809c36946f"),
            note(tr("scff967e1b1") +
                tr("see43327ae9")),
            *appRadios.first.toTypedArray(),
            appBox,
        ),
        section(tr("sc2e528dc47"),
            note(tr("s2844d139e9")),
            *netRadios.first.toTypedArray(),
            netBox,
        ),
        section(tr("s41c6158219"),
            *(if (geoDir == null) arrayOf<Component>(note(tr("s11f4bb72c7"), Warn))
            else arrayOf<Component>(*geoRadios.toTypedArray(), geoBox)),
        ),
    )
    val component: Component get() = root

    init {
        ButtonGroup().also { g -> geoRadios.forEach { g.add(it) } }
        // приложения
        appBox.add(row(appInput, button(tr("s559a87f7cc")) { c.addApps(listOf(appInput.text)); appInput.text = "" },
            button(tr("sb8f758147c")) { pickProcess() }))
        appBox.add(JScrollPane(appList).apply { alignmentX = Component.LEFT_ALIGNMENT; preferredSize = Dimension(300, 90) })
        appBox.add(row(button(tr("sa4f57fc17c")) { appList.selectedValuesList.forEach { c.removeApp(it) } }))
        appBox.add(appEmpty)
        // сайты и IP
        netBox.add(row(JLabel(tr("s2345ad64ab")), netType))
        netBox.add(row(netInput, button(tr("s559a87f7cc")) {
            val type = netTypes[netType.selectedIndex].first
            val parts = netInput.text.split(',', ' ', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            val failed = parts.filterNot { c.addNetRule(type, it) }
            netInput.text = failed.joinToString(", ")
        }))
        netBox.add(JScrollPane(netList).apply { alignmentX = Component.LEFT_ALIGNMENT; preferredSize = Dimension(300, 90) })
        netBox.add(row(button(tr("sa4f57fc17c")) { netList.selectedValuesList.forEach { c.removeNetRule(it) } }))
        netBox.add(netEmpty)
        netList.cellRenderer = javax.swing.ListCellRenderer { _, r, _, sel, _ ->
            val label = netTypes.firstOrNull { it.first == r.type }?.second ?: r.type.name
            JLabel("${r.value}   ($label)").apply {
                isOpaque = true
                background = if (sel) netList.selectionBackground else netList.background
            }
        }
        // страны
        geoBox.add(geoChosen)
        geoBox.add(note(t("sd355efc5be", "По доменам (geosite), кроме IP: {0}; для остальных стран — только IP-адреса.", geoDomains.sorted().joinToString(", ") { countryName(it) })))
        geoBox.add(row(JLabel(tr("sc40db6b165")), geoSearch))
        geoBox.add(JScrollPane(geoList).apply { alignmentX = Component.LEFT_ALIGNMENT; preferredSize = Dimension(300, 130) })
        geoList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val i = geoList.locationToIndex(e.point).takeIf { it >= 0 } ?: return
                val code = geoModel.getElementAt(i).substringAfterLast('[').substringBefore(']').lowercase()
                if (code.isNotEmpty()) c.toggleGeoCountry(code)
            }
        })
        profList.cellRenderer = javax.swing.ListCellRenderer { _, p, _, sel, _ ->
            JLabel(p.name).apply { isOpaque = true; background = if (sel) profList.selectionBackground else profList.background }
        }
    }

    private fun refreshGeo() {
        val ui = uiNow ?: return
        val r = ui.data.settings.routing
        val q = geoSearch.text.trim()
        val shown = if (q.isEmpty()) geoCodes.filter { it.first in r.geoCountries }
        else geoCodes.filter { (code, name) -> name.contains(q, true) || code.equals(q, true) }.sortedBy { it.second }.take(40)
        geoModel.clear()
        shown.forEach { (code, name) ->
            geoModel.addElement((if (code in r.geoCountries) "☑ " else "☐ ") + name + (if (code in geoDomains) tr("s08db52a18b") else " — IP") + "  [" + code.uppercase() + "]")
        }
    }

    private fun pickProcess() {
        val all = Processes.running()
        val model = DefaultListModel<Processes.Proc>().apply { all.distinctBy { it.name.lowercase() }.forEach { addElement(it) } }
        val list = JList(model).apply {
            selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION
            cellRenderer = javax.swing.ListCellRenderer { _, p, _, sel, _ ->
                JLabel("<html><b>${p.name}</b> <font color='#667075' size='-1'>${p.path}</font></html>").apply {
                    isOpaque = true; background = if (sel) selectionBackground else java.awt.Color.WHITE
                }
            }
        }
        if (all.isEmpty()) { JOptionPane.showMessageDialog(root, tr("s6d67b81053")); return }
        val ok = JOptionPane.showConfirmDialog(root, JScrollPane(list).apply { preferredSize = Dimension(520, 320) },
            tr("sf1b63dad1e"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE)
        if (ok == JOptionPane.OK_OPTION) c.addApps(list.selectedValuesList.map { it.name })
    }

    /** Три переключателя режима [SplitTunnelMode]; возвращает кнопки и функцию установки. */
    private fun modeRadios(off: String, include: String, exclude: String, onPick: (SplitTunnelMode) -> Unit): Pair<List<Radio>, List<SplitTunnelMode>> {
        val modes = listOf(SplitTunnelMode.OFF, SplitTunnelMode.INCLUDE, SplitTunnelMode.EXCLUDE)
        val radios = listOf(off, include, exclude).mapIndexed { i, label -> Radio(label, quiet) { onPick(modes[i]) } }
        ButtonGroup().also { g -> radios.forEach { g.add(it) } }
        return radios to modes
    }

    override fun render(ui: UiState) {
        uiNow = ui
        val s = ui.data.settings
        val r = s.routing
        hint.text = if (ui.active) tr("s7041f1744e") else ""
        hint.isVisible = ui.active

        appRadios.second.forEachIndexed { i, m -> appRadios.first[i].set(r.appMode == m) }
        appBox.isVisible = r.appMode != SplitTunnelMode.OFF
        appEmpty.isVisible = r.apps.isEmpty()
        fill(appModel, r.apps)
        netRadios.second.forEachIndexed { i, m -> netRadios.first[i].set(r.netMode == m) }
        netBox.isVisible = r.netMode != SplitTunnelMode.OFF
        netEmpty.isVisible = r.netRules.isEmpty()
        fill(netModel, r.netRules)
        fill(profModel, ui.data.profiles)

        val modes = listOf(GeoRoutingMode.OFF, GeoRoutingMode.DIRECT, GeoRoutingMode.VIA_PROXY)
        geoRadios.forEachIndexed { i, rb -> rb.set(r.geoMode == modes[i]) }
        geoBox.isVisible = r.geoMode != GeoRoutingMode.OFF
        geoChosen.text = if (r.geoCountries.isEmpty()) tr("s13126b3c70") else r.geoCountries.sorted().joinToString(", ") { countryName(it) }
        geoChosen.foreground = if (r.geoCountries.isEmpty()) Danger else Accent
        refreshGeo()
    }

    private fun <T> fill(model: DefaultListModel<T>, items: List<T>) {
        if (model.size() == items.size && items.indices.all { model.getElementAt(it) == items[it] }) return
        model.clear(); items.forEach { model.addElement(it) }
    }
}
