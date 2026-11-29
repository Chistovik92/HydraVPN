package ru.gidravpn.hydra.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class ColorTest {
    @Test fun ambientUsesArnimZolaPalette() {
        assertEquals(Color(0xFF030604), AmbientPalette.bg)
        assertEquals(Color(0xFF08110B), AmbientPalette.surface)
        assertEquals(Color(0xFF00FF66), AmbientPalette.accent)
        assertEquals(Color(0xFF00A843), AmbientPalette.betaAccent)
        assertEquals(Color(0xFFFF2A3C), AmbientPalette.danger)
        assertEquals(Color(0xFF00E5FF), AmbientPalette.accentSecondary)
        assertEquals(AmbientPalette.accent, AmbientPalette.success)
    }
}
