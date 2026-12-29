package ru.gidravpn.hydra.desktop.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Test
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.ZolaConsole
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.DesktopSettings
import ru.gidravpn.hydra.desktop.HydraState
import ru.gidravpn.hydra.desktop.Status
import ru.gidravpn.hydra.desktop.Store
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 0.8.7, аудит ПК: лента «ZOLA TAPE BANKS» кормится от настоящего [AppController.ui] (`StateFlow`) тем же кодом, что и
 * панель на главной (`c.ui.collect { feed.apply(tape, …) }`), — без окна. Проверяет связку целиком: реальные снимки
 * состояния из контроллера → [ZolaTapeFeed] → лента. Прежняя панель читала захваченный `ui` и не получала ни одной строки.
 *
 * Файл состояния — в `build/` модуля (внутри проекта), не в системном Temp.
 */
class ZolaTapeFeedControllerTest {

    private val profile = ServerProfile(
        id = 1,
        name = "node",
        protocolId = "vless",
        address = "example.com",
        port = 443,
        uuidOrPassword = "11111111-2222-3333-4444-555555555555",
    )

    private fun controller(): Pair<AppController, File> {
        val dir = File("build/zola-tape-feed").apply { mkdirs() }
        val file = File(dir, "hydra.json").apply { delete() }
        Store(file).save(HydraState(servers = listOf(profile), settings = DesktopSettings(selectedServerId = 1)))
        return AppController(CoroutineScope(SupervisorJob() + Dispatchers.IO), Store(file), background = false) to file
    }

    private fun await(timeoutMs: Long = 5_000, what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(condition(), "$what — условие не выполнено за ${timeoutMs} мс")
    }

    @Test fun realControllerStateFlowFeedsTheTape() {
        val (c, stateFile) = controller()
        // как в панели: лента — состояние Compose, кормится коллектором StateFlow; счётчик — сколько снимков пришло
        val tape = AtomicReference(emptyList<ZolaConsole.Line>())
        val snapshots = AtomicInteger()
        // скорость из последнего снимка, который коллектор уже прогнал через ленту (барьер: «тик обработан»)
        val processedUpSpeed = AtomicReference(-1L)
        val feed = ZolaTapeFeed()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val job = scope.launch {
            c.ui.collect { s ->
                val next = feed.apply(tape.get(), s.status.name, s.selected?.name, s.log, s.journal)
                if (next != tape.get()) tape.set(next)
                processedUpSpeed.set(s.upSpeed)
                snapshots.incrementAndGet()
            }
        }
        try {
            // первый снимок — история (журнал пуст): лента пуста
            await(what = "первый снимок") { snapshots.get() >= 1 }
            Thread.sleep(150)
            assertEquals(emptyList(), tape.get(), "первый снимок не должен давать строк")

            // как в приложении: connect() меняет статус и пишет первую строку журнала
            c.previewState { it.copy(status = Status.CONNECTING, statusText = "Подключение…", log = listOf("Hydra: подключение к node")) }
            await(what = "подключение") { tape.get().size >= 2 }
            assertEquals(
                listOf(
                    ZolaConsole.Line(ZolaConsole.Tag.TVA_MONITOR, "STATUS → CONNECTING · node"),
                    ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "Hydra: подключение к node"),
                ),
                tape.get(),
            )

            // ядро пишет журнал, статус сменился
            c.previewState { it.copy(status = Status.CONNECTED, statusText = "Подключено", log = it.log + "sing-box started") }
            await(what = "журнал ядра") { tape.get().size >= 4 }
            assertEquals(ZolaConsole.Line(ZolaConsole.Tag.TVA_MONITOR, "STATUS → CONNECTED · node"), tape.get()[2])
            assertEquals(ZolaConsole.Line(ZolaConsole.Tag.ZOLA_AI, "sing-box started"), tape.get()[3])
            val size = tape.get().size

            // тик трафика: то же состояние, тот же журнал — лента не растёт (прежде эффект перезапускался на каждом тике)
            repeat(5) { n -> c.previewState { it.copy(upSpeed = 1_000L + n, downSpeed = 2_000L + n) } }
            await(what = "последний тик трафика обработан коллектором") { processedUpSpeed.get() == 1_004L }
            assertEquals(size, tape.get().size, "тики трафика не должны добавлять строки")

            // журнал наблюдений: реальная синхронизация подписки
            c.previewState { it.copy(journal = it.journal + "[QUADJET] ПОДПИСКА :: СИНХРОНИЗИРОВАНА") }
            await(what = "журнал наблюдений") { tape.get().size >= size + 1 }
            assertEquals(ZolaConsole.Line(ZolaConsole.Tag.TVA_MONITOR, "[QUADJET] ПОДПИСКА :: СИНХРОНИЗИРОВАНА"), tape.get().last())
        } finally {
            job.cancel()
            scope.cancel()
            stateFile.delete()
        }
    }
}
