package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.UiState
import ru.gidravpn.hydra.desktop.core.Updates

/** Новая версия: «Обновить» скачивает файл для этой ОС напрямую (SHA-256 сверяется) и запускает установщик. */
@Composable
internal fun UpdateBanner(c: AppController, ui: UiState, u: Updates.Release) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val p = ui.updateProgress
        if (p != null) {
            Text(t("s08f56c1b5a", "Загрузка {0} {1}… {2}%", Platform.appName, u.version, (p * 100).toInt()), color = Accent)
            LinearProgressIndicator(progress = { p }, modifier = Modifier.width(160.dp))
        } else if (u.asset != null) {
            TextButton(onClick = { c.installUpdate() }) { Text(t("sd588a6b8a7", "Доступна {0} {1} — обновить", Platform.appName, u.version), color = Accent) }
            TextButton(onClick = { openUrl(u.pageUrl) }) { Text(tr("s7b55599e7a")) }
        } else {
            TextButton(onClick = { openUrl(u.pageUrl) }) { Text(t("s805b5545cf", "Доступна {0} {1} — открыть страницу загрузки", Platform.appName, u.version), color = Accent) }
        }
    }
}
