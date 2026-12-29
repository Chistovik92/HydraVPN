package ru.gidravpn.hydra.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.gidravpn.hydra.BuildConfig
import ru.gidravpn.hydra.R
import ru.gidravpn.hydra.ui.components.clickableNoRipple
import ru.gidravpn.hydra.ui.components.zola.LoreDockHost
import ru.gidravpn.hydra.ui.screens.*
import ru.gidravpn.hydra.ui.theme.*
import ru.gidravpn.hydra.vpn.core.ConnectionState

// 6 вкладок нижней навигации: Главная/Серверы/WDTT/Профиль/Роутеры/Настройки.
enum class Tab(@androidx.annotation.StringRes val label: Int, val icon: ImageVector) {
    MAIN(R.string.tab_main, Icons.Filled.Home),
    SERVERS(R.string.tab_servers, Icons.Filled.Dns),
    WDTT(R.string.tab_wdtt, Icons.Filled.Bolt),
    PROFILE(R.string.tab_profile, Icons.Filled.Person),
    ROUTERS(R.string.tab_routers, Icons.Filled.Router),
    SETTINGS(R.string.tab_settings, Icons.Filled.Settings),
}

@Composable
fun HydraRoot(
    vm: MainViewModel,
    openServers: Boolean = false,
    onOpenServersHandled: () -> Unit = {},
) {
    // rememberSaveable: вкладка переживает поворот экрана и пересоздание процесса.
    var tab by rememberSaveable { mutableStateOf(Tab.MAIN) }
    // «Мои серверы» (0.8.0) открываются поверх вкладки «Серверы» и не занимают место в нижней навигации.
    var myServers by rememberSaveable { mutableStateOf(false) }
    // 0.8.7: «Весь журнал →» из консоли ZOLA-OS — открывает Настройки → Логи (одноразовый запрос).
    var openLogs by rememberSaveable { mutableStateOf(false) }
    val openLog: () -> Unit = { openLogs = true; tab = Tab.SETTINGS }
    // «Назад» с любой вкладки возвращает на Главную, а не закрывает приложение.
    androidx.activity.compose.BackHandler(enabled = tab != Tab.MAIN) { tab = Tab.MAIN }
    val themeMode by vm.themeMode.collectAsState()
    val connectionState by vm.state.collectAsState()
    // 0.8.6-a2: номер вселенной в строке состояния — у каждого сервера свой.
    val selectedServer by vm.selectedServer.collectAsState()

    // Переход по кнопке «Серверы» из уведомления.
    LaunchedEffect(openServers) {
        if (openServers) { tab = Tab.SERVERS; onOpenServersHandled() }
    }

    Surface(color = Bg, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            TacticalGrid()
            // Фаза 8: планшеты и Android TV. От 600 dp навигация — колонкой слева (на TV пульт
            // сразу попадает в неё), а контент не растягивается шире 720 dp — карточки,
            // рассчитанные на телефон, на широком экране иначе превращались в полосы.
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 600.dp
                val content: @Composable () -> Unit = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                            when (tab) {
                                Tab.MAIN -> MainScreen(vm, onGoServers = { tab = Tab.SERVERS }, onOpenLog = openLog)
                                // «Мои серверы» поверх вкладки «Серверы». Экран в каждом издании свой: в app/src/pro — настоящий,
                                // в app/src/lite — заглушка `= Unit` с той же сигнатурой, поэтому общий код зовёт его одинаково.
                                // 0.8.7: ветка `if (myServers)` потерялась при разделении изданий — иконка ставила флаг, который никто
                                // не читал, экран не открывался, а R8 выбрасывал недостижимый модуль панелей из release-сборки Pro.
                                Tab.SERVERS -> if (myServers) MyServersScreen(vm, onBack = { myServers = false })
                                else ServersScreen(vm, onSelected = { tab = Tab.MAIN }, onMyServers = { if (BuildConfig.HYDRA_PRO) myServers = true })
                                Tab.WDTT -> WdttScreen(vm)
                                Tab.PROFILE -> ProfileScreen(vm)
                                Tab.ROUTERS -> RoutersScreen(vm)
                                Tab.SETTINGS -> SettingsScreen(vm, openLogs = openLogs, onOpenLogsHandled = { openLogs = false }, onGoServers = { tab = Tab.SERVERS })
                            }
                        }
                    }
                }
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        NavRail(tab) { tab = it }
                        Column(Modifier.weight(1f)) {
                            TopBrandBar(vm, themeMode, connectionState, selectedServer)
                            Box(Modifier.weight(1f).navigationBarsPadding()) { content() }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        TopBrandBar(vm, themeMode, connectionState, selectedServer)
                        Box(Modifier.weight(1f)) { content() }
                        // 0.8.7: нижняя док-панель ZOLA-OS (бейдж допуска + журнал наблюдений) — только в теме Zola,
                        // сама ничего не включает; режим «Hail Hydra» читает из состояния приложения.
                        LoreDockHost(vm)
                        NavBar(tab) { tab = it }
                    }
                }
            }
            // 0.8.7: диалоги «Hail Hydra» — поверх любой вкладки, но только в теме Zola.
            ZolaHailHydraDialog(vm)
        }
    }
}

/** Едва заметная CRT-сетка общая для всех мобильных вкладок; акцент берётся из активной темы. */
@Composable
private fun TacticalGrid() {
    val color = AccentCyan.copy(alpha = 0.025f)
    Canvas(Modifier.fillMaxSize()) {
        val step = 28.dp.toPx()
        var x = 0f
        while (x <= size.width) {
            drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
            x += step
        }
        var y = 0f
        while (y <= size.height) {
            drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            y += step
        }
    }
}

/** Боковая навигация для широких экранов (планшет, TV). */
@Composable
private fun NavRail(current: Tab, onSelect: (Tab) -> Unit) {
    // Прокрутка: в альбомной ориентации телефона (≈360 dp высоты) пять пунктов не помещаются.
    Column(
        Modifier.fillMaxHeight().background(SurfaceDim).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Tab.entries.forEach { t ->
            val active = t == current
            val color = if (active) AccentCyan else TextMuted
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.tabItem(active) { onSelect(t) }.padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Icon(t.icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(4.dp))
                Text(stringResource(t.label), color = color, fontSize = 11.sp, maxLines = 1, softWrap = false,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun TopBrandBar(
    vm: MainViewModel,
    themeMode: ThemeMode,
    state: ConnectionState,
    selectedServer: ru.gidravpn.hydra.data.model.ServerProfile?,
) {
    val mark = if (themeMode == ThemeMode.STEALTH) R.drawable.ic_hydra_stealth
    else R.drawable.ic_hydra_ambient
    val statusColor = when (state) {
        ConnectionState.CONNECTED -> Success
        ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> AccentIndigo
        ConnectionState.ERROR -> Danger
        ConnectionState.DISCONNECTED -> TextMuted
    }
    // 0.8.7: ZOLA-OS — кодовое имя узла и «Hail Hydra» по пяти касаниям эмблемы; в остальных темах полоса как была.
    val zola = LocalZolaMode.current
    val hail by vm.hailHydra.collectAsState()
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().background(SurfaceDim).border(1.dp, Border)
                .statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(mark),
                contentDescription = null,
                modifier = Modifier.size(28.dp).clip(RoundedCornerShape(7.dp))
                    .then(if (zola != null) Modifier.clickableNoRipple { vm.onZolaEmblemTap() } else Modifier),
            )
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(8.dp).background(statusColor, androidx.compose.foundation.shape.CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(
                themeMode.mobileIdentity.osName,
                color = AccentCyan,
                fontSize = 12.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (zola != null) {
                // Кодовое имя узла ZOLA-OS (устойчиво: от того же ключа, что Earth-xxx) — только в теме Zola.
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.background(Danger.copy(alpha = if (zola.crimson) 0.22f else 0.10f), RoundedCornerShape(4.dp))
                        .border(1.dp, Danger.copy(alpha = if (zola.crimson) 0.7f else 0.35f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        ru.gidravpn.hydra.data.model.ZolaLore.codeNameOf(selectedServer),
                        color = if (zola.crimson) Danger else AccentIndigo, fontSize = 9.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontWeight = FontWeight.Bold,
                        maxLines = 1, softWrap = false,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.background(AccentIndigo.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                    .border(1.dp, AccentIndigo.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                // 0.8.6-a2: Earth-616 — только без выбранного сервера; иначе вселенная зависит от сервера.
                Text(ru.gidravpn.hydra.data.model.MarvelTimeline.labelOf(selectedServer), color = AccentIndigo, fontSize = 9.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontWeight = FontWeight.Bold)
            }
        }
        // Тактическая полоса ZOLA-OS (0.8.7): реальный статус, реальный аптайм и реальный резерв — без вымышленных метрик.
        if (zola != null) ZolaTacticalStrip(vm, state, selectedServer, crimson = zola.crimson, taps = hail.taps)
    }
}

/** Тактическая полоса ZOLA-OS: одна строка моноширинного текста под бренд-баром; кормится только реальными данными. */
@Composable
private fun ZolaTacticalStrip(
    vm: MainViewModel,
    state: ConnectionState,
    selectedServer: ru.gidravpn.hydra.data.model.ServerProfile?,
    crimson: Boolean,
    taps: Int,
) {
    val servers by vm.servers.collectAsState()
    val head = remember(selectedServer, servers) { ru.gidravpn.hydra.data.model.ZolaLore.secondHeadOf(selectedServer, servers) }
    val accent = if (crimson) Danger else AccentIndigo
    // Всё в полосе — реальные данные: имя состояния соединения, число узлов в реестре, реальный резерв.
    val parts = buildList {
        add(state.name)
        add("REGISTRY · ${servers.size}")
        add(if (head.exists) "TWO-HEADS: ${head.chainDepth}" else "TWO-HEADS: —")
        if (taps > 0) add("HAIL ×$taps")
    }
    Text(
        parts.joinToString("  //  "),
        color = accent, fontSize = 9.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().background(SurfaceDim.copy(alpha = 0.6f)).padding(horizontal = 16.dp, vertical = 3.dp),
    )
}

@Composable
private fun NavBar(current: Tab, onSelect: (Tab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(SurfaceDim).navigationBarsPadding().padding(vertical = 8.dp),
    ) {
        Tab.entries.forEach { t ->
            val active = t == current
            val color = if (active) AccentCyan else TextMuted
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                // Пункты равной ширины: раньше отступы 16dp не оставляли «Настройкам» места и подпись рвалась на две строки.
                modifier = Modifier.weight(1f).tabItem(active) { onSelect(t) }.heightIn(min = 48.dp).padding(horizontal = 2.dp, vertical = 4.dp)
            ) {
                // Подпись ниже уже читается TalkBack — у иконки описание не дублируем.
                Icon(t.icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(t.label),
                    color = color,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1, softWrap = false, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Пункт навигации: для TalkBack — вкладка с признаком «выбрано», для пульта (TV) — рамка фокуса. */
@Composable
private fun Modifier.tabItem(selected: Boolean, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    return this
        .then(if (focused) Modifier.border(2.dp, AccentCyan, RoundedCornerShape(12.dp)) else Modifier)
        .selectable(selected = selected, interactionSource = src, indication = null, role = Role.Tab, onClick = onClick)
}
