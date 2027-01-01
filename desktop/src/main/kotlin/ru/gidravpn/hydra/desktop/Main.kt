package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.i18n.t

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.DisposableEffect
import ru.gidravpn.hydra.desktop.core.AppNet
import ru.gidravpn.hydra.desktop.tray.TrayController
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import ru.gidravpn.hydra.desktop.ui.SnapHost
import ru.gidravpn.hydra.desktop.ui.UninstallerScreen
import ru.gidravpn.hydra.desktop.ui.HydraApp
import kotlinx.coroutines.launch
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    // hydra://crypt1/… из зарегистрированной схемы ОС (0.8.4-rc1): ссылку забирает запущенный экземпляр.
    // ОС передаёт аргумент в кавычках — нормализация (LinkText.hydraFromArg) снимает их и регистр схемы.
    val deepLink = args.firstNotNullOfOrNull { ru.gidravpn.hydra.data.subscription.LinkText.hydraFromArg(it, Platform.urlScheme) }
    // «Удалить Hydra» из меню приложений (0.8.6-a2): отдельное окно деинсталлятора, без ядра и настроек.
    if (ru.gidravpn.hydra.desktop.core.Uninstall.ARG in args) return runUninstaller(purge = ru.gidravpn.hydra.desktop.core.Uninstall.PURGE_ARG in args)
    // Второй экземпляр запустил бы второе ядро на тех же портах.
    if (!SingleInstance.acquire(deepLink != null)) {
        val failure = SingleInstance.lastError
        when {
            failure != null -> javax.swing.JOptionPane.showMessageDialog(null,
                t("s47f3c6f142", "Не удалось проверить блокировку единственного экземпляра:\\n{0}\\nЗапуск отменён, чтобы не оставить два набора ядер.", failure),
                Platform.appName, javax.swing.JOptionPane.ERROR_MESSAGE)
            deepLink != null -> ru.gidravpn.hydra.desktop.core.LinkHandoff.offer(deepLink)
            else -> javax.swing.JOptionPane.showMessageDialog(null, t("s096108dc70", "{0} уже запущена.", Platform.appName), Platform.appName, javax.swing.JOptionPane.INFORMATION_MESSAGE)
        }
        exitProcess(if (failure != null) 1 else 0)
    }
    AppNet.install()
    application(exitProcessOnExit = true) {
        val composeScope = rememberCoroutineScope()
        // SupervisorJob: исключение в одной фоновой задаче (например, бот ответил мусором) не должно отменять весь AppController —
        // с обычным Job после него переставали работать «Подключить» и «Отключить».
        val scope = remember {
            kotlinx.coroutines.CoroutineScope(
                composeScope.coroutineContext + kotlinx.coroutines.SupervisorJob(composeScope.coroutineContext[kotlinx.coroutines.Job]) +
                    kotlinx.coroutines.CoroutineExceptionHandler { _, e -> System.err.println(t("sd396918ad8", "Hydra: необработанная ошибка в фоновой задаче: {0}: {1}", e::class.simpleName, e.message)) },
            )
        }
        val controller = remember { AppController(scope) }
        val ui by controller.ui.collectAsState()
        // «Щелчок» (0.8.6-a2): пока false — обычное окно; true — распад и удаление поверх него.
        var snap by remember { mutableStateOf<Boolean?>(null) }  // null — нет; false — сохранив данные; true — вместе с данными
        val windowTitle = "${Platform.appName} ${Platform.version}"
        val iconBytes = remember { AppController::class.java.getResourceAsStream("/hydra-icon.png")!!.use { it.readBytes() } }
        // Иконка окна и панели задач — по выбору в «Оформлении» (0.7.9), как на Android.
        val iconRes = ui.data.settings.appIcon.resource(ui.data.settings.theme)
        val icon = remember(iconRes) {
            val bytes = AppController::class.java.getResourceAsStream(iconRes)?.use { it.readBytes() } ?: iconBytes
            BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap())
        }
        // Ярлыки («Пуск», рабочий стол, меню приложений) и Dock — тоже по выбору иконки, в фоне.
        LaunchedEffect(iconRes) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                ru.gidravpn.hydra.desktop.core.LauncherIcon.apply(ui.data.settings.appIcon, ui.data.settings.theme)
                // Ярлык «Удалить Hydra» рядом с ярлыком Hydra (только для установленной программы).
                ru.gidravpn.hydra.desktop.core.Uninstall.installLaunchers()
            }
        }
        // Автозапуск при входе в систему — сразу в трей (если трей есть).
        var visible by remember { mutableStateOf(!(runCatching { java.awt.SystemTray.isSupported() }.getOrDefault(false) && ru.gidravpn.hydra.desktop.core.Autostart.MINIMIZED_ARG in args)) }

        fun quit() {
            // Нельзя отпустить single-instance и завершить JVM, пока owned-ядро/listener живы или teardown не доказан.
            if (!controller.shutdownBounded()) return
            SingleInstance.release()
            exitApplication()
        }

        // Значок в трее и плашка со сведениями о подключении (0.7.5): общая с Classic, на AWT.
        val tray = remember {
            TrayController(controller, scope, javax.imageio.ImageIO.read(iconBytes.inputStream()), onOpen = { visible = true }, onQuit = ::quit)
        }
        val trayOk = remember { tray.install() }
        DisposableEffect(Unit) { onDispose { tray.remove() } }

        LaunchedEffect(Unit) {
            Runtime.getRuntime().addShutdownHook(Thread { controller.shutdown() })
            controller.quitHandler = ::quit
            controller.snapHandler = { purge -> snap = purge }
            controller.onStartup(ru.gidravpn.hydra.desktop.core.Elevation.RECONNECT_ARG in args)
            // Схема ${Platform.urlScheme}:// в ОС и передача ссылки от второго экземпляра (0.8.4-rc1).
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { ru.gidravpn.hydra.desktop.core.UrlScheme.register() }
            }
            deepLink?.let { controller.import(it) }
            ru.gidravpn.hydra.desktop.core.LinkHandoff.watch { link -> scope.launch { controller.import(link) } }
            // macOS: ссылку работающему экземпляру приносит Apple Event (LaunchServices) — приём через eawt (0.8.4-rc2).
            ru.gidravpn.hydra.desktop.core.MacLinkHandler.attach { link -> scope.launch { controller.import(link) } }
        }

        Window(
            onCloseRequest = {
                // С активным VPN окно уходит в трей; без трея или без VPN — выход.
                if (trayOk && ui.active) visible = false else quit()
            },
            visible = visible,
            title = windowTitle,
            icon = icon,
            // 0.8.6-b2: окно по умолчанию подобрано так, чтобы вкладка «Главная» помещалась целиком (замер HomeFitTest);
        // на маленьком экране размер ограничен экраном.
        state = rememberWindowState(size = defaultWindowSize()),
        ) {
            window.minimumSize = java.awt.Dimension(820, 560)
            SnapHost(
                active = snap != null, windowTitle = windowTitle, purge = snap == true,
                teardown = { controller.shutdownBounded() },
                onExit = ::quit,
                onDismiss = { snap = null },
            ) {
                HydraApp(controller, ui, onRelaunchAdmin = { controller.relaunchElevated() })
            }
        }
    }
}

/** Размер главного окна по умолчанию: 1180×840, но не больше экрана без запаса на панель задач и рамки. */
internal fun defaultWindowSize(): DpSize {
    val screen = runCatching { java.awt.Toolkit.getDefaultToolkit().screenSize }.getOrNull()
    val w = screen?.let { minOf(1180, it.width - 80) } ?: 1180
    val h = screen?.let { minOf(840, it.height - 120) } ?: 840
    return DpSize(w.coerceAtLeast(820).dp, h.coerceAtLeast(560).dp)
}

/**
 * Окно деинсталлятора. Работающая Hydra мешает удалению (свои файлы заняты), поэтому при запущенном экземпляре
 * окно только объясняет это. Блокировка экземпляра держится до выхода окна.
 */
private fun runUninstaller(purge: Boolean): Unit = application(exitProcessOnExit = true) {
    val busy = when {
        SingleInstance.acquire() -> null
        SingleInstance.lastError != null -> t("sf01684f37a", "Не удалось проверить, запущена ли {0} ({1}).\\nУдалите {2} штатным средством системы.", Platform.appName, SingleInstance.lastError, Platform.appName)
        else -> t("sa66539d852", "{0} сейчас запущена. Закройте её (значок в трее → «Выход») и запустите удаление снова.", Platform.appName)
    }
    Window(
        onCloseRequest = ::exitApplication,
        title = t("s5fb3611af5", "Удаление {0}", Platform.appName),
        state = rememberWindowState(size = DpSize(640.dp, 480.dp)),
    ) {
        window.minimumSize = java.awt.Dimension(560, 420)
        ru.gidravpn.hydra.desktop.ui.UninstallerScreen(busy, onExit = ::exitApplication, purgeArg = purge)
    }
    SingleInstance.release()
}

