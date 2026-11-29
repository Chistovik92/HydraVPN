package ru.gidravpn.hydra.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileThemeIdentityTest {
    @Test fun everyThemeHasItsOwnHydraTerminalIdentity() {
        val identities = ThemeMode.entries.map { it.mobileIdentity }

        assertEquals(ThemeMode.entries.size, identities.map { it.osName }.toSet().size)
        identities.forEach { identity ->
            assertTrue(identity.osName.startsWith("HYDRA // "))
            assertTrue(identity.projectName.endsWith("VPN CORE") || identity.projectName.endsWith("ADAPTIVE CELL"))
            assertTrue(identity.relayName.endsWith("TG WS"))
            assertTrue(identity.tickerName.isNotBlank())
        }
    }

    @Test fun zolaAndWinterSoldierKeepTheirCanonicalMobileNames() {
        assertEquals("HYDRA // ZOLA-OS", ThemeMode.AMBIENT.mobileIdentity.osName)
        assertEquals("PROJECT INSIGHT // VPN CORE", ThemeMode.AMBIENT.mobileIdentity.projectName)
        assertEquals("HYDRA // WINTER-OS", ThemeMode.AMOLED.mobileIdentity.osName)
    }
}
