package ru.gidravpn.hydra.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.LorePhrases

/**
 * Аудит Android 0.8.7: активационная фраза в поле поиска серверов (второй вход в «Hail Hydra»).
 *
 * До исправления `ServersScreen` звал `vm.onLoreInput(it)` из `onValueChange` — на **каждый** символ.
 * Кодовые слова включают обычные слова и числа («один», «девять», «печь», «one», «nine», «семнадцать»),
 * поэтому при обычном поиске сервера ввод префикса, совпавшего с кодовым словом, открывал посреди
 * набора диалог «Включить Паранойю (Kill Switch)?» — запрос на изменение защиты из обычного поиска.
 *
 * Правило: фраза распознаётся только по **явной отправке** (IME Search / Enter), а не по каждому символу.
 * Ввод продолжает нормально фильтровать список; сам вход во «Hail Hydra» по-прежнему открывает тот же
 * диалог подтверждения и ничего не включает сам.
 */
class LoreInputPolicyTest {

    @Test fun typingACodeWordAsPrefixNeverTriggers() {
        // Каждый промежуточный шаг набора «Одесса» — не отправка, диалог не открывается, даже когда
        // префикс в точности равен кодовому слову.
        assertFalse(LoreInputPolicy.shouldActivate(text = "о", submitted = false))
        assertFalse(LoreInputPolicy.shouldActivate(text = "од", submitted = false))
        assertFalse(LoreInputPolicy.shouldActivate(text = "один", submitted = false))
        // Контроль: то же слово — действительно кодовое, распознаётся только по явной отправке.
        assertTrue(LorePhrases.isActivationPhrase("один"))
        assertTrue(LoreInputPolicy.shouldActivate(text = "один", submitted = true))
    }

    @Test fun typingAServerNameContainingCodeWordsNeverTriggers() {
        for (t in listOf("One", "nine", "Furnace", "Daybreak", "Homecoming", "девять", "печь", "Winter", "Soldier")) {
            assertFalse("'$t' при наборе", LoreInputPolicy.shouldActivate(t, submitted = false))
        }
    }

    @Test fun explicitSubmitOfACodeWordOpensTheSameDialog() {
        assertTrue(LoreInputPolicy.shouldActivate("hail hydra", submitted = true))
        assertTrue(LoreInputPolicy.shouldActivate("Hail, Hydra!", submitted = true))
        assertTrue(LoreInputPolicy.shouldActivate("один", submitted = true))
        assertTrue(LoreInputPolicy.shouldActivate("Код 17", submitted = true))
    }

    @Test fun submitOfOrdinarySearchTextDoesNothing() {
        for (t in listOf("", "   ", "Одесса", "amsterdam", "hydra", "hail", "одесса 1", "один два")) {
            assertFalse("'$t' отправлено", LoreInputPolicy.shouldActivate(t, submitted = true))
        }
    }

    @Test fun theFeatureStillRecognisesEveryRadarPhraseOnSubmit() {
        (LorePhrases.WINTER_SOLDIER_CODES + LorePhrases.HYDRA_ACTIVATION_PHRASES).forEach {
            assertTrue("'$it'", LoreInputPolicy.shouldActivate(it, submitted = true))
        }
    }
}
