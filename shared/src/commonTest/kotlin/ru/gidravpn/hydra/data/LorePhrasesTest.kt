package ru.gidravpn.hydra.data

import ru.gidravpn.hydra.data.model.LoreCodenames
import ru.gidravpn.hydra.data.model.LorePhrases
import ru.gidravpn.hydra.data.model.ObservationLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Эталон общий с `LorePhrasesTests`, `ObservationLogTests`, `LoreCodenamesTests` в Swift. */
class LorePhrasesTest {

    @Test
    fun everyRadarCodeIsAccepted() {
        for (code in LorePhrases.WINTER_SOLDIER_CODES) {
            assertTrue(LorePhrases.isWinterSoldierCode(code), "code=$code")
            assertTrue(LorePhrases.isActivationPhrase(code), "code=$code")
        }
        for (phrase in LorePhrases.HYDRA_ACTIVATION_PHRASES) {
            assertTrue(LorePhrases.isHydraActivationPhrase(phrase), "phrase=$phrase")
            assertTrue(LorePhrases.isActivationPhrase(phrase), "phrase=$phrase")
        }
        assertEquals(26, LorePhrases.WINTER_SOLDIER_CODES.size)
        assertEquals(13, LorePhrases.HYDRA_ACTIVATION_PHRASES.size)
    }

    @Test
    fun uppercaseAndPunctuationVariantsAreAccepted() {
        assertTrue(LorePhrases.isActivationPhrase("  HAIL   HYDRA "))
        assertTrue(LorePhrases.isActivationPhrase("Hail, Hydra!"))
        assertTrue(LorePhrases.isActivationPhrase("РЖАВЫЙ;"))
        assertTrue(LorePhrases.isActivationPhrase("Код 17."))
        assertTrue(LorePhrases.isActivationPhrase("КОД17"))
        assertTrue(LorePhrases.isActivationPhrase("Code 17!"))
        assertTrue(LorePhrases.isActivationPhrase("Тоска ржавый семнадцать рассвет печь девять добросердечный возвращение на родину один грузовой вагон"))
    }

    @Test
    fun nonPhrasesAreRejected() {
        for (s in listOf("", "   ", "hydra", "hail", "shield", "тоска ржавый", "winter", "soldier", "семнадцать код", "/hydra")) {
            assertFalse(LorePhrases.isActivationPhrase(s), "rejected: '$s'")
        }
    }

    @Test
    fun normalizeIsExactlyRadar() {
        assertEquals("hello world", LorePhrases.normalize("  Hello,  WORLD. "))
        assertEquals("код 17", LorePhrases.normalize(" Код; 17! "))
        assertEquals("triskelion", LorePhrases.normalize("TRISKELION"))
    }
}

class ObservationLogTest {
    @Test
    fun linesCarryRealValues() {
        assertEquals("[SHIELD] СОСТОЯНИЕ :: Не подключено → Подключено", ObservationLog.stateChanged("Не подключено", "Подключено"))
        assertEquals("[QUADJET] ПОДПИСКА \"Мой тариф\" :: СИНХРОНИЗИРОВАНА :: УЗЛОВ: 42", ObservationLog.subscriptionSynced("Мой тариф", 42))
        assertEquals("[INSIGHT] GEO-БАЗА geoip :: ОБНОВЛЕНА :: ЗАПИСЕЙ: 120000", ObservationLog.geoUpdated("geoip", 120000))
        assertEquals("[TVA] УЗЕЛ HELICARRIER :: ВЫБРАН", ObservationLog.nodeChosen("HELICARRIER"))
        assertEquals("[TVA] УЗЕЛ :: НЕ ВЫБРАН", ObservationLog.nodeChosen(null))
        assertEquals("[QUADJET] КАНАЛ ОБНОВЛЕНИЙ stable :: ПРОВЕРКА :: обновлений нет", ObservationLog.updateChecked("stable", "обновлений нет"))
    }

    @Test
    fun deterministic() {
        assertEquals(ObservationLog.geoUpdated("geosite", 5), ObservationLog.geoUpdated("geosite", 5))
    }
}

class LoreCodenamesTest {
    private val names = listOf("HELICARRIER", "TRISKELION", "QUADJET-CHANNEL", "SECTOR-LEHIGH", "CAMP-LEHIGH-NJ", "OUTPOST-616")

    @Test
    fun namesAreExactlyTheExtendedCanon() {
        assertEquals(names, LoreCodenames.NAMES)
        // Общие векторы с Swift: те же адреса — те же имена на обеих платформах.
        assertEquals("OUTPOST-616", LoreCodenames.of("node1.example.com"))
        assertEquals("HELICARRIER", LoreCodenames.of("node2.example.com"))
        assertEquals("HELICARRIER", LoreCodenames.of("exit.example.com"))
        // «Разные — разные»: два разных адреса из выборки дают разные имена.
        assertNotEquals(LoreCodenames.of("node1.example.com"), LoreCodenames.of("node2.example.com"))
    }

    @Test
    fun stableForSameInputAndCaseInsensitive() {
        assertEquals(LoreCodenames.of("node1.example.com"), LoreCodenames.of("node1.example.com"))
        assertEquals(LoreCodenames.of("node1.example.com"), LoreCodenames.of("  NODE1.Example.COM "))
        assertTrue(LoreCodenames.of("node1.example.com") in names)
    }

    @Test
    fun noIdGivesNoName() {
        assertNull(LoreCodenames.of(""))
        assertNull(LoreCodenames.of("  "))
        assertNull(LoreCodenames.line(null))
    }

    @Test
    fun hundredIdsUseAllSixNamesWithoutDuplicatePerId() {
        val assigned = (1..100).map { LoreCodenames.of("server-$it.example.com")!! }
        assertEquals(100, assigned.size)
        assertEquals(names.toSet(), assigned.toSet(), "все шесть имён заняты: ${assigned.toSet()}")
        // Каждый идентификатор получает ровно одно имя; одинаковый ввод — одинаковый результат в любом порядке.
        assertEquals(assigned, (1..100).reversed().map { LoreCodenames.of("server-$it.example.com")!! }.reversed())
    }
}
