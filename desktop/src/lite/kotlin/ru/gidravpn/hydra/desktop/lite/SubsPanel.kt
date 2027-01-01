package ru.gidravpn.hydra.desktop.lite

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import ru.gidravpn.hydra.data.model.Subscription
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.UiState
import java.awt.BorderLayout
import java.awt.Component
import javax.swing.BorderFactory
import javax.swing.DefaultListModel
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel

/** Подписки: адрес выдаёт панель (Remnawave, Marzban, 3x-ui и др.). */
internal class SubsPanel(private val c: AppController) : JPanel(BorderLayout()), Renderable {
    private val quiet = Quiet()
    private val model = DefaultListModel<Subscription>()
    private val list = JList(model)
    private val url = Field(30, quiet)
    private val name = Field(14, quiet)
    private val refreshOne = button(tr("sc2f668e54f")) { chosen()?.let { c.refreshSubscription(it.id) } }
    private val refreshAll = button(tr("s29b7dd6086")) { c.refreshAll() }
    private val delete = button(tr("s86ea33aef5")) {
        chosen()?.let { s -> if (confirmDelete(t("s8daf4e69df", "Удалить подписку «{0}» вместе с её серверами?", s.displayName))) c.deleteSubscription(s.id) }
    }
    private val auto = Check(tr("s8baaa2685e"), quiet) { on -> chosen()?.let { c.setSubscriptionAutoUpdate(it.id, if (on) 12 else 0) } }
    private var last: UiState? = null
    private var ui: UiState? = null

    private fun chosen(): Subscription? = list.selectedValue

    init {
        border = BorderFactory.createEmptyBorder(8, 10, 8, 10)
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.cellRenderer = ListCellRenderer<Subscription> { _, s, _, isSel, _ -> cell(s, isSel) }
        list.addListSelectionListener { updateButtons() }
        val addBtn = button(tr("s559a87f7cc")) { c.addSubscription(url.text, name.text); url.text = ""; name.text = "" }
        url.addActionListener { addBtn.doClick() }
        add(
            column(
                row(JLabel(tr("s5237437605")), url),
                row(JLabel(tr("s37e1ddf1dc")), name, addBtn),
                gap = 4,
            ),
            BorderLayout.NORTH,
        )
        add(JScrollPane(list), BorderLayout.CENTER)
        add(column(auto, row(refreshOne, refreshAll, delete), gap = 2), BorderLayout.SOUTH)
    }

    private fun cell(s: Subscription, isSel: Boolean): Component {
        val count = ui?.data?.servers?.count { it.subscriptionId == s.id } ?: 0
        val parts = buildList {
            add(t("s20c052aa45", "серверов: {0}", count))
            if (s.totalBytes > 0) add(t("sdbdb27646e", "трафик {0} из {1}", bytes(s.usedBytes), bytes(s.totalBytes)))
            else if (s.usedBytes > 0) add(t("s3b20550b0a", "трафик {0}", bytes(s.usedBytes)))
            if (s.expireAt > 0) add(t("s7f277057d8", "до {0}", dateOf(s.expireAt * 1000)))
            if (s.lastUpdated > 0) add(t("s12910d4c4d", "обновлена {0}", dateOf(s.lastUpdated, time = true)))
            add(if (s.autoUpdateHours > 0) t("s53c0d4c002", "автообновление: {0} ч", s.autoUpdateHours) else tr("s9657b4c74c"))
        }
        val busy = ui?.updatingSubs?.contains(s.id) == true
        val err = if (s.lastError.isNotEmpty()) t("s81d6c27850", "<br><font color='#C62828' size='-1'>Ошибка: {0}</font>", esc(s.lastError)) else ""
        return JLabel(t("sfd4a900ab0", "<html><b>{0}</b>{1}", esc(s.displayName), if (busy) tr("s0000000004") else "") +
            "<br><font color='#667075' size='-1'>${esc(parts.joinToString(" · "))}</font>$err</html>").apply {
            isOpaque = true
            border = BorderFactory.createEmptyBorder(3, 6, 3, 6)
            background = if (isSel) list.selectionBackground else list.background
        }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun updateButtons() {
        val s = chosen()
        refreshAll.isEnabled = model.size() > 0
        refreshOne.isEnabled = s != null && ui?.updatingSubs?.contains(s.id) != true
        delete.isEnabled = s != null && ui?.active != true
        auto.set(s != null && s.autoUpdateHours > 0, s != null)
    }

    override fun render(ui: UiState) {
        this.ui = ui
        val prev = last
        if (prev == null || prev.data.subscriptions != ui.data.subscriptions || prev.data.servers.size != ui.data.servers.size ||
            prev.updatingSubs != ui.updatingSubs) {
            val keep = chosen()?.id
            model.clear()
            ui.data.subscriptions.forEach { model.addElement(it) }
            keep?.let { id -> ui.data.subscriptions.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { list.selectedIndex = it } }
        }
        last = ui
        updateButtons()
    }
}
