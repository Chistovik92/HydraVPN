package ru.gidravpn.hydra.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.Status
import ru.gidravpn.hydra.desktop.UiState

/**
 * Вкладка «WDTT» (0.8.6): подключение гостем VK Teams, состояние и журнал, сброс гостя, список серверов WDTT.
 * Туннель — тот же, что с Главной ([AppController.wdttToggle]); гостя VK Teams регистрирует сам клиент.
 */
@Composable
internal fun WdttScreen(c: AppController, ui: UiState) {
    var link by remember { mutableStateOf("") }
    // Файл кэша гостя появляется во время подключения: перечитываем по каждому изменению состояния.
    var guestCheck by remember { mutableIntStateOf(0) }
    val guestSaved = remember(guestCheck, ui.status) { c.wdttGuestSaved() }
    val wdtt = remember(ui.data.servers) { ui.data.servers.filter { it.protocol == Protocol.WDTT } }
    val selectedId = ui.data.settings.selectedServerId
    val target = wdtt.firstOrNull { it.id == selectedId }
    val canConnect = target != null && c.wdttAvailable && ui.data.settings.engines.wdtt
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("WDTT") {
            if (ui.active || ui.status == Status.STOPPING) Button(onClick = { c.disconnect() }) { Text("Отключить") }
            else Button(onClick = { c.wdttToggle() }, enabled = canConnect) { Text("Подключить") }
        }
        Section("Подключение без профиля") {
            Text(
                "WDTT подключается гостем VK Teams: аккаунт ВКонтакте и капча не нужны. Нужна ссылка qwdtt:// " +
                    "от владельца сервера wdtt-server.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
            )
            Text("Сервер WDTT: ${target?.name ?: "—"}", color = MaterialTheme.colorScheme.onSurface)
            when {
                !c.wdttAvailable -> Text("Клиент WDTT не вошёл в эту сборку.", color = MaterialTheme.colorScheme.error)
                !ui.data.settings.engines.wdtt -> Text("WDTT выключен: Настройки → Движки.", color = MaterialTheme.colorScheme.error)
                wdtt.isEmpty() -> Text("Серверов WDTT пока нет. Добавьте ссылку qwdtt:// ниже.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                target == null -> Text("Выберите сервер WDTT в списке ниже.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(
                value = link,
                onValueChange = { link = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Ссылка qwdtt:// или wdtt://") },
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { c.import(link); link = "" }, enabled = link.isNotBlank()) { Text("Добавить") }
            }
        }
        Section("Статус и журнал") {
            val status = when (ui.status) {
                Status.CONNECTED -> "Подключено"
                Status.CONNECTING -> "Подключение…"
                Status.STOPPING -> "Отключение…"
                Status.ERROR -> "Ошибка"
                Status.DISCONNECTED -> "Отключено"
            }
            Text("Состояние: $status" + (ui.selected?.let { " · ${it.name}" } ?: ""), color = Accent, fontWeight = FontWeight.SemiBold)
            if (ui.log.isEmpty()) {
                Text("Журнал пуст.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                SelectionContainer {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF020617))
                            .border(1.dp, ZolaBorder, RoundedCornerShape(8.dp)).padding(10.dp),
                    ) {
                        ui.log.takeLast(40).forEach { line ->
                            Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Section("Сброс гостевого аккаунта") {
            Text(
                "Клиент сам регистрирует гостя VK Teams и хранит его учётные данные около 8 часов. Сброс удаляет " +
                    "сохранённого гостя: при следующем подключении будет зарегистрирован новый.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (guestSaved) "Гость сохранён на этом компьютере." else "Сохранённого гостя нет.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { c.resetWdttGuest(); guestCheck++ }, enabled = guestSaved && !ui.active) { Text("Сбросить гостя") }
            }
        }
        Section("Список серверов WDTT") {
            if (wdtt.isEmpty()) Text("Серверов WDTT пока нет.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            wdtt.forEach { s ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(if (s.id == selectedId) Accent.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable { c.select(s.id) }.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.id == selectedId, onClick = { c.select(s.id) })
                    Column(Modifier.weight(1f)) {
                        Text(s.name, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "${s.address}:${s.port}" + (if (s.pingMs >= 0) " · ${s.pingMs} ms" else ""),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}
