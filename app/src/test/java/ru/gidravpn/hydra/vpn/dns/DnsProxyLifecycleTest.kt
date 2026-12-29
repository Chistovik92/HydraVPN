package ru.gidravpn.hydra.vpn.dns

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.AdBlockMode
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile

/**
 * «Полный фильтр (dnsproxy)» (0.8.7): машина состояний сайдкара, решения о перезапуске и решение
 * «нужен ли сайдкар этому подключению». Всё чистое — без процессов и Android.
 */
class DnsProxyLifecycleTest {

    @Test fun freshLifecycleIsOff() {
        val l = DnsProxyLifecycle()
        assertEquals(DnsProxyState.OFF, l.state)
        assertEquals(0, l.crashes)
    }

    @Test fun startThenReady() {
        val l = DnsProxyLifecycle()
        l.starting(); assertEquals(DnsProxyState.STARTING, l.state)
        l.ready(); assertEquals(DnsProxyState.READY, l.state)
    }

    @Test fun crashWithinBudgetIsRestarted() {
        val l = DnsProxyLifecycle()
        l.starting(); l.ready()
        repeat(DnsProxyPolicy.MAX_RESTARTS) { n ->
            assertTrue("падение ${n + 1} должно перезапускать", l.crashed())
            assertEquals(DnsProxyState.CRASHED, l.state)
        }
    }

    @Test fun crashBeyondBudgetFailsForGood() {
        val l = DnsProxyLifecycle()
        repeat(DnsProxyPolicy.MAX_RESTARTS) { l.crashed() }
        assertFalse(l.crashed())
        assertEquals(DnsProxyState.FAILED, l.state)
        // Дальнейшие падения уже ничего не меняют: FAILED — конечное состояние до переподключения.
        assertFalse(l.crashed())
        assertEquals(DnsProxyState.FAILED, l.state)
    }

    @Test fun restartDelayGrowsLinearlyAndIsCapped() {
        assertEquals(1_000L, DnsProxyPolicy.restartDelay(1))
        assertEquals(2_000L, DnsProxyPolicy.restartDelay(2))
        assertEquals(3_000L, DnsProxyPolicy.restartDelay(3))
        assertEquals("потолок 3 с", 3_000L, DnsProxyPolicy.restartDelay(7))
    }

    @Test fun offResetsCrashCounterForTheNextConnection() {
        val l = DnsProxyLifecycle()
        repeat(DnsProxyPolicy.MAX_RESTARTS + 1) { l.crashed() }
        assertEquals(DnsProxyState.FAILED, l.state)
        l.off()
        assertEquals(DnsProxyState.OFF, l.state)
        assertEquals(0, l.crashes)
        assertTrue(l.crashed())
    }

    @Test fun failedIsTerminalUntilOff() {
        val l = DnsProxyLifecycle()
        l.starting(); l.failed()
        assertEquals(DnsProxyState.FAILED, l.state)
        l.ready()   // поздний «готов» (устаревший пробник) после отказа не должен воскрешать сайдкар
        assertEquals(DnsProxyState.FAILED, l.state)
        l.off(); l.starting(); l.ready()
        assertEquals(DnsProxyState.READY, l.state)
    }
}

/** Решение о запуске: включён режим, есть бинарь, движок умеет, не amneziawg-go. */
class DnsProxyDecisionTest {

    private fun profile(p: Protocol) = ServerProfile(
        name = "test", protocolId = p.id, address = "203.0.113.10", port = 443,
        uuidOrPassword = "b831381d-6324-4d53-ad4f-8cda48b30811", security = "tls", sni = "example.com",
    )

    @Test fun offOrRuleSetNeverStartsTheSidecar() {
        val sstp = profile(Protocol.SSTP)
        assertFalse(DnsProxyDecision.forProfile(enabled = false, AdBlockMode.DNSPROXY, true, sstp, false))
        assertFalse(DnsProxyDecision.forProfile(enabled = true, AdBlockMode.RULE_SET, true, sstp, false))
    }

    @Test fun missingBinaryNeverStartsTheSidecar() {
        assertFalse(DnsProxyDecision.forProfile(true, AdBlockMode.DNSPROXY, binaryPresent = false, profile(Protocol.SSTP), false))
        assertFalse(DnsProxyDecision.forProfile(true, AdBlockMode.DNSPROXY, binaryPresent = false, profile(Protocol.VLESS), false))
    }

    @Test fun pppEnginesUseTheSidecarViaTunBridge() {
        for (p in listOf(Protocol.SSTP, Protocol.L2TP, Protocol.PPTP)) {
            assertTrue(p.name, DnsProxyDecision.forProfile(true, AdBlockMode.DNSPROXY, true, profile(p), false))
            assertTrue(p.name, DnsProxyDecision.viaTunBridge(p.engine))
        }
    }

    @Test fun singBoxEnginesUseTheSidecarViaConfig() {
        for (p in listOf(Protocol.VLESS, Protocol.VMESS, Protocol.SSH)) {
            assertTrue(p.name, DnsProxyDecision.forProfile(true, AdBlockMode.DNSPROXY, true, profile(p), false))
            assertFalse(p.name, DnsProxyDecision.viaTunBridge(p.engine))
        }
    }

    @Test fun amneziaWgIsHonestlyUnsupported() {
        assertFalse(DnsProxyDecision.forProfile(true, AdBlockMode.DNSPROXY, true, profile(Protocol.AMNEZIAWG), false))
    }

    @Test fun wireGuardServedByAwgIsUnsupportedToo() {
        // Обычный WireGuard по протоколу — SINGBOX, но EngineToggles может отдать его amneziawg-go.
        val wg = profile(Protocol.WIREGUARD)
        assertTrue(DnsProxyDecision.forProfile(true, AdBlockMode.DNSPROXY, true, wg, servedByAwg = false))
        assertFalse(DnsProxyDecision.forProfile(true, AdBlockMode.DNSPROXY, true, wg, servedByAwg = true))
    }

    @Test fun noEngineNoSidecar() {
        assertFalse(DnsProxyDecision.startSidecar(DnsProxyDecision.Input(true, AdBlockMode.DNSPROXY, true, engine = null)))
    }
}

/** Публикуемое состояние: ядро PPP берёт порт только у готового сайдкара. */
class DnsProxyRuntimeTest {

    @Test fun portIsExposedOnlyWhenReady() {
        DnsProxyRuntime.reset()
        DnsProxyRuntime.state = DnsProxyState.STARTING; DnsProxyRuntime.port = 5353
        assertNull(DnsProxyRuntime.tunBridgePort())
        DnsProxyRuntime.state = DnsProxyState.CRASHED
        assertNull(DnsProxyRuntime.tunBridgePort())
        DnsProxyRuntime.state = DnsProxyState.FAILED
        assertNull(DnsProxyRuntime.tunBridgePort())
        DnsProxyRuntime.state = DnsProxyState.READY
        assertEquals(5353, DnsProxyRuntime.tunBridgePort())
        DnsProxyRuntime.reset()
        assertNull(DnsProxyRuntime.port)
        assertEquals(DnsProxyState.OFF, DnsProxyRuntime.state)
    }

    @Test fun stateFlowMirrorsState() {
        DnsProxyRuntime.reset()
        DnsProxyRuntime.state = DnsProxyState.READY
        assertEquals(DnsProxyState.READY, DnsProxyRuntime.stateFlow.value)
        DnsProxyRuntime.reset()
        assertEquals(DnsProxyState.OFF, DnsProxyRuntime.stateFlow.value)
    }
}
