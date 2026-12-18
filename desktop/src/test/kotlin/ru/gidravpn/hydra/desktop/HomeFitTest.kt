package ru.gidravpn.hydra.desktop

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assume.assumeTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.Subscription
import ru.gidravpn.hydra.desktop.ui.HydraApp
import java.io.File

/** Временный замер: помещается ли вкладка «Главная» в окно заданного размера. */
class HomeFitTest {
    /** Окно по умолчанию (0.8.6-b2): 1180×840 либо меньше, если экран меньше; не ниже минимума 820×560. */
    @Test fun defaultWindowIsHomeSized() {
        val s = ru.gidravpn.hydra.desktop.defaultWindowSize()
        assumeTrue(runCatching { java.awt.Toolkit.getDefaultToolkit().screenSize }.isSuccess)
        val screen = java.awt.Toolkit.getDefaultToolkit().screenSize
        val maxW = minOf(1180, screen.width - 80).coerceAtLeast(820)
        val maxH = minOf(840, screen.height - 120).coerceAtLeast(560)
        org.junit.Assert.assertEquals(DpSize(maxW.dp, maxH.dp), s)
    }
    @Test fun homeFit() {
        val dir = System.getenv("HYDRA_HOMEFIT_DIR") ?: return assumeTrue(false)
        val out = File(dir).apply { mkdirs() }
        val now = System.currentTimeMillis()
        val servers = (1..6).map { id ->
            ServerProfile(id = id.toLong(), name = "Node $id", protocolId = "vless", address = "n$id.example.net", port = 443,
                uuidOrPassword = "00000000-0000-0000-0000-00000000000$id", security = "reality", subscriptionId = 1, pingMs = 38)
        }
        val sub = Subscription(id = 1, name = "Hydra VPN", serverTitle = "Hydra VPN", url = "https://sub.example.net/demo", lastUpdated = now,
            expireAt = now / 1000 + 21 * 86400, totalBytes = 200L shl 30, downloadBytes = 37L shl 30, uploadBytes = 4L shl 30, botPanel = "1")
        val file = File.createTempFile("hydra-fit", "json").apply { deleteOnExit(); delete() }
        Store(file).save(HydraState(servers = servers, subscriptions = listOf(sub), settings = DesktopSettings(selectedServerId = 1)))
        val c = AppController(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Store(file), background = false)
        c.previewState { it.copy(status = Status.CONNECTED, statusText = "Подключено к sing-box", connectedId = 1, delayMs = 41,
            downSpeed = 4_200_000, upSpeed = 380_000, downTotal = 612L shl 20, upTotal = 48L shl 20,
            engine = ru.gidravpn.hydra.data.model.EngineToggles.Kind.SINGBOX,
            log = listOf("[12:01:02] INFO inbound/tun[tun-in]: started", "[12:01:02] INFO outbound/vless[proxy]: connected", "[12:01:05] INFO router: sniff tls: example.com")) }
        for ((w, h) in listOf(980 to 680, 1100 to 760, 1180 to 820, 1280 to 900, 1180 to 840, 1100 to 760)) {
            val scene = ImageComposeScene(w, h, Density(1f)) {
                val ui by c.ui.collectAsState()
                HydraApp(c, ui, onRelaunchAdmin = {}, startTab = 0)
            }
            scene.render(0)
            val png = scene.render(1_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File(out, "home-$w-$h.png").writeBytes(png)
            scene.close()
        }
    }
}
