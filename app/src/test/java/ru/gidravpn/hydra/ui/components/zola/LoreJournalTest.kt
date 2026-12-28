package ru.gidravpn.hydra.ui.components.zola

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.ClearanceFactors
import ru.gidravpn.hydra.data.model.DnsProvider
import ru.gidravpn.hydra.data.model.Ipv6Mode
import ru.gidravpn.hydra.data.model.ShieldClearance

/**
 * Чистая логика дока ZOLA-OS: журнал наблюдений и бейдж допуска.
 * Уровень считает общая формула `ShieldClearance` (`:shared`, слой 3.3) — здесь только маппинг настроек Android.
 */
class LoreJournalTest {

    // ----- Журнал наблюдений --------------------------------------------------------------------

    @Test fun emptyJournalShowsHonestIdleLineNotAFakeFeed() {
        assertEquals("IDLE", loreTickerText(emptyList(), "IDLE"))
        assertNull(LoreJournal().latest)
    }

    @Test fun journalKeepsOnlyLastCapacityEntriesInOrder() {
        val j = LoreJournal(capacity = 3)
        (1..5).forEach { j.offer(LoreTag.SHIELD, "line $it") }

        assertEquals(listOf("line 3", "line 4", "line 5"), j.entries.value.map { it.line })
        assertEquals("line 5", loreTickerText(j.entries.value, "IDLE").removePrefix("[SHIELD] "))
    }

    @Test fun journalIgnoresBlankLinesAndConsecutiveDuplicates() {
        val j = LoreJournal()
        j.offer(LoreTag.ZOLA, "   ")
        j.offer(LoreTag.ZOLA, "Kill Switch: трафик заблокирован")
        j.offer(LoreTag.ZOLA, "Kill Switch: трафик заблокирован")
        j.offer(LoreTag.TVA, "Kill Switch: трафик заблокирован") // другой тег — это другое событие
        j.offer(LoreTag.ZOLA, "Подключено")

        assertEquals(listOf(LoreTag.ZOLA, LoreTag.TVA, LoreTag.ZOLA), j.entries.value.map { it.tag })
    }

    @Test fun journalTrimsLines() {
        val j = LoreJournal()
        j.offer(LoreTag.INSIGHT, "  +2 / =0 / ✕0  ")
        assertEquals("+2 / =0 / ✕0", j.latest?.line)
    }

    @Test fun tickerPrefixesTheLineWithItsLoreTag() {
        val entries = listOf(LoreEntry(LoreTag.QUADJET, "подписка синхронизирована: Panel (12 серв.)"))
        assertEquals("[QUADJET] подписка синхронизирована: Panel (12 серв.)", loreTickerText(entries, "IDLE"))
    }

    @Test fun journalClearEmptiesTheBuffer() {
        val j = LoreJournal()
        j.offer(LoreTag.SHIELD, "канал отключено → подключено")
        j.clear()
        assertTrue(j.entries.value.isEmpty())
    }

    // ----- Бейдж допуска: маппинг реальных настроек Android на ShieldClearance --------------------

    private fun level(
        killSwitch: Boolean = false,
        dns: DnsProvider = DnsProvider.SYSTEM,
        ipv6: Ipv6Mode = Ipv6Mode.ENABLE,
        alwaysOn: Boolean = false,
        hydra: Boolean = false,
    ) = loreBadgeState(killSwitch, dns, ipv6, alwaysOn, hydra)

    @Test fun noHardeningGivesLevelOneCourier() {
        assertEquals(LoreBadgeState(level = 1, label = "КУРЬЕР", controlLost = false), level())
    }

    @Test fun levelIsMonotoneMoreProtectionNeverLowersIt() {
        val base = level().level
        assertTrue(level(killSwitch = true).level > base)
        assertTrue(level(ipv6 = Ipv6Mode.BLOCK).level > base)
        assertTrue(level(dns = DnsProvider.CLOUDFLARE).level > base)
        assertTrue(level(alwaysOn = true).level > base)
    }

    @Test fun eachRealAndroidSettingAddsExactlyOneLevel() {
        val base = level().level
        assertEquals(base + 1, level(killSwitch = true).level)
        assertEquals(base + 1, level(alwaysOn = true).level)
        assertEquals(base + 1, level(ipv6 = Ipv6Mode.BLOCK).level)
        assertEquals(base + 1, level(dns = DnsProvider.CLOUDFLARE).level)
        assertEquals(base + 1, level(dns = DnsProvider.ADGUARD).level)
    }

    @Test fun allFourAndroidSettingsGiveLevelFive() {
        val all = level(killSwitch = true, dns = DnsProvider.CLOUDFLARE, ipv6 = Ipv6Mode.BLOCK, alwaysOn = true)
        assertEquals(5, all.level)
        assertEquals("РУКОВОДИТЕЛЬ СТАНЦИИ", all.label)
        assertFalse(all.controlLost)
    }

    @Test fun androidMappingNeverPassesTlsFragmentSoSixIsOutOfReachHere() {
        // На Android нет фактора фрагментации TLS — он всегда выключен, поэтому формула даёт не больше 5.
        val f = loreBadgeFactors(true, DnsProvider.CLOUDFLARE, Ipv6Mode.BLOCK, true, hydra = false)
        assertEquals(ClearanceFactors(killSwitch = true, dnsLocked = true, ipv6Blocked = true, strictGuard = true), f)
        assertEquals(5, ShieldClearance.levelOf(f))
    }

    @Test fun hydraIsAlwaysSevenWithControlLostAndNeverChangesSettings() {
        val s = level(hydra = true)
        assertEquals(7, s.level)
        assertEquals("СОВЕТ Щ.И.Т. // УРОВЕНЬ 7", s.label)
        assertTrue(s.controlLost)
        // Hail Hydra не зависит от настроек: пустые и полные настройки дают один и тот же бейдж.
        assertEquals(s, level(killSwitch = true, dns = DnsProvider.CLOUDFLARE, ipv6 = Ipv6Mode.BLOCK, alwaysOn = true, hydra = true))
        // А без hydra controlLost никогда не выставляется.
        assertFalse(level(killSwitch = true, dns = DnsProvider.CLOUDFLARE, ipv6 = Ipv6Mode.BLOCK, alwaysOn = true).controlLost)
    }

    @Test fun levelNeverLeavesOneToSeven() {
        assertTrue(level().level in 1..LORE_MAX_CLEARANCE)
        assertTrue(level(hydra = true).level in 1..LORE_MAX_CLEARANCE)
        assertEquals(7, LORE_CLEARANCE_LABELS.size)
        assertEquals(ShieldClearance.LABELS, LORE_CLEARANCE_LABELS)
    }

    @Test fun labelsFollowRadarCanon() {
        assertEquals(listOf("КУРЬЕР", "АГЕНТ", "ОПЕРАТИВНИК", "АНАЛИТИК"), LORE_CLEARANCE_LABELS.take(4))
        assertEquals("РУКОВОДИТЕЛЬ СТАНЦИИ", LORE_CLEARANCE_LABELS[4])
        assertEquals("ДИРЕКТОРАТ", LORE_CLEARANCE_LABELS[5])
    }
}
