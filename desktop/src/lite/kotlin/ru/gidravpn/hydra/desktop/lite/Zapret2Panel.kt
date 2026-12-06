package ru.gidravpn.hydra.desktop.lite

import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.ConnectionMode
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.core.Zapret2Args
import ru.gidravpn.hydra.desktop.core.Zapret2Preset
import java.awt.Component
import java.awt.Dimension
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * Hydra Classic, вкладка «zapret2» (0.8.6): перехват на уровне пакетов через winws2 — только Windows 10+. Работает
 * отдельно от профиля «Обход DPI»: winws2 не прокси, он правит пакеты всех программ, пока его не остановят.
 */
internal class Zapret2Panel(private val c: AppController, private val onRelaunchAdmin: () -> Unit) : Renderable {
    private val quiet = Quiet()
    private val state = bold("", 13f)
    private val error = note("", Danger)
    private val relaunch = button("Перезапустить от администратора", onRelaunchAdmin)
    private val start = button("Запустить") { c.startZapret2() }
    private val stop = button("Остановить") { c.stopZapret2() }
    private val preset = JComboBox(Zapret2Preset.entries.map { it.title }.toTypedArray())
    private val presetNote = note("")
    private val strategy = note("")
    private val custom = JTextArea(4, 64).apply { lineWrap = true; wrapStyleWord = true }
    private val customError = note("", Danger)
    private val saveCustom = button("Сохранить стратегию") {
        c.updateZapret2 { it.copy(custom = custom.text.trim()) }
    }
    private val debug = Check("Писать в журнал подробный вывод winws2 (--debug=1)", quiet) { v -> c.updateZapret2 { it.copy(debug = v) } }

    val component: Component = page(
        bold("zapret2 — обход DPI на уровне пакетов", 14f),
        note("winws2 (zapret2) перехватывает исходящие пакеты программ этой системы, режет и подменяет их, чтобы DPI провайдера не узнал сайт. " +
            "Не VPN: ваш IP он не скрывает. Работает независимо от профиля «Обход DPI» и не заменяет его."),
        section("Состояние",
            state,
            error,
            row(start, stop),
            relaunch,
            note("TUN и PPTP забирают маршрут по умолчанию: подменённые пакеты уйдут в туннель. С режимом «Системный прокси» zapret2 работает; " +
                "при подключении в режиме TUN или PPTP он останавливается."),
        ),
        section("Стратегия",
            row(JLabel("Готовая:"), preset),
            presetNote,
            strategy,
            JScrollPane(custom),
            customError,
            saveCustom,
        ),
        section("Подробный лог", debug),
    )

    init {
        preset.addActionListener { if (!quiet.on) c.updateZapret2 { it.copy(preset = Zapret2Preset.entries.getOrElse(preset.selectedIndex) { Zapret2Preset.DEFAULT }) } }
        custom.document.addDocumentListener(object : DocumentListener {
            private fun changed() {
                if (!quiet.on) customError.text = Zapret2Args.build(ru.gidravpn.hydra.desktop.core.Zapret2Settings(Zapret2Preset.CUSTOM, custom.text)).error.orEmpty()
            }
            override fun insertUpdate(e: DocumentEvent?) = changed()
            override fun removeUpdate(e: DocumentEvent?) = changed()
            override fun changedUpdate(e: DocumentEvent?) = changed()
        })
    }

    override fun render(ui: UiState) {
        val s = ui.data.settings.zapret2
        val check = Zapret2Args.build(s)
        state.foreground = if (ui.zapret2Running) Accent else Muted
        state.text = when {
            ui.zapret2Running -> "Перехват идёт."
            ui.zapret2Busy -> "Запуск или остановка…"
            ui.active && ui.operationalSettings?.mode == ConnectionMode.TUN ->
                "Остановлен: Hydra подключена в режиме TUN. Отключите Hydra или выберите «Системный прокси»."
            !c.zapret2Available -> "Остановлен: для zapret2 нужны Windows 10 или новее (x64 или x86)."
            else -> "Остановлен."
        }
        error.text = ui.zapret2Error.orEmpty()
        error.isVisible = error.text.isNotEmpty()
        relaunch.isVisible = c.zapret2Available && !c.isElevated && c.elevationAvailable
        start.isEnabled = !ui.zapret2Busy && !ui.zapret2Running && check.error == null
        stop.isEnabled = !ui.zapret2Busy && ui.zapret2Running
        quiet.run {
            preset.selectedIndex = Zapret2Preset.entries.indexOf(s.preset)
            presetNote.text = s.preset.note
            strategy.text = s.strategy
            val isCustom = s.preset == Zapret2Preset.CUSTOM
            strategy.isVisible = !isCustom
            custom.isVisible = isCustom
            customError.isVisible = isCustom
            saveCustom.isVisible = isCustom
            if (isCustom && !custom.isFocusOwner && custom.text != s.custom) custom.text = s.custom
        }
        debug.set(s.debug)
    }
}
