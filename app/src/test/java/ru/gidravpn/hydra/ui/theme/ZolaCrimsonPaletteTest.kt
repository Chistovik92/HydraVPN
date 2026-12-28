package ru.gidravpn.hydra.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.ZolaPalette

/**
 * 0.8.7: багровый режим «Hail Hydra» — палитра меняется **только** в теме Zola (Ambient) и только при включённом режиме.
 * Остальные темы (Red Skull, Winter Soldier, Material You) — самостоятельные, их палитра не перекрашивается.
 */
class ZolaCrimsonPaletteTest {
    @Test fun crimsonIsOnlyEverAppliedOnZolaTheme() {
        val zolaOnly = ThemeMode.entries.filter { ZolaPalette.isCrimson(it.name, hailHydraOn = true) }
        assertEquals(listOf(ThemeMode.AMBIENT), zolaOnly)
        ThemeMode.entries.forEach { assertFalse(ZolaPalette.isCrimson(it.name, hailHydraOn = false)) }
    }

    @Test fun zolaIsExactlyTheAmbientTheme() {
        val zola = ThemeMode.entries.filter { ZolaPalette.isZola(it.name) }
        assertEquals(listOf(ThemeMode.AMBIENT), zola)
    }

    @Test fun crimsonPaletteMatchesSharedConstants() {
        // toArgb(): 0xAARRGGBB — та же упаковка, что у констант ZolaPalette (0xFF0A0305 = непрозрачный sRGB).
        fun argb(c: Color): Long = c.toArgb().toLong() and 0xFFFFFFFFL
        assertEquals(ZolaPalette.CRIMSON_BG, argb(CrimsonPalette.bg))
        assertEquals(ZolaPalette.CRIMSON_SURFACE, argb(CrimsonPalette.surface))
        assertEquals(ZolaPalette.CRIMSON_ACCENT, argb(CrimsonPalette.accent))
        assertEquals(ZolaPalette.CRIMSON_SECONDARY, argb(CrimsonPalette.accentSecondary))
        assertEquals(ZolaPalette.CRIMSON_DIM, argb(CrimsonPalette.betaAccent))
    }

    @Test fun crimsonPaletteIsADistinctVariantOfZolaNotOfOtherThemes() {
        // Багровый — вариант Zola: от изумрудного Ambient отличаются акцент, фон и поверхность...
        assertTrue(CrimsonPalette.accent != AmbientPalette.accent)
        assertTrue(CrimsonPalette.bg != AmbientPalette.bg)
        assertTrue(CrimsonPalette.surface != AmbientPalette.surface)
        // ...но это не Stealth и не AMOLED.
        assertTrue(CrimsonPalette.accent != StealthPalette.accent)
        assertTrue(CrimsonPalette.bg != AmoledPalette.bg)
    }
}
