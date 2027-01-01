package ru.gidravpn.hydra.desktop.lite

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.ConnectionMode
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.core.Zapret1Preset
import ru.gidravpn.hydra.desktop.core.Zapret2Args
import ru.gidravpn.hydra.desktop.core.Zapret2Preset
import ru.gidravpn.hydra.desktop.core.Zapret2Settings
import ru.gidravpn.hydra.desktop.core.ZapretEngine
import ru.gidravpn.hydra.desktop.core.packetStrategy
import java.awt.Component
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * Hydra Classic, раздел пакетного движка вкладки «Обход DPI» (0.8.6-b2): zapret (`winws`) или zapret2 (`winws2`) —
 * перехват на уровне пакетов через WinDivert, только Windows 10+. Работает отдельно от профиля «Обход DPI»:
 * движок не прокси, он правит пакеты всех программ, пока его не остановят. Раздел показывается, когда этот движок
 * выбран в списке «Движок» ([DpiPanel]).
 */
internal class PacketPanel(private val c: AppController, private val engine: ZapretEngine, private val onRelaunchAdmin: () -> Unit) : Renderable {
    private val quiet = Quiet()
    private val state = bold("", 13f)
    private val error = note("", Danger)
    private val relaunch = button(tr("se51601547c"), onRelaunchAdmin)
    private val start = button(tr("s85ab1c5daf")) { c.startPacket(engine) }
    private val stop = button(tr("sd4f447c130")) { c.stopZapret2() }
    private val preset = JComboBox(packetPresetTitles)
    private val presetNote = note("")
    private val strategy = note("")
    private val custom = JTextArea(4, 64).apply { lineWrap = true; wrapStyleWord = true }
    private val customError = note("", Danger)
    private val saveCustom = button(tr("s515c23d710")) {
        c.updatePacket(engine) { it.copy(custom = custom.text.trim()) }
    }
    private val debug = Check(t("sd4cc217381", "Писать в журнал подробный вывод {0} (--debug)", engine.exe), quiet) { v -> c.updatePacket(engine) { it.copy(debug = v) } }

    val component: Component = section(
        t("s19e2bacba2", "{0} — перехват на уровне пакетов ({1})", engine, engine.exe),
        note(t("s3b5a520cab", "{0} перехватывает исходящие пакеты программ этой системы, режет и подменяет их, чтобы DPI провайдера не узнал сайт. ", engine) +
            tr("sc704a36265")),
        state,
        error,
        row(start, stop),
        relaunch,
        note(t("s695621cd1a", "TUN и PPTP забирают маршрут по умолчанию: подменённые пакеты уйдут в туннель. С режимом «Системный прокси» {0} работает; ", engine) +
            tr("s5f4197cb93")),
        row(JLabel(tr("s46d4c22cbf")), preset),
        presetNote,
        strategy,
        JScrollPane(custom),
        customError,
        saveCustom,
        debug,
    )

    init {
        preset.addActionListener { if (!quiet.on) c.updatePacket(engine) { it.copy(preset = Zapret2Preset.entries.getOrElse(preset.selectedIndex) { Zapret2Preset.DEFAULT }) } }
        custom.document.addDocumentListener(object : DocumentListener {
            private fun changed() {
                if (!quiet.on) customError.text = Zapret2Args.build(engine, Zapret2Settings(Zapret2Preset.CUSTOM, custom.text)).error.orEmpty()
            }
            override fun insertUpdate(e: DocumentEvent?) = changed()
            override fun removeUpdate(e: DocumentEvent?) = changed()
            override fun changedUpdate(e: DocumentEvent?) = changed()
        })
    }

    override fun render(ui: UiState) {
        val s = when (engine) {
            ZapretEngine.ZAPRET -> ui.data.settings.zapret
            ZapretEngine.ZAPRET2 -> ui.data.settings.zapret2
        }
        val check = Zapret2Args.build(engine, s)
        val available = c.packetAvailable(engine)
        val running = ui.zapret2Running && ui.packetEngine == engine
        state.foreground = if (running) Accent else Muted
        state.text = when {
            running -> t("s15398c3e18", "Перехват идёт: пакеты программ этой системы режутся и подменяются, пока {0} не остановлен.", engine)
            ui.zapret2Busy -> tr("s50f4824977")
            ui.zapret2Running -> t("s82ff109d69", "Остановлен: работает {0}. Остановите его, чтобы запустить {1}.", ui.packetEngine.title, engine)
            ui.active && ui.operationalSettings?.mode == ConnectionMode.TUN ->
                tr("s3cc56d5213")
            !available -> t("s83182b2994", "Остановлен: для {0} нужны Windows 10 или новее (x64 или x86).", engine)
            !c.isElevated -> t("s32eefd1013", "Остановлен: Hydra запущена без прав администратора — {0}.exe (перехват пакетов) без них не стартует.", engine)
            else -> tr("s5fad0a9d55")
        }
        error.text = ui.zapret2Error.takeIf { ui.packetEngine == engine }.orEmpty()
        error.isVisible = error.text.isNotEmpty()
        relaunch.isVisible = available && !c.isElevated && c.elevationAvailable
        start.isEnabled = !ui.zapret2Busy && !ui.zapret2Running && check.error == null && available
        stop.isEnabled = !ui.zapret2Busy && running
        quiet.run {
            preset.selectedIndex = Zapret2Preset.entries.indexOf(s.preset)
            presetNote.text = if (engine == ZapretEngine.ZAPRET) Zapret1Preset.of(s.preset.name).note else s.preset.note
            strategy.text = packetStrategy(engine, s)
            val isCustom = s.preset == Zapret2Preset.CUSTOM
            strategy.isVisible = !isCustom
            custom.isVisible = isCustom
            customError.isVisible = isCustom
            saveCustom.isVisible = isCustom
            if (isCustom && !custom.isFocusOwner && custom.text != s.custom) custom.text = s.custom
        }
        debug.set(s.debug)
    }

    private companion object {
        /** Готовые стратегии общие для zapret и zapret2 (по имени пресета). */
        val packetPresetTitles = Zapret2Preset.entries.map { it.title }.toTypedArray()
    }
}
