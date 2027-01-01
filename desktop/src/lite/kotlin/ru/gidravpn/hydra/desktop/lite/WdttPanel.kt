package ru.gidravpn.hydra.desktop.lite

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.Status
import ru.gidravpn.hydra.desktop.UiState
import java.awt.Component
import java.awt.Font
import javax.swing.JButton
import javax.swing.JScrollPane
import javax.swing.JTextArea

/**
 * Hydra Classic, вкладка «WDTT» (0.8.6): подключение гостем VK Teams, состояние и журнал, сброс гостя, список
 * серверов WDTT. Туннель — тот же, что с Главной ([AppController.wdttToggle]).
 */
internal class WdttPanel(private val c: AppController) : Renderable {
    private val state = bold("", 13f)
    private val server = note("")
    private val connect = button(tr("s124298ec71")) { c.wdttToggle() }
    private val link = JTextArea(2, 48).apply { lineWrap = true; wrapStyleWord = true }
    private val add = button(tr("s559a87f7cc")) { c.import(link.text); link.text = "" }
    private val log = JTextArea(8, 64).apply {
        isEditable = false; font = Font(Font.MONOSPACED, Font.PLAIN, 12); lineWrap = false
    }
    private val guest = note("")
    private val reset = button(tr("s9a5360d5df")) { c.resetWdttGuest() }
    private val serversBox = column()

    val component: Component = page(
        bold(tr("s2d309f3ac8"), 14f),
        section(tr("se066379e76"),
            note(tr("s3e52cce404")),
            server,
            state,
            row(connect),
            note(tr("s8962719379")),
            link,
            row(add),
        ),
        section(tr("s4e1e81b1a8"), JScrollPane(log)),
        section(tr("s1037f58db1"),
            note(tr("s697be04fd2")),
            row(guest, reset),
        ),
        section(tr("s30e3f2e6d9"), serversBox),
    )

    private var serversShown = listOf<Long>()

    override fun render(ui: UiState) {
        val wdtt = ui.data.servers.filter { it.protocol == Protocol.WDTT }
        val selectedId = ui.data.settings.selectedServerId
        val target = wdtt.firstOrNull { it.id == selectedId }
        val active = ui.active || ui.status == Status.STOPPING
        state.text = when {
            !c.wdttAvailable -> tr("seac99e2731")
            !ui.data.settings.engines.wdtt -> tr("s97120d25b8")
            wdtt.isEmpty() -> tr("s8b0ef0e4ff")
            target == null -> tr("s6d316a10ea")
            else -> ""
        }
        state.foreground = if (state.text.isEmpty()) Muted else Danger
        server.text = t("s6e3acd4ffb", "Сервер WDTT: {0}", target?.name ?: "—")
        connect.text = if (active) tr("s94d07a2171") else tr("s124298ec71")
        connect.isEnabled = active || target != null
        add.isEnabled = link.text.isNotBlank()
        val status = when (ui.status) {
            Status.CONNECTED -> tr("s20bebc0c62")
            Status.CONNECTING -> tr("s40b27edf9a")
            Status.STOPPING -> tr("sd29bd26fab")
            Status.ERROR -> tr("s72aecd9ad8")
            Status.DISCONNECTED -> tr("s9d30b977c4")
        }
        val lines = listOf(t("sf5e4299031", "Состояние: {0}", status) + (ui.selected?.let { " · ${it.name}" } ?: "")) +
            (if (ui.log.isEmpty()) listOf(tr("sb21bfe848b")) else ui.log.takeLast(40))
        if (log.text.lines().dropLast(1) != lines) {
            log.text = lines.joinToString("\n")
            log.caretPosition = 0
        }
        val saved = c.wdttGuestSaved()
        guest.text = if (saved) tr("sf9edfe1f93") else tr("s6ebf88f637")
        reset.isEnabled = saved && !ui.active

        if (serversShown != wdtt.map { it.id }) {
            serversShown = wdtt.map { it.id }
            serversBox.removeAll()
            if (wdtt.isEmpty()) serversBox.add(note(tr("s424ed5fc5e")))
            wdtt.forEach { s ->
                val pick = JButton(tr("sfe4b0c80f0")).apply { addActionListener { c.select(s.id) } }
                serversBox.add(row(
                    note("${s.name} — ${s.address}:${s.port}" + if (s.pingMs >= 0) " · ${s.pingMs} ms" else ""),
                    pick,
                ))
            }
            serversBox.revalidate()
        }
    }
}
