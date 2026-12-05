package ru.gidravpn.hydra.data.geo

import kotlin.test.Test
import kotlin.test.assertEquals

/** Пресет «Заблокированное в РФ → обход DPI» меняет только список своих источников geo-баз. */
class GeoSettingsTest {
    private val stored = GeoSettings(
        autoUpdate = false,
        intervalHours = 6,
        ipSource = GeoSources.V2FLY_DAT.id,
        extraIp = listOf("youtube"),
        custom = listOf(
            CustomGeoSource(GeoKind.SITE, "youtube", "https://example.com/youtube.srs"),
            CustomGeoSource(GeoKind.SITE, "ru-blocked", "https://example.com/old-ru-blocked.srs"),
        ),
    )

    @Test fun ruBlockedPresetKeepsEveryStoredSetting() {
        val r = stored.withRuBlockedSources()

        assertEquals(false, r.autoUpdate)
        assertEquals(6, r.intervalHours)
        assertEquals(GeoSources.V2FLY_DAT.id, r.ipSource)
        assertEquals(listOf("youtube"), r.extraIp)
        assertEquals(listOf("youtube", "ru-blocked", "ru-blocked"), r.custom.map { it.name })
        assertEquals(stored.custom.first(), r.custom.first(), "свои источники не трогаются")
    }

    @Test fun ruBlockedSourcesPointToRunetfreedomRuleSets() {
        val custom = stored.withRuBlockedSources().custom

        assertEquals(CustomGeoSource(GeoKind.SITE, GeoSettings.RU_BLOCKED, GeoSources.RUNETFREEDOM.site[0].replace("{name}", "ru-blocked")), custom[1])
        assertEquals(CustomGeoSource(GeoKind.IP, GeoSettings.RU_BLOCKED, GeoSources.RUNETFREEDOM.ip[0].replace("{name}", "ru-blocked")), custom[2])
    }

    @Test fun presetIsIdempotent() {
        val once = stored.withRuBlockedSources()

        assertEquals(once, once.withRuBlockedSources())
    }
}
