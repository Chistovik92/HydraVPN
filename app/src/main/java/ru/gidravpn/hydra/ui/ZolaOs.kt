package ru.gidravpn.hydra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.R
import ru.gidravpn.hydra.data.model.HailHydra
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.ZolaConsole
import ru.gidravpn.hydra.data.model.ZolaLore
import ru.gidravpn.hydra.ui.components.clickableNoRipple
import ru.gidravpn.hydra.ui.theme.AccentCyan
import ru.gidravpn.hydra.ui.theme.AccentIndigo
import ru.gidravpn.hydra.ui.theme.Border
import ru.gidravpn.hydra.ui.theme.CardBg
import ru.gidravpn.hydra.ui.theme.Danger
import ru.gidravpn.hydra.ui.theme.LocalZolaMode
import ru.gidravpn.hydra.ui.theme.TextMuted
import ru.gidravpn.hydra.ui.theme.TextPrimary
import ru.gidravpn.hydra.ui.theme.TextSecondary

/**
 * ZOLA-OS 0.8.7 — элементы, которые показываются **только** в теме Zola Ambient (`LocalZolaMode != null`).
 * В Red Skull, Winter Soldier и Material You их нет: все они проверяют [LocalZolaMode] сами.
 *
 * Лор живёт только в статус-баре, карточке узла, ленте и консоли и никогда молча не меняет защиту
 * (`CHANGELOG.md` → 0.8.6). Никаких вымышленных метрик и вымышленного failover: «две головы» показывает
 * только реальную цепочку узлов, консоль кормится только реальными событиями.
 */
object ZolaOs {
    /** Показывать ли элементы ZOLA-OS в текущей теме. */
    val active: Boolean @Composable get() = LocalZolaMode.current != null
}

/** «Две головы» ГИДРЫ: реальный резерв узла или честное «резерва нет». */
@Composable
fun ZolaTwoHeadsCard(selected: ServerProfile?, all: List<ServerProfile>) {
    if (!ZolaOs.active) return
    val head = ZolaLore.secondHeadOf(selected, all)
    ZolaCard(borderColor = if (head.exists) AccentIndigo.copy(alpha = 0.55f) else Border) {
        Text(
            stringResource(R.string.zola_two_heads_title), color = TextMuted, fontFamily = FontFamily.Monospace,
            fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        val second = head.node
        if (head.exists && second != null) {
            Text(
                stringResource(R.string.zola_two_heads_via, second.name, head.chainDepth),
                color = TextPrimary, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${ZolaLore.codeNameOf(second)} · EARTH-${ru.gidravpn.hydra.data.model.MarvelTimeline.earthOf(second)}",
                color = AccentIndigo, fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        } else {
            Text(stringResource(R.string.zola_two_heads_none), color = TextSecondary, fontSize = 12.sp)
        }
    }
}

/** «ZOLA TAPE BANKS»: живая консоль по реальным событиям ([MainViewModel.zolaConsole]). */
@Composable
fun ZolaConsoleCard(vm: MainViewModel, onOpenLog: () -> Unit = {}) {
    if (!ZolaOs.active) return
    val lines by vm.zolaConsole.collectAsState()
    val zola = LocalZolaMode.current ?: return
    ZolaCard(borderColor = if (zola.crimson) Danger.copy(alpha = 0.45f) else Border) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.zola_console_title), color = TextMuted, fontFamily = FontFamily.Monospace,
                fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1,
            )
            Text(
                stringResource(R.string.zola_console_open_log), color = AccentCyan, fontSize = 11.sp,
                modifier = Modifier.clickableNoRipple(onOpenLog).padding(horizontal = 6.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        if (lines.isEmpty()) {
            Text(stringResource(R.string.zola_console_empty), color = TextMuted, fontSize = 11.sp)
        } else {
            lines.takeLast(6).forEach { line ->
                val color = when (line.tag) {
                    ZolaConsole.Tag.INSIGHT -> Danger
                    ZolaConsole.Tag.ZOLA_AI -> TextSecondary
                    ZolaConsole.Tag.TVA_MONITOR -> AccentIndigo
                }
                Text(
                    "> ${ZolaConsole.label(line.tag)} ${line.text}",
                    color = color, fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                    // Строка журнала — реальные события: обрезать её нельзя, пусть переносится (не более 3 строк).
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Диалоги «Hail Hydra»: включение «Паранойи» и её отключение — только с явного согласия. */
@Composable
fun ZolaHailHydraDialog(vm: MainViewModel) {
    if (!ZolaOs.active) return
    val state by vm.hailHydra.collectAsState()
    when (state.dialog) {
        HailHydra.Dialog.ASK_ENABLE -> AlertDialog(
            onDismissRequest = { vm.declineHailHydra() },
            title = { Text(stringResource(R.string.zola_hail_title)) },
            text = { Text(stringResource(R.string.zola_hail_ask_enable)) },
            confirmButton = {
                TextButton(onClick = { vm.confirmHailHydra() }) { Text(stringResource(R.string.zola_hail_enable)) }
            },
            dismissButton = {
                TextButton(onClick = { vm.declineHailHydra() }) { Text(stringResource(R.string.zola_hail_keep_ks)) }
            },
        )
        HailHydra.Dialog.ASK_DISABLE -> AlertDialog(
            onDismissRequest = { vm.declineHailHydra() },
            title = { Text(stringResource(R.string.zola_hail_title)) },
            text = { Text(stringResource(R.string.zola_hail_ask_disable)) },
            confirmButton = {
                TextButton(onClick = { vm.confirmHailHydra() }) { Text(stringResource(R.string.zola_hail_disable)) }
            },
            dismissButton = {
                TextButton(onClick = { vm.declineHailHydra() }) { Text(stringResource(R.string.zola_hail_keep_mode)) }
            },
        )
        HailHydra.Dialog.NONE -> Unit
    }
}

/** Плашка активного багрового режима: состояние видно, выключение — явная кнопка (Паранойю без диалога не гасим). */
@Composable
fun ZolaCrimsonBanner(vm: MainViewModel) {
    val zola = LocalZolaMode.current ?: return
    if (!zola.crimson) return
    val killSwitch by vm.killSwitch.collectAsState()
    ZolaCard(borderColor = Danger.copy(alpha = 0.6f)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.zola_hail_crimson_on), color = Danger, fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp, fontWeight = FontWeight.Bold,
                )
                Text(
                    if (killSwitch) "${stringResource(R.string.zola_hail_hint)} · Kill Switch: ON" else stringResource(R.string.zola_hail_hint),
                    color = TextMuted, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.zola_hail_turn_off), color = Danger, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickableNoRipple { vm.turnOffHailHydra() }
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .wrapContentHeight(Alignment.CenterVertically),
            )
        }
    }
}

/**
 * «Код доступа Щ.И.Т.» в Профиле (0.8.7, слой 3.3): `AccessCode.of(hwId)` — код только от **публичного**
 * идентификатора установки (`x-hwid`, он показан карточкой выше). Это не ключ и не секрет; нажатие копирует код.
 * Показывается только в теме Zola; в остальных темах карточки нет и раскладка Профиля не меняется.
 */
@Composable
fun ZolaAccessCodeCard(vm: MainViewModel) {
    if (!ZolaOs.active) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val copiedMsg = stringResource(R.string.hotspot_copied)
    val code = androidx.compose.runtime.remember(vm.hwid) { ru.gidravpn.hydra.data.model.AccessCode.of(vm.hwid) }
    ZolaCard(Modifier.clickableNoRipple {
        context.getSystemService(android.content.ClipboardManager::class.java)
            ?.setPrimaryClip(android.content.ClipData.newPlainText("access-code", code))
        android.widget.Toast.makeText(context, copiedMsg, android.widget.Toast.LENGTH_SHORT).show()
    }) {
        Text(stringResource(R.string.zola_access_code_title), color = TextMuted, fontFamily = FontFamily.Monospace,
            fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(code, color = AccentIndigo, fontFamily = FontFamily.Monospace, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.zola_access_code_hint), color = TextMuted, fontSize = 11.sp, maxLines = 2)
    }
}

/** Карточка в стиле ZOLA-OS: те же рамки и фон, что у остальных карточек темы. */
@Composable
private fun ZolaCard(
    modifier: Modifier = Modifier,
    borderColor: androidx.compose.ui.graphics.Color = Border,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(CardBg).border(1.dp, borderColor, shape).padding(14.dp),
        content = content,
    )
}
