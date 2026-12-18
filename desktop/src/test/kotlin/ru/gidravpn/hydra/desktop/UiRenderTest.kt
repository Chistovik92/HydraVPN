package ru.gidravpn.hydra.desktop

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.jetbrains.skia.EncodedImageFormat
import ru.gidravpn.hydra.desktop.ui.HydraApp
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Все экраны собираются и рисуются без окна (ловит падения композиции до релиза). */
class UiRenderTest {

    @Test
    fun `every screen renders`() {
        val out = File(System.getProperty("hydra.configDump") ?: "build").parentFile.resolve("ui-render").apply { mkdirs() }
        val storeFile = File.createTempFile("hydra-ui", ".json").apply { deleteOnExit(); delete() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val c = AppController(scope, Store(storeFile), background = false)
        c.import(
            "vless://11111111-2222-3333-4444-555555555555@nl.example.com:443?security=reality&pbk=x&sid=1&sni=a.com#Нидерланды\n" +
                "trojan://pw@de.example.com:443#Германия\n" +
                "awg://AAAA@fi.example.com:51820#AmneziaWG Финляндия",
        )
        // Все редакторы маршрутизации и раздачи — открыты, чтобы рисовались и они.
        c.updateRouting {
            it.copy(appMode = ru.gidravpn.hydra.data.model.SplitTunnelMode.EXCLUDE, apps = listOf("chrome.exe"),
                netMode = ru.gidravpn.hydra.data.model.SplitTunnelMode.INCLUDE,
                geoMode = ru.gidravpn.hydra.data.model.GeoRoutingMode.DIRECT)
        }
        c.addNetRule(null, "youtube.com")
        c.setLanShare(true)
        c.saveProfile("Дом")
        c.toast(null)
        for (tab in 0 until 9) {
            val scene = ImageComposeScene(980, 680, Density(1f)) {
                val ui by c.ui.collectAsState()
                HydraApp(c, ui, onRelaunchAdmin = {}, startTab = tab)
            }
            scene.render(0)
            val img = scene.render(1_000_000_000L)
            val png = img.encodeToData(EncodedImageFormat.PNG)!!.bytes
            File(out, "screen-$tab.png").writeBytes(png)
            scene.close()
            assertTrue(png.size > 10_000, "экран $tab пустой")
        }
        // «Обход DPI» (0.8.6-b2): отдельной вкладки zapret2 больше нет — пакетные движки zapret и zapret2 выбираются в списке
        // «Движок» на «Маршруты» → «Обход DPI». В тестах бинарей в пакете нет; рисуем вкладку для прокси-движка и для
        // каждого пакетного движка — остановленного и работающего.
        val zapret2Custom = "--filter-tcp=443 --filter-l7=tls --payload=tls_client_hello --lua-desync=multisplit:pos=2,midsld"
        val zapretCustom = "--filter-tcp=443 --dpi-desync=fake,multisplit --dpi-desync-split-pos=2,midsld --dpi-desync-fooling=md5sig"
        val states = listOf(
            "proxy" to ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Proxy(ru.gidravpn.hydra.data.dpi.DpiEngine.SPOOFDPI),
            "zapret2-stopped" to ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet(ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2),
            "zapret2-running" to ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet(ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2),
            "zapret-stopped" to ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet(ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET),
            "zapret-running" to ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet(ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET),
        )
        for ((name, choice) in states) {
            when (choice) {
                is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Proxy -> c.setDpiEngine(choice.engine.id)
                is ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet -> c.setDpiEngine(choice.engine.id)
            }
            c.updateZapret2 { it.copy(preset = ru.gidravpn.hydra.desktop.core.Zapret2Preset.CUSTOM, custom = zapret2Custom) }
            c.updatePacket(ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET) { it.copy(preset = ru.gidravpn.hydra.desktop.core.Zapret2Preset.CUSTOM, custom = zapretCustom) }
            val running = name.endsWith("running")
            c.previewState {
                it.copy(zapret2Running = running, zapret2Error = if (running) null else if (name.endsWith("stopped")) "winws не запустился. test" else null,
                    packetEngine = (choice as? ru.gidravpn.hydra.desktop.core.DpiEngineChoice.Packet)?.engine ?: ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2)
            }
            val scene = ImageComposeScene(980, 680, Density(1f)) {
                val ui by c.ui.collectAsState()
                androidx.compose.material3.MaterialTheme { ru.gidravpn.hydra.desktop.ui.RoutingScreen(c, ui, ru.gidravpn.hydra.desktop.ui.RouteTab.DPI) }
            }
            scene.render(0)
            val png = scene.render(1_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File(out, "dpi-$name.png").writeBytes(png)
            scene.close()
            assertTrue(png.size > 10_000, "экран dpi-$name пустой")
        }
        scope.cancel()
    }
}
