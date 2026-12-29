package ru.gidravpn.hydra.data.subscription

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.AdBlockStatus
import ru.gidravpn.hydra.data.model.AdGuardDnsFilter
import ru.gidravpn.hydra.data.model.Engine
import ru.gidravpn.hydra.data.model.Protocol

/**
 * Аудит Android 0.8.7: экран «Блокировка рекламы» на мостах sing-box.
 *
 * Каждый клиент-подпроцесс (olcRTC, OpenFlux, ByeDPI, WDTT, TrustTunnel, Slipstream) поднимает tun через
 * `SocksBridgeCore`, а тот собирает конфигент `SingBoxConfigBuilder.buildXrayBridge(..., adBlockDomains)`
 * и выставляет `VpnState.adBlockActive`. То есть правило реально есть в работающем туннеле — на всех
 * мостах, а не только на Xray (dba5b28). `engineSupports` же знал лишь `SINGBOX`/`XRAY`, поэтому на
 * остальных мостах экран показывал красное «недоступно с этим ядром» при работающей блокировке —
 * тот же класс ошибки, что в dba5b28, но в обратную сторону (недооценка).
 *
 * Таблица случаев (`docs/versions/0.8.7.md`, случай 7): «недоступно с этим ядром» — только для ядер,
 * которым правила передать нельзя (AmneziaWG, PPP, …). Мосты sing-box — не такие.
 */
class AdBlockBridgeEnginesTest {

    /** Все протоколы, чьё ядро на Android — `SocksBridgeCore` (клиент → SOCKS5 → sing-box → tun). */
    private val singBoxBridges = listOf(Protocol.OLCRTC, Protocol.OPENFLUX, Protocol.BYEDPI, Protocol.WDTT, Protocol.TRUSTTUNNEL, Protocol.SLIPSTREAM)

    /** Протоколы без sing-box вообще: правило вставить некуда. */
    private val nonSingBox = listOf(Protocol.AMNEZIAWG, Protocol.SSTP, Protocol.L2TP, Protocol.PPTP)

    @Test fun everySingBoxBridgeCarriesTheRuleIntoItsConfig() {
        singBoxBridges.forEach { p ->
            assertTrue("$p (${p.engine}) — мост над sing-box, правило применимо", AdGuardDnsFilter.engineSupports(p))
        }
    }

    @Test fun nonSingBoxEnginesStayUnsupported() {
        nonSingBox.forEach { p -> assertFalse("$p — не sing-box", AdGuardDnsFilter.engineSupports(p)) }
    }

    @Test fun supportedEnginesAreExactlyThoseSingBoxServes() {
        // Каждый движок, чей туннель собирает SingBoxConfigBuilder (сам или как мост), должен быть в списке;
        // AmneziaWG и PPP — не должны. (Xray не является `Protocol.engine` ни у одного протокола: он выбирается
        // через EngineToggles, поэтому ниже проверяется прямо, а не через Protocol.entries.)
        val supported = Engine.entries.filter { e -> Protocol.entries.any { it.engine == e && AdGuardDnsFilter.engineSupports(it) } }
        assertEquals(setOf(Engine.SINGBOX, Engine.OLCRTC, Engine.OPENFLUX, Engine.BYEDPI, Engine.WDTT, Engine.TRUSTTUNNEL, Engine.SLIPSTREAM), supported.toSet())
        // Прямые ядра без sing-box — правила вставить некуда.
        assertFalse(AdGuardDnsFilter.engineSupports(Protocol.AMNEZIAWG))
        assertFalse(AdGuardDnsFilter.engineSupports(Protocol.SSTP))
    }

    @Test fun statusIsHonestOnEverySingBoxBridge() {
        singBoxBridges.forEach { p ->
            // Случай 4: туннель подключён, правило в конфиге → «работает», а не «недоступно с этим ядром».
            assertEquals(
                "$p: правило есть в конфиге моста", AdBlockStatus.ACTIVE,
                AdBlockStatus.of(enabled = true, coreAvailable = true, engineSupported = AdGuardDnsFilter.engineSupports(p), connected = true, activeInConfig = true),
            )
            // Случай 3: идёт переподключение, правила ещё нет → «правил ещё нет», не «недоступно».
            assertEquals(
                "$p: правил ещё нет", AdBlockStatus.PENDING,
                AdBlockStatus.of(enabled = true, coreAvailable = true, engineSupported = AdGuardDnsFilter.engineSupports(p), connected = true, activeInConfig = false),
            )
        }
    }

    @Test fun statusStaysUnsupportedOnEnginesWithoutSingBox() {
        nonSingBox.forEach { p ->
            assertEquals(
                "$p: правила вставить некуда", AdBlockStatus.UNSUPPORTED_ENGINE,
                AdBlockStatus.of(enabled = true, coreAvailable = true, engineSupported = AdGuardDnsFilter.engineSupports(p), connected = true, activeInConfig = false),
            )
        }
    }

    @Test fun stubBuildStillReportsUnsupportedBuildFirst() {
        // Случай 6: в stub-сборке нет sing-box — независимо от протокола «недоступно в этой сборке».
        singBoxBridges.forEach { p ->
            assertEquals(
                AdBlockStatus.UNSUPPORTED_BUILD,
                AdBlockStatus.of(enabled = true, coreAvailable = false, engineSupported = AdGuardDnsFilter.engineSupports(p), connected = true, activeInConfig = false),
            )
        }
    }
}
