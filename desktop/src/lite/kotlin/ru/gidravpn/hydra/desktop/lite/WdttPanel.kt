package ru.gidravpn.hydra.desktop.lite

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
    private val connect = button("Подключить") { c.wdttToggle() }
    private val link = JTextArea(2, 48).apply { lineWrap = true; wrapStyleWord = true }
    private val add = button("Добавить") { c.import(link.text); link.text = "" }
    private val log = JTextArea(8, 64).apply {
        isEditable = false; font = Font(Font.MONOSPACED, Font.PLAIN, 12); lineWrap = false
    }
    private val guest = note("")
    private val reset = button("Сбросить гостя") { c.resetWdttGuest() }
    private val serversBox = column()

    val component: Component = page(
        bold("WDTT — WireGuard через TURN-релеи ВКонтакте", 14f),
        section("Подключение без профиля",
            note("WDTT подключается гостем VK Teams: аккаунт ВКонтакте и капча не нужны. Нужна ссылка qwdtt:// от владельца сервера wdtt-server."),
            server,
            state,
            row(connect),
            note("Добавить сервер по ссылке:"),
            link,
            row(add),
        ),
        section("Статус и журнал", JScrollPane(log)),
        section("Сброс гостевого аккаунта",
            note("Клиент сам регистрирует гостя VK Teams и хранит его учётные данные около 8 часов. Сброс удаляет сохранённого гостя: при следующем подключении будет зарегистрирован новый."),
            row(guest, reset),
        ),
        section("Список серверов WDTT", serversBox),
    )

    private var serversShown = listOf<Long>()

    override fun render(ui: UiState) {
        val wdtt = ui.data.servers.filter { it.protocol == Protocol.WDTT }
        val selectedId = ui.data.settings.selectedServerId
        val target = wdtt.firstOrNull { it.id == selectedId }
        val active = ui.active || ui.status == Status.STOPPING
        state.text = when {
            !c.wdttAvailable -> "Клиент WDTT не вошёл в эту сборку."
            !ui.data.settings.engines.wdtt -> "WDTT выключен: Настройки → Движки."
            wdtt.isEmpty() -> "Серверов WDTT пока нет — добавьте ссылку qwdtt:// ниже."
            target == null -> "Выберите сервер WDTT в списке ниже."
            else -> ""
        }
        state.foreground = if (state.text.isEmpty()) Muted else Danger
        server.text = "Сервер WDTT: ${target?.name ?: "—"}"
        connect.text = if (active) "Отключить" else "Подключить"
        connect.isEnabled = active || target != null
        add.isEnabled = link.text.isNotBlank()
        val status = when (ui.status) {
            Status.CONNECTED -> "Подключено"
            Status.CONNECTING -> "Подключение…"
            Status.STOPPING -> "Отключение…"
            Status.ERROR -> "Ошибка"
            Status.DISCONNECTED -> "Отключено"
        }
        val lines = listOf("Состояние: $status" + (ui.selected?.let { " · ${it.name}" } ?: "")) +
            (if (ui.log.isEmpty()) listOf("Журнал пуст.") else ui.log.takeLast(40))
        if (log.text.lines().dropLast(1) != lines) {
            log.text = lines.joinToString("\n")
            log.caretPosition = 0
        }
        val saved = c.wdttGuestSaved()
        guest.text = if (saved) "Гость сохранён на этом компьютере." else "Сохранённого гостя нет."
        reset.isEnabled = saved && !ui.active

        if (serversShown != wdtt.map { it.id }) {
            serversShown = wdtt.map { it.id }
            serversBox.removeAll()
            if (wdtt.isEmpty()) serversBox.add(note("Серверов WDTT пока нет."))
            wdtt.forEach { s ->
                val pick = JButton("Выбрать").apply { addActionListener { c.select(s.id) } }
                serversBox.add(row(
                    note("${s.name} — ${s.address}:${s.port}" + if (s.pingMs >= 0) " · ${s.pingMs} ms" else ""),
                    pick,
                ))
            }
            serversBox.revalidate()
        }
    }
}
