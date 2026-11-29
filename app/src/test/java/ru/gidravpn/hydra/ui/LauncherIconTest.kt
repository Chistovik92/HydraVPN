package ru.gidravpn.hydra.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.gidravpn.hydra.ui.theme.ThemeMode

class LauncherIconTest {
    @Test fun explicitChoiceIgnoresTheme() {
        ThemeMode.entries.forEach { theme ->
            assertEquals("ru.gidravpn.hydra.LauncherAmbient", LauncherIcon.aliasFor(LauncherIconChoice.AMBIENT, theme))
            assertEquals("ru.gidravpn.hydra.LauncherStealth", LauncherIcon.aliasFor(LauncherIconChoice.STEALTH, theme))
            assertEquals("ru.gidravpn.hydra.LauncherOcean", LauncherIcon.aliasFor(LauncherIconChoice.OCEAN, theme))
            assertEquals("ru.gidravpn.hydra.LauncherAmber", LauncherIcon.aliasFor(LauncherIconChoice.AMBER, theme))
            assertEquals("ru.gidravpn.hydra.LauncherHydraOne", LauncherIcon.aliasFor(LauncherIconChoice.HYDRA_ONE, theme))
            assertEquals("ru.gidravpn.hydra.LauncherHydraTwo", LauncherIcon.aliasFor(LauncherIconChoice.HYDRA_TWO, theme))
            assertEquals("ru.gidravpn.hydra.LauncherHydraThree", LauncherIcon.aliasFor(LauncherIconChoice.HYDRA_THREE, theme))
        }
    }

    @Test fun followThemeMapsStealthOnly() {
        ThemeMode.entries.forEach { theme ->
            val expected = if (theme == ThemeMode.STEALTH) {
                "ru.gidravpn.hydra.LauncherStealth"
            } else {
                "ru.gidravpn.hydra.LauncherAmbient"
            }
            assertEquals(expected, LauncherIcon.aliasFor(LauncherIconChoice.FOLLOW_THEME, theme))
        }
    }
}
