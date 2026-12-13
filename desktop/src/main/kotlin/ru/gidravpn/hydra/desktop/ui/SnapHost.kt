package ru.gidravpn.hydra.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.core.Uninstall

/**
 * Хозяин «Щелчка» (0.8.6-a2). Пока [active] false — рисует [content]. Когда [active] становится true:
 *  1. снимок окна с экрана заменяет содержимое и рассыпается ([SnapOverlay]);
 *  2. одновременно выполняется [teardown] (отключение VPN, системный прокси) и подготовка удаления ([Uninstall.forget]);
 *  3. когда пиксели закончились — итог и кнопка «Закрыть»: она закрывает Hydra, а если удаление начинается только
 *     после выхода ([Uninstall.Plan.afterExit]) — Hydra запускает его и завершается сама.
 * [teardown] вернул false или удаление не удалось — программа остаётся на месте, «Закрыть» возвращает в окно.
 */
@Composable
internal fun SnapHost(
    active: Boolean,
    windowTitle: String,
    teardown: suspend () -> Boolean,
    onExit: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    var started by remember { mutableStateOf(false) }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var done by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<Uninstall.Plan?>(null) }

    LaunchedEffect(active) {
        if (!active) {
            // «Закрыть» после неудачи: следующий «Щелчок» начинается с чистого состояния.
            started = false; done = false; ended = false; failed = false; message = null; plan = null; image = null
            return@LaunchedEffect
        }
        // Диалог подтверждения уже закрыт: дать кадру перерисоваться, иначе на снимке останется он сам.
        withFrameNanos { }
        delay(300)
        image = withContext(Dispatchers.IO) { captureHydraWindow(windowTitle) }
        started = true
        if (!teardown()) {
            failed = true
            done = true
            message = "Hydra не удалось корректно отключить VPN и вернуть системные настройки — удаление отменено.\n" +
                "Нажмите «Отключить» в окне и повторите."
            return@LaunchedEffect
        }
        val result = withContext(Dispatchers.IO) {
            val p = Uninstall.plan()
            // Из каталога сборки удалять нечего — автозапуск и ярлыки не трогаем.
            val trace = if (p is Uninstall.Plan.None) null else Uninstall.forget()
            val error = if (!p.afterExit) p.runNow() else null
            Triple(p, error, trace)
        }
        val (p, error, trace) = result
        plan = p
        failed = error != null
        done = true
        message = when {
            error != null -> error
            trace != null -> "${p.summary}\n$trace"
            p.afterExit -> p.summary
            p is Uninstall.Plan.None -> p.summary
            else -> p.summary
        }
    }
    // Удаление «после выхода»: запускается, когда распались последний пиксель и подготовка закончилась.
    LaunchedEffect(ended, done) {
        val p = plan ?: return@LaunchedEffect
        if (!ended || !done || failed || !p.afterExit) return@LaunchedEffect
        val error = withContext(Dispatchers.IO) { p.runAfterExit() }
        if (error != null) { failed = true; message = error; return@LaunchedEffect }
        onExit()
    }

    val bg = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxSize().background(bg)) {
        if (!started) content()
        if (started) {
            SnapOverlay(
                image = image, done = done, message = message, failed = failed,
                onClose = {
                    val p = plan
                    when {
                        failed || p is Uninstall.Plan.None -> onDismiss()
                        else -> onExit()
                    }
                },
                onAnimationEnded = { ended = true },
            )
        }
    }
}

/** Вопрос перед «Щелчком»: удаление нельзя отменить, данные (серверы, подписки) остаются. */
@Composable
internal fun SnapConfirmDialog(summary: String?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Щелчок — удалить Hydra?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(summary ?: "Программа будет удалена с этого компьютера.")
                Text(
                    "Серверы, подписки и настройки останутся в ${Platform.dataDir.absolutePath}.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.White),
            ) { Text("Щелчок") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/**
 * Окно деинсталлятора (`Hydra --uninstall`, ярлык «Удалить Hydra» в меню приложений). Кнопка «Щелчок» запускает
 * тот же распад, что и из настроек приложения. [busy] — Hydra сейчас запущена: удалять нельзя.
 */
@Composable
internal fun UninstallerScreen(busy: String?, onExit: () -> Unit) {
    var active by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val plan = remember { runCatching { Uninstall.plan() }.getOrNull() }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SnapHost(
            active = active, windowTitle = "Удаление Hydra", teardown = { true },
            onExit = onExit, onDismiss = { active = false },
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ZolaCrtGrid()
                Column(
                    Modifier.width(520.dp).background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, ZolaBorder, CutCornerShape(topEnd = 16.dp, bottomStart = 16.dp))
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("HYDRA // THE SNAP", color = Danger, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Удаление Hydra", color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${plan?.summary ?: ""}\nСерверы, подписки и настройки останутся в ${Platform.dataDir.absolutePath}.",
                        color = muted, fontSize = 13.sp, textAlign = TextAlign.Center,
                    )
                    if (busy != null) {
                        Text(busy, color = Warn, fontSize = 13.sp, textAlign = TextAlign.Center)
                        TextButton(onClick = onExit) { Text("Закрыть") }
                    } else {
                        Button(
                            onClick = { confirm = true },
                            colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.White),
                            modifier = Modifier.height(46.dp),
                        ) { Text("Щелчок", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
    if (confirm) SnapConfirmDialog(plan?.summary, onConfirm = { confirm = false; active = true }, onDismiss = { confirm = false })
}
