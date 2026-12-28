package ru.gidravpn.hydra.data

import ru.gidravpn.hydra.data.model.ClearanceFactors
import ru.gidravpn.hydra.data.model.DnsProvider
import ru.gidravpn.hydra.data.model.Ipv6Mode
import ru.gidravpn.hydra.data.model.ShieldClearance
import ru.gidravpn.hydra.data.model.TlsFragmentMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Эталон общий с `ShieldClearanceTests` в Swift (HydraKit): те же векторы — те же уровни на обеих платформах. */
class ShieldClearanceTest {

    @Test
    fun labelsAreExactlyRadarSeven() {
        assertEquals(
            listOf("КУРЬЕР", "АГЕНТ", "ОПЕРАТИВНИК", "АНАЛИТИК", "РУКОВОДИТЕЛЬ СТАНЦИИ", "ДИРЕКТОРАТ", "СОВЕТ Щ.И.Т. // УРОВЕНЬ 7"),
            ShieldClearance.LABELS,
        )
        assertEquals(7, ShieldClearance.LABELS.size)
        assertEquals(7, ShieldClearance.MAX_LEVEL)
    }

    @Test
    fun noFactorsIsLevelOne() {
        assertEquals(1, ShieldClearance.levelOf(ClearanceFactors()))
        assertEquals("SHIELD CLEARANCE LEVEL 1", ShieldClearance.badge(1))
        assertEquals("КУРЬЕР", ShieldClearance.label(1))
        assertEquals("Щ.И.Т. // уровень допуска 1: КУРЬЕР", ShieldClearance.title(1))
    }

    @Test
    fun eachFactorAddsOneLevel() {
        assertEquals(2, ShieldClearance.levelOf(ClearanceFactors(killSwitch = true)))
        assertEquals(2, ShieldClearance.levelOf(ClearanceFactors(dnsLocked = true)))
        assertEquals(2, ShieldClearance.levelOf(ClearanceFactors(ipv6Blocked = true)))
        assertEquals(2, ShieldClearance.levelOf(ClearanceFactors(strictGuard = true)))
        assertEquals(2, ShieldClearance.levelOf(ClearanceFactors(tlsFragment = true)))
        assertEquals(4, ShieldClearance.levelOf(ClearanceFactors(killSwitch = true, dnsLocked = true, ipv6Blocked = true)))
    }

    @Test
    fun allHardeningOnIsSix() {
        val all = ClearanceFactors(killSwitch = true, dnsLocked = true, ipv6Blocked = true, strictGuard = true, tlsFragment = true)
        assertEquals(6, ShieldClearance.levelOf(all))
        assertEquals("SHIELD CLEARANCE LEVEL 6", ShieldClearance.badge(6))
        assertEquals("ДИРЕКТОРАТ", ShieldClearance.label(6))
        assertFalse(ShieldClearance.controlLost(all))
    }

    @Test
    fun hydraIsSevenAndControlLost() {
        val h = ClearanceFactors(hydra = true)
        assertEquals(7, ShieldClearance.levelOf(h))
        assertTrue(ShieldClearance.controlLost(h))
        assertEquals("СОВЕТ Щ.И.Т. // УРОВЕНЬ 7", ShieldClearance.label(7))
        assertEquals("SHIELD CLEARANCE LEVEL 7", ShieldClearance.badge(7))
        assertEquals("Щ.И.Т. // уровень допуска 7: СОВЕТ Щ.И.Т. // УРОВЕНЬ 7 :: КОНТРОЛЬ ПОТЕРЯН", ShieldClearance.titleWithControl(h))
        // С другими факторами — всё равно 7.
        assertEquals(7, ShieldClearance.levelOf(ClearanceFactors(killSwitch = true, hydra = true)))
    }

    @Test
    fun addingAFactorNeverLowersTheLevel() {
        val flags = listOf(
            { f: ClearanceFactors -> f.copy(killSwitch = true) },
            { f: ClearanceFactors -> f.copy(dnsLocked = true) },
            { f: ClearanceFactors -> f.copy(ipv6Blocked = true) },
            { f: ClearanceFactors -> f.copy(strictGuard = true) },
            { f: ClearanceFactors -> f.copy(tlsFragment = true) },
        )
        // Все 32 комбинаций: включение любого фактора не понижает уровень.
        for (mask in 0 until 32) {
            val base = ClearanceFactors(
                killSwitch = mask and 1 != 0, dnsLocked = mask and 2 != 0, ipv6Blocked = mask and 4 != 0,
                strictGuard = mask and 8 != 0, tlsFragment = mask and 16 != 0,
            )
            val level = ShieldClearance.levelOf(base)
            for (set in flags) assertTrue(ShieldClearance.levelOf(set(base)) >= level, "mask=$mask")
        }
    }

    @Test
    fun badgeAndTitleClampOutOfRange() {
        assertEquals("SHIELD CLEARANCE LEVEL 1", ShieldClearance.badge(0))
        assertEquals("SHIELD CLEARANCE LEVEL 7", ShieldClearance.badge(99))
        assertEquals("КУРЬЕР", ShieldClearance.label(0))
        assertEquals("СОВЕТ Щ.И.Т. // УРОВЕНЬ 7", ShieldClearance.label(99))
    }

    @Test
    fun factorsLineListsOnlyRealEnabledSettings() {
        assertEquals("базовая защита", ShieldClearance.factorsLine(ClearanceFactors()))
        assertEquals("Kill Switch · IPv6 заблокирован", ShieldClearance.factorsLine(ClearanceFactors(killSwitch = true, ipv6Blocked = true)))
        assertEquals(5, ClearanceFactors(killSwitch = true, dnsLocked = true, ipv6Blocked = true, strictGuard = true, tlsFragment = true).enabledNames().size)
    }

    @Test
    fun factoryReadsRealSettingEnums() {
        // Android/shared: факторы собираются из настоящих enum настроек, без ручных сравнений в UI.
        assertEquals(ClearanceFactors(), ClearanceFactors.of(false, DnsProvider.SYSTEM, Ipv6Mode.ENABLE, false, TlsFragmentMode.OFF))
        assertEquals(
            ClearanceFactors(killSwitch = true, dnsLocked = true, ipv6Blocked = true, strictGuard = true, tlsFragment = true),
            ClearanceFactors.of(true, DnsProvider.CLOUDFLARE, Ipv6Mode.BLOCK, true, TlsFragmentMode.TCP),
        )
        assertEquals(
            ClearanceFactors(dnsLocked = true, tlsFragment = true),
            ClearanceFactors.of(false, DnsProvider.CUSTOM, Ipv6Mode.ENABLE, false, TlsFragmentMode.RECORD),
        )
        assertEquals(7, ShieldClearance.levelOf(ClearanceFactors.of(false, DnsProvider.SYSTEM, Ipv6Mode.ENABLE, false, TlsFragmentMode.OFF, hydra = true)))
    }
}
