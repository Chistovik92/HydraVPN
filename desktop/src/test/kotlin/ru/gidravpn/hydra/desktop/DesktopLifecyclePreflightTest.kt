package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.data.dpi.DpiSettings
import org.json.JSONObject
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.routing.RouteKind
import ru.gidravpn.hydra.data.routing.RouteTarget
import ru.gidravpn.hydra.data.tgws.TgWsPreset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** LAN preflight выполняется без RAS, sidecar и sing-box. */
class DesktopLifecyclePreflightTest {
    private val profile = ServerProfile(id = 1, name = "test", protocolId = "vless", address = "example.com", port = 443)

    private fun lanSettings(port: Int): DesktopSettings {
        val defaults = DesktopSettings()
        return defaults.copy(lanShare = defaults.lanShare.copy(enabled = true, port = port, password = "secret1"))
    }

    @Test fun pptpLanShareCapabilityFailsBeforeRas() {
        val error = assertNotNull(pptpLanShareError(lanSettings(2081)))
        assertTrue(error.contains("PPTP"))
        assertTrue(error.contains("не поддерживается"))
        assertNull(pptpLanShareError(DesktopSettings()))
    }

    @Test fun lanShareRejectsActiveTgWsListenerPorts() {
        val tgws = TgWsPreset.rules()
        assertTrue(tgws.isNotEmpty())
        assertTrue(tgws.all { it.kind == RouteKind.CIDR })
        for (port in listOf(RouteTarget.TGWS_PORT, RouteTarget.TGWS_MT_PORT)) {
            val base = lanSettings(port)
            val settings = base.copy(routing = base.routing.copy(routes = base.routing.routes.copy(rules = tgws)))
            val error = assertFailsWith<IllegalArgumentException> {
                validateLanListenerPorts(settings, profile, listOf(profile))
            }
            assertTrue(error.message!!.contains(port.toString()))
            assertTrue(error.message!!.contains("TG WS"))
        }
    }

    @Test fun realTgWsPresetSurvivesDesktopRoutePlanning() {
        val base = DesktopSettings()
        val settings = base.copy(routing = base.routing.copy(
            routes = base.routing.routes.copy(rules = TgWsPreset.rules()),
        ))

        val plan = desktopRoutePlan(settings.routing.routes, profile, listOf(profile)) { _, tag ->
            JSONObject().put("type", "direct").put("tag", tag)
        }

        assertEquals(TgWsPreset.rules(), plan.rules)
        assertTrue(plan.needsTgWs)
    }

    @Test fun lanShareRejectsActiveDpiListenerPort() {
        val base = lanSettings(2081)
        val settings = base.copy(routing = base.routing.copy(
            routes = base.routing.routes.copy(dpi = DpiSettings(enabled = true, port = 2081)),
        ))

        val error = assertFailsWith<IllegalArgumentException> {
            validateLanListenerPorts(settings, profile, listOf(profile))
        }
        assertTrue(error.message!!.contains("2081"))
        assertTrue(error.message!!.contains("ByeDPI"))
    }

    @Test fun everyPairOfFixedListenersIsCheckedForCollision() {
        val names = listOf("локальный прокси", "LAN", "ByeDPI", "TG WS SOCKS5", "TG WS MTProto")
        for (a in names.indices) for (b in a + 1 until names.size) {
            val listeners = names.mapIndexed { index, name -> name to (20_000 + index) }.toMutableList()
            listeners[a] = names[a] to 24_000
            listeners[b] = names[b] to 24_000
            val error = assertFailsWith<IllegalArgumentException> { validateFixedListenerPorts(listeners) }
            assertTrue(error.message!!.contains(names[a]))
            assertTrue(error.message!!.contains(names[b]))
        }
    }

    @Test fun dynamicPortsSkipFixedListenersAndSameStartSelections() {
        val base = lanSettings(22000)
        val settings = base.copy(
            proxyPort = 21000,
            routing = base.routing.copy(routes = base.routing.routes.copy(dpi = DpiSettings(enabled = true, port = 23000))),
        )
        val candidates = ArrayDeque(listOf(
            settings.proxyPort,
            settings.lanShare.port,
            RouteTarget.TGWS_PORT,
            RouteTarget.TGWS_MT_PORT,
            23000,
            24000,
            24000,
            24001,
        ))
        val allocator = DynamicPortAllocator(settings) { candidates.removeFirst() }

        assertEquals(24000, allocator.next())
        assertEquals(24001, allocator.next())
        assertTrue(candidates.isEmpty())
    }
}
