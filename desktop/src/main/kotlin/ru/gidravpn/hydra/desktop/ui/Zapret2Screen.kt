package ru.gidravpn.hydra.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.core.Zapret2Args
import ru.gidravpn.hydra.desktop.core.Zapret2Preset

/**
 * Вкладка «zapret2» (0.8.6, только Windows 10+): обход DPI на уровне пакетов. Работает независимо от профиля
 * «Обход DPI» и не заменяет его: winws2 правит пакеты всех программ, Hydra при этом может быть не подключена
 * или подключена в режиме «Системный прокси».
 */
@Composable
internal fun Zapret2Screen(c: AppController, ui: UiState, onRelaunchAdmin: () -> Unit) {
    val s = ui.data.settings.zapret2
    var customDraft by remember(s.custom) { mutableStateOf(s.custom) }
    val check = Zapret2Args.build(s.copy(custom = customDraft))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("zapret2 · пакеты") {
            if (ui.zapret2Busy) OutlinedButton(onClick = {}, enabled = false) { Text("Подождите…") }
            else if (ui.zapret2Running) Button(onClick = { c.stopZapret2() }) { Text("Остановить") }
            else Button(onClick = { c.startZapret2() }, enabled = check.error == null) { Text("Запустить") }
        }
        val status = when {
            ui.zapret2Running -> "Перехват идёт: пакеты программ этой системы режутся и подменяются, пока zapret2 не остановлен."
            ui.zapret2Busy -> "Запуск…"
            !c.zapret2Available -> "Для zapret2 нужны Windows 10 или новее (x64 или x86) — в этой сборке его нет."
            !c.isElevated -> "Hydra запущена без прав администратора — winws2 (перехват пакетов) без них не стартует."
            ui.active && ui.operationalSettings?.mode == ru.gidravpn.hydra.desktop.ConnectionMode.TUN ->
                "Hydra подключена в режиме TUN: перехваченные пакеты уйдут в туннель. Отключите Hydra или выберите «Системный прокси»."
            ui.active -> "Hydra подключена в режиме «Системный прокси» — с ним zapret2 работает."
            else -> "Остановлен."
        }
        Section("Состояние") {
            Text(status, color = if (ui.zapret2Running) Accent else MaterialTheme.colorScheme.onSurfaceVariant)
            if (!c.isElevated && c.elevationAvailable && c.zapret2Available) {
                OutlinedButton(onClick = onRelaunchAdmin) { Text("Перезапустить от администратора") }
            }
            ui.zapret2Error?.let { err ->
                Text(err, color = MaterialTheme.colorScheme.error)
            }
        }
        Section("Стратегия") {
            ChipRow {
                Zapret2Preset.entries.forEach { p ->
                    FilterChip(selected = s.preset == p, onClick = { c.updateZapret2 { it.copy(preset = p) } }, label = { Text(p.title) })
                }
            }
            Text(s.preset.note, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.preset == Zapret2Preset.CUSTOM) {
                OutlinedTextField(
                    value = customDraft,
                    onValueChange = { customDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Профили winws2") },
                    isError = check.error != null,
                    minLines = 3,
                    maxLines = 6,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton(onClick = { c.updateZapret2 { it.copy(custom = customDraft) } }) { Text("Сохранить") } }
                check.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } else {
                SelectionContainer {
                    Text(s.strategy, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                "Перехватываются только порты, названные в стратегии (--filter-tcp, --filter-udp); остальной трафик winws2 не трогает.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
            )
        }
        Section("Подробный лог") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = s.debug, onCheckedChange = { v -> c.updateZapret2 { it.copy(debug = v) } })
                Text("Писать в журнал подробный вывод winws2 (--debug=1)")
            }
        }
    }
}
