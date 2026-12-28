package ru.gidravpn.hydra.ui.components.zola

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import ru.gidravpn.hydra.R
import ru.gidravpn.hydra.data.log.LogLevel
import ru.gidravpn.hydra.ui.MainViewModel
import ru.gidravpn.hydra.ui.theme.AccentIndigo
import ru.gidravpn.hydra.ui.theme.Border
import ru.gidravpn.hydra.ui.theme.Danger
import ru.gidravpn.hydra.ui.theme.SurfaceDim
import ru.gidravpn.hydra.ui.theme.TextMuted
import ru.gidravpn.hydra.ui.theme.TextSecondary
import ru.gidravpn.hydra.ui.theme.ThemeMode
import ru.gidravpn.hydra.vpn.VpnState
import ru.gidravpn.hydra.vpn.core.ConnectionState

/**
 * Нижняя док-панель ZOLA-OS (0.8.7, план 3.2 «нижняя док-панель» + 3.3 «журнал наблюдений»): тонкая полоса
 * **над** нижней навигацией — навигацию и вкладки `PROFILE`/`ROUTERS` не заменяет и не трогает.
 *
 * Показывается **только** в теме Zola Ambient: [LoreDockHost] сам проверяет тему и в остальных темах
 * ничего не рисует. Всё содержимое — реальные данные: уровень допуска вычисляется из реальных настроек
 * ([provisionalClearance]), журнал кормится реальными событиями. Док ничего не включает и не выключает.
 *
 * Вставка (одна строка в `HydraRoot.kt`, перед `NavBar(tab) { tab = it }`): `LoreDockHost(vm)`.
 *
 * [hydra] — режим «Hail Hydra» (багровый бейдж «контроль потерян»). Только отображение: до слияния
 * с `claude/0-8-7-zola` на месте вызова передаётся `false`.
 */
@Composable
fun LoreDockHost(vm: MainViewModel, hydra: Boolean = false) {
    val themeMode by vm.themeMode.collectAsState()
    // Только Zola Ambient — та же проверка, что ZolaPalette.isZola у остальных элементов ZOLA-OS.
    // После слияния с claude/0-8-7-zola заменить на: if (LocalZolaMode.current == null) return
    if (themeMode != ThemeMode.AMBIENT) return

    val journal = remember { LoreJournal() }
    val entries by journal.entries.collectAsState()

    // --- Реальные источники журнала: ни одной симулированной строки ------------------------------
    feedConnectionStates(journal)       // 1. VpnState.state — переходы состояния соединения
    feedCoreLog(journal)                // 2. VpnState.logs — реальные WARN/ERROR ядра и сервиса
    feedSubscriptionSync(vm, journal)   // 3. importMessage — итог синхронизации подписки (refreshingSubs)
    feedGeoUpdate(vm, journal)          // 4. geoUi.message — реальный итог обновления geo-баз
    feedUpdateCheck(vm, journal)        // 5. update — реальный результат проверки обновлений

    // --- Реальные настройки → бейдж допуска ------------------------------------------------------
    val killSwitch by vm.killSwitch.collectAsState()
    val dns by vm.dnsProvider.collectAsState()
    val ipv6 by vm.ipv6Mode.collectAsState()
    val alwaysOn by VpnState.alwaysOn.collectAsState()
    // paranoia = false: настройки «Паранойя» на Android пока нет — её приносит Hail Hydra (claude/0-8-7-zola).
    val badge = remember(killSwitch, dns, ipv6, alwaysOn, hydra) {
        loreBadgeState(
            killSwitch = killSwitch,
            paranoia = false,
            dnsProvider = dns,
            ipv6Mode = ipv6,
            alwaysOn = alwaysOn?.first == true,
            hydra = hydra,
        )
    }

    val idle = stringResource(R.string.dock_idle)
    LoreDock(badge = badge, text = loreTickerText(entries, idle))
}

/** 1. Смена состояния соединения: только переходы (`drop(1)`), не текущее значение на каждом кадре. */
@Composable
private fun feedConnectionStates(journal: LoreJournal) {
    val context = LocalContext.current
    LaunchedEffect(journal) {
        var prev: ConnectionState? = null
        VpnState.state.collect { s ->
            prev?.let { p ->
                journal.offer(LoreTag.SHIELD, context.getString(R.string.dock_conn_state, stateName(context, p), stateName(context, s)))
            }
            prev = s
        }
    }
}

private fun stateName(context: Context, s: ConnectionState): String = context.getString(
    when (s) {
        ConnectionState.DISCONNECTED -> R.string.dock_state_disconnected
        ConnectionState.CONNECTING -> R.string.dock_state_connecting
        ConnectionState.CONNECTED -> R.string.dock_state_connected
        ConnectionState.ERROR -> R.string.dock_state_error
        ConnectionState.RECONNECTING -> R.string.dock_state_reconnecting
    }
)

/** 2. Реальные строки лога ядра/сервиса — только WARN/ERROR: то, что действительно случилось. */
@Composable
private fun feedCoreLog(journal: LoreJournal) {
    LaunchedEffect(journal) {
        VpnState.logs
            .map { it.lastOrNull() }
            .distinctUntilChanged()
            .collect { last ->
                if (last == null) return@collect
                // VpnState.log добавляет «[HH:mm:ss] » — в одну строку дока время не несём.
                val clean = last.replace(LOG_TIME_PREFIX, "")
                val level = LogLevel.of(clean)
                if (level == LogLevel.WARN || level == LogLevel.ERROR) journal.offer(LoreTag.ZOLA, clean)
            }
    }
}

private val LOG_TIME_PREFIX = Regex("^\\[\\d{2}:\\d{2}:\\d{2}]\\s*")

/**
 * 3. Синхронизация подписки. Итог берём из `vm.importMessage` — это та самая строка, которую приложение
 * показывает пользователю (`sub_refreshed`: имя, всего серверов, +добавлено / −удалено; либо ошибка
 * `import_fail_sub`). Её формирует `refreshSubscription` по реальному отчёту репозитория, поэтому в журнале
 * — не наша оценка, а фактический результат синхронизации. Чтобы не спутать с сообщениями импорта
 * ссылок/QR, строку учитываем только пока какая-то подписка реально обновляется (`refreshingSubs`).
 */
@Composable
private fun feedSubscriptionSync(vm: MainViewModel, journal: LoreJournal) {
    LaunchedEffect(journal) {
        // Событие — новая непустая строка в importMessage (её выставляет refreshSubscription по итогам
        // синхронизации). Взятое «в момент старта» значение отбрасываем: это может быть старое сообщение.
        vm.importMessage
            .drop(1)
            .filter { !it.isNullOrBlank() && vm.refreshingSubs.value.isNotEmpty() }
            .collect { msg -> journal.offer(LoreTag.QUADJET, msg!!) }
    }
}

/** 4. Обновление geo-баз: реальный итог «+N / =M / ✕K» либо текст ошибки — то, что вернул GeoRuntime. */
@Composable
private fun feedGeoUpdate(vm: MainViewModel, journal: LoreJournal) {
    val context = LocalContext.current
    LaunchedEffect(journal) {
        vm.geoUi
            .map { it.message }
            .distinctUntilChanged()
            .collect { msg ->
                if (!msg.isNullOrBlank()) journal.offer(LoreTag.INSIGHT, context.getString(R.string.dock_geo_update, msg))
            }
    }
}

/** 5. Проверка обновлений: реальный результат — «актуально», версия или ошибка; канал — как в настройках. */
@Composable
private fun feedUpdateCheck(vm: MainViewModel, journal: LoreJournal) {
    val context = LocalContext.current
    LaunchedEffect(journal) {
        var prev: MainViewModel.UpdateUi? = null
        vm.update.collect { u ->
            val changed = u != prev
            prev = u
            if (!changed) return@collect
            val text = when (u) {
                MainViewModel.UpdateUi.UpToDate -> context.getString(R.string.dock_update_up_to_date)
                is MainViewModel.UpdateUi.Available -> context.getString(R.string.dock_update_available, u.release.version)
                is MainViewModel.UpdateUi.Failed -> context.getString(R.string.dock_update_failed, u.reason)
                MainViewModel.UpdateUi.Checking, MainViewModel.UpdateUi.Idle -> null
            }
            if (text != null) {
                journal.offer(LoreTag.TVA, context.getString(R.string.dock_update_check, vm.updateChannel.value.name.lowercase(), text))
            }
        }
    }
}

/** Нижняя док-панель: бейдж допуска Щ.И.Т. слева, бегущая строка последнего реального события справа. */
@Composable
fun LoreDock(badge: LoreBadgeState, text: String, modifier: Modifier = Modifier) {
    // «Уменьшить анимацию» = ANIMATOR_DURATION_SCALE 0 (тот же признак, что у кнопки «Подключить» в MainScreen).
    // В отличие от кнопки, бегущая строка идёт постоянно — поэтому следим за настройкой, а не читаем один раз:
    // пользователь может выключить анимацию, не закрывая приложение.
    val reduceMotion by rememberReduceMotion()
    // Инсеты. Док стоит НАД NavBar, а NavBar сам добавляет navigationBarsPadding() снизу — поэтому
    // навигационную панель док не резервирует (иначе полоса «висит» над вкладками с пустотой между ними).
    // Клавиатуру док обходит: ime-инсет уже включает высоту навигационной панели, когда клавиатура открыта.
    // Паддинг — САМЫЙ внешний модификатор, до background: док прижимается верхней гранью клавиатуры,
    // а место под ним остаётся непрокрашенным (там NavBar уходит под клавиатуру — при вводе она не нужна).
    val ime = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val a11y = stringResource(R.string.dock_a11y)
    val a11yLevel = stringResource(R.string.dock_a11y_level, badge.level, badge.label)
    val crimson = badge.controlLost
    val hairline = Border

    Column(
        modifier
            .padding(bottom = ime)
            .fillMaxWidth()
            .background(SurfaceDim)
            // Только верхняя грань: снизу док примыкает к NavBar, у которой есть своя верхняя грань.
            .drawBehind { drawLine(hairline, Offset.Zero, Offset(size.width, 0f), strokeWidth = 1.dp.toPx()) }
            .semantics { contentDescription = a11y }
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClearanceBadge(badge, a11yLevel)
            Spacer(Modifier.width(10.dp))
            MarqueeLine(
                text,
                color = if (crimson) Danger else TextSecondary,
                reduceMotion = reduceMotion,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Цвета бейджа — из «Радара» (`.clearance-badge`, `.clearance-badge-hydra` в styles.css). */
private val BADGE_TEXT = Color(0xFFB7E2E7)
private val BADGE_BG = Color(0xB80C161C)
private val BADGE_TEXT_CRIMSON = Color(0xFFFCA5A5)
private val BADGE_BG_CRIMSON = Color(0xD01C0507)

/** Бейдж «SHIELD CLEARANCE LEVEL N» с точкой и мелкой подписью уровня — как в «Радаре» (HudOverlay.tsx). */
@Composable
fun ClearanceBadge(badge: LoreBadgeState, a11yLabel: String = badge.label, modifier: Modifier = Modifier) {
    val crimson = badge.controlLost
    val accent = if (crimson) Danger else AccentIndigo
    Row(
        modifier
            .background(if (crimson) BADGE_BG_CRIMSON else BADGE_BG, RoundedCornerShape(3.dp))
            .border(1.dp, accent.copy(alpha = if (crimson) 0.5f else 0.38f), RoundedCornerShape(3.dp))
            .semantics { contentDescription = a11yLabel }
            .heightIn(min = 26.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).background(accent, RoundedCornerShape(3.dp)))
        Spacer(Modifier.width(6.dp))
        Text(
            "SHIELD CLEARANCE LEVEL ${badge.level}",
            color = if (crimson) BADGE_TEXT_CRIMSON else BADGE_TEXT,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(6.dp))
        Box(Modifier.width(1.dp).height(9.dp).background(Border))
        Spacer(Modifier.width(6.dp))
        Text(
            badge.label,
            color = TextMuted,
            fontSize = 8.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            // Самый длинный ярлык «СОВЕТ Щ.И.Т. // УРОВЕНЬ 7» (8sp monospace) помещается целиком;
            // на узком экране бейдж не отжимает бегущую строку сильнее этого предела.
            modifier = Modifier.widthIn(max = 120.dp),
        )
    }
}

/**
 * Бегущая строка журнала. `basicMarquee` едет только когда текст не помещается; при включённом
 * «Уменьшить анимацию» (ANIMATOR_DURATION_SCALE = 0 — тот же признак, что у кнопки «Подключить»
 * в MainScreen) модификатор не навешивается вовсе: длинная строка обрезается многоточием.
 */
@Composable
fun MarqueeLine(text: String, color: Color, reduceMotion: Boolean, modifier: Modifier = Modifier) {
    val marquee = if (reduceMotion) Modifier else Modifier.basicMarquee(iterations = Int.MAX_VALUE)
    Text(
        text,
        color = color,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        maxLines = 1,
        softWrap = false,
        overflow = if (reduceMotion) TextOverflow.Ellipsis else TextOverflow.Visible,
        modifier = modifier.then(marquee),
    )
}

/** Признак «Уменьшить анимацию» в системе, обновляемый на лету через ContentObserver. */
@Composable
private fun rememberReduceMotion(): State<Boolean> {
    val context = LocalContext.current
    val reduceMotion = remember { mutableStateOf(readReduceMotion(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduceMotion.value = readReduceMotion(context)
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        runCatching { context.contentResolver.registerContentObserver(uri, false, observer) }
        onDispose { runCatching { context.contentResolver.unregisterContentObserver(observer) } }
    }
    return reduceMotion
}

private fun readReduceMotion(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)
