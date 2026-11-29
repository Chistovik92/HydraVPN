package ru.gidravpn.hydra.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import ru.gidravpn.hydra.data.model.HotspotSettings
import ru.gidravpn.hydra.desktop.ui.HydraApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UiOperationalStateTest {
    private fun state(active: DesktopSettings, pending: DesktopSettings, status: Status = Status.CONNECTED) = UiState(
        data = HydraState(settings = pending),
        operationalSettings = active,
        status = status,
        blocked = status == Status.ERROR,
    )

    @Test fun operationalEndpointAndCredentialsIgnorePendingEdits() {
        val activeLan = HotspotSettings(enabled = true, port = 11081, username = "active-user", password = "active-pass")
        val pendingLan = HotspotSettings(enabled = true, port = 22081, username = "pending-user", password = "pending-pass")
        val active = DesktopSettings(mode = ConnectionMode.PROXY, proxyPort = 11080, lanShare = activeLan)
        val pending = DesktopSettings(mode = ConnectionMode.TUN, proxyPort = 22080, lanShare = pendingLan)
        val ui = state(active, pending)

        assertEquals("127.0.0.1:11080", displayProxyEndpoint(ui))
        assertEquals(activeLan, displayLanShare(ui))
        assertEquals("127.0.0.1:11080", displayProxyEndpoint(ui.copy(status = Status.ERROR, blocked = true)))
        assertEquals(activeLan, displayLanShare(ui.copy(status = Status.ERROR, blocked = true)))
    }

    @Test fun pendingOnlyEndpointIsShownWhenNoSessionIsActive() {
        val pending = DesktopSettings(proxyPort = 22080, lanShare = HotspotSettings(enabled = true, port = 22081))
        val disconnected = UiState(data = HydraState(settings = pending))
        assertEquals("127.0.0.1:22080", displayProxyEndpoint(disconnected))
        assertEquals(pending.lanShare, displayLanShare(disconnected))

        val activeWithoutLan = disconnected.copy(
            status = Status.CONNECTED,
            operationalSettings = DesktopSettings(mode = ConnectionMode.TUN, proxyPort = 11080),
        )
        assertEquals("127.0.0.1:22080", displayProxyEndpoint(activeWithoutLan))
        assertNull(operationalProxyEndpoint(activeWithoutLan), "TUN has no operational local proxy endpoint")
        assertNull(displayLanShare(activeWithoutLan), "pending LAN edits must not invent a running listener")
    }

    @Test fun homeAndSettingsRenderWithDifferentOperationalAndPendingSettings() {
        val file = File.createTempFile("hydra-operational-ui", ".json").apply { deleteOnExit(); delete() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val c = AppController(scope, Store(file), background = false)
        try {
            val active = DesktopSettings(
                mode = ConnectionMode.PROXY,
                proxyPort = 11080,
                lanShare = HotspotSettings(enabled = true, port = 11081, username = "active", password = "active-pass"),
            )
            val pending = DesktopSettings(
                mode = ConnectionMode.TUN,
                proxyPort = 22080,
                lanShare = HotspotSettings(enabled = true, port = 22081, username = "pending", password = "pending-pass"),
            )
            c.updateSettings { pending }
            c.previewState { it.copy(status = Status.CONNECTED, statusText = "connected", operationalSettings = active) }
            for (tab in listOf(0, 6)) {
                val scene = ImageComposeScene(980, 680, Density(1f)) { HydraApp(c, c.ui.value, onRelaunchAdmin = {}, startTab = tab) }
                val png = scene.render(1_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes
                scene.close()
                assertTrue(png.size > 10_000, "screen $tab must render operational state")
            }
        } finally { scope.cancel() }
    }
}
