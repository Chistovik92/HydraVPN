package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.data.model.ClearanceFactors
import ru.gidravpn.hydra.data.model.ZolaLore
import ru.gidravpn.hydra.data.model.MarvelTimeline
import ru.gidravpn.hydra.data.model.TlsFragmentMode
import ru.gidravpn.hydra.data.model.ZolaTerminal
import ru.gidravpn.hydra.desktop.DesktopSettings
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.UiState

/**
 * Терминал Золы (0.8.7, слой 3.3) — поле ввода лора на ПК. Внешне — та же панель, что «КАНАЛ TVA // ЖУРНАЛ ЯДРА»
 * (`ZolaHomeScreen.ZolaLogPanel`): та же рамка, моноширинный шрифт и префикс `>`.
 *
 * Панель ничего не решает сама: [facts] собирает хост из реального состояния, а сигнал `hydraRequest` от `/hydra`
 * или активационной фразы пробрасывается наружу через [onHydraRequest] — хост показывает тот же явный диалог
 * подтверждения, что и после 5 тапов. Без обратного вызова сигнал просто теряется: ничего не включается.
 *
 * Подключение (одна строка в `ZolaHomeScreen`, рядом с `ZolaLogPanel`):
 *
 *     ZolaTerminalPanel(facts, onHydraRequest = { showHydraDialog = true })
 */
@Composable
internal fun ZolaTerminalPanel(
    facts: ZolaTerminal.TerminalFacts,
    modifier: Modifier = Modifier,
    maxLines: Int = 8,
    onHydraRequest: (() -> Unit)? = null,
) {
    val lines = remember { mutableStateListOf<String>() }
    var input by remember { mutableStateOf("") }
    ZolaTerminalFrame(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("s5083390f05"), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            TextButton(onClick = { lines.clear() }, enabled = lines.isNotEmpty()) { Text(tr("s98b2073ed1"), fontSize = 11.sp) }
        }
        if (lines.isEmpty()) {
            Text("/status · /clearance · /branch · /hydra", color = ZolaDim, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        }
        lines.takeLast(maxLines).forEach { line ->
            Text(line, color = ZolaDim, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(">", color = Accent, fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            BasicTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f).onPreviewKeyEvent { event ->
                    // Enter (KeyUp, чтобы не сработать дважды) — отправить команду.
                    if (event.type == KeyEventType.KeyUp && event.key == Key.Enter) {
                        val command = input
                        input = ""
                        if (command.isNotBlank()) {
                            val reply = ZolaTerminal.respond(command, facts)
                            lines += "> $command"
                            lines += reply.lines
                            if (reply.hydraRequest) onHydraRequest?.invoke()
                        }
                        true
                    } else false
                },
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                cursorBrush = SolidColor(Accent),
                singleLine = true,
            )
        }
    }
}

/** Рамка панели — та же, что `ZolaPanel` в `ZolaHomeScreen` (форма, рамка, отступ), чтобы вид не менялся. */
@Composable
private fun ZolaTerminalFrame(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, ZolaBorder, shape).padding(16.dp),
        horizontalAlignment = Alignment.Start,
    ) { content() }
}

/**
 * Реальные настройки ПК → факторы уровня допуска. Строго то, что включено в [DesktopSettings] и что сеанс реально
 * применяет: Kill Switch, не-системный DNS (`RoutingSettings.dns != "system"`), блокировка IPv6 (`!ipv6`),
 * фрагментация TLS (`TlsFragmentMode != OFF`). Always-on на ПК нет — `strictGuard = false`.
 */
internal fun DesktopSettings.clearanceFactors(hydraMode: Boolean = false): ClearanceFactors = ClearanceFactors(
    killSwitch = killSwitch,
    dnsLocked = routing.dns.trim().equals("system", ignoreCase = true).not(),
    ipv6Blocked = !routing.ipv6,
    strictGuard = false,
    tlsFragment = routing.tlsFragment != TlsFragmentMode.OFF,
    hydra = hydraMode,
)

/**
 * Реальное состояние ПК → факты терминала. Уровень допуска считается от настроек **активного** сеанса, если он есть
 * (`ui.operationalSettings`), иначе от сохранённых. Активный узел получает кодовое имя из единого словаря
 * ([ZolaLore.codeNameOf]) — то же имя, что главная, шапка и статус-бар для того же сервера; без узла — `null`
 * («узел не выбран»).
 */
internal fun UiState.terminalFacts(hydraMode: Boolean = false): ZolaTerminal.TerminalFacts {
    val settings = operationalSettings ?: data.settings
    // Уровень и hydraMode выводятся из факторов внутри `of` — рассинхрон между ними невозможен.
    return ZolaTerminal.TerminalFacts.of(
        appVersion = Platform.version,
        edition = "Desktop",
        connectionState = statusText,
        universe = MarvelTimeline.earthOf(selected),
        activeNodeCodename = ZolaLore.codeNameOfNode(selected),
        updateChannel = settings.updateChannel,
        factors = settings.clearanceFactors(hydraMode),
    )
}
