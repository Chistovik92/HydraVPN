package ru.gidravpn.hydra.ui.components.zola

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.ClearanceFactors
import ru.gidravpn.hydra.data.model.DnsProvider
import ru.gidravpn.hydra.data.model.Ipv6Mode

/**
 * Аудит Android 0.8.7: маппинг реальных настроек Android на `ShieldClearance` для бейджа дока.
 *
 * `VpnState.alwaysOn` — это пара `(isAlwaysOn, isLockdownEnabled)`: системный Always-on VPN и
 * «Блокировать соединения без VPN». Канон (`ShieldClearance`, док-комментарий `strictGuard`) требует
 * **оба** условия: «системный Always-on VPN + „Блокировать соединения без VPN"». До исправления
 * `LoreDockHost` передавал `alwaysOn?.first == true` — то есть только первый флаг, и уровень допуска
 * завышался на единицу при включённом Always-on без блокировки. Уровень — не метрика платности, он лишь
 * отражает реально включённые настройки, поэтому завышение — та самая «вымышленная метрика».
 */
class LoreDockStrictGuardTest {

    private fun badge(alwaysOn: Pair<Boolean, Boolean>?) = loreBadgeState(
        killSwitch = false, dnsProvider = DnsProvider.SYSTEM, ipv6Mode = Ipv6Mode.ENABLE,
        alwaysOn = strictGuardOf(alwaysOn), hydra = false,
    )

    @Test fun alwaysOnWithoutLockdownIsNotStrictGuard() {
        // Always-on включён, «Блокировать соединения без VPN» — нет: утечка при разрыве возможна, это не строгая защита.
        val s = badge(true to false)
        assertEquals(1, s.level)
        assertEquals(ClearanceFactors(), loreBadgeFactors(false, DnsProvider.SYSTEM, Ipv6Mode.ENABLE, strictGuardOf(true to false), hydra = false))
    }

    @Test fun alwaysOnWithLockdownIsStrictGuard() {
        val s = badge(true to true)
        assertEquals(2, s.level)
        assertEquals("АГЕНТ", s.label)
    }

    @Test fun lockdownFlagAloneWithoutAlwaysOnIsNotStrictGuard() {
        // Смысла не имеет (lockdown без Always-on не выставляется), но значение пары не должно завышать уровень.
        assertEquals(1, badge(false to true).level)
    }

    @Test fun unknownStateIsNotStrictGuard() {
        assertEquals(1, badge(null).level)
        assertEquals(1, badge(false to false).level)
    }
}
