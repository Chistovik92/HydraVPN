package ru.gidravpn.hydra.ui

import ru.gidravpn.hydra.data.model.LorePhrases

/**
 * Когда ввод в поле поиска серверов считается активационной фразой ZOLA-OS (второй вход в «Hail Hydra», 0.8.7).
 *
 * Аудит Android 0.8.7: раньше `ServersScreen` проверял ввод на каждом символе (`onValueChange`). Кодовые слова —
 * обычные слова и числа («один», «девять», «печь», «one», «nine»), поэтому при обычном поиске сервера префикс,
 * совпавший с кодовым словом, открывал посреди набора диалог «Включить Паранойю (Kill Switch)?» — запрос на
 * изменение защиты из обычного поиска, чего канон не допускает.
 *
 * Правило: фраза распознаётся только по **явной отправке** (`submitted = true`: IME Search / Enter). Набор текста
 * продолжает просто фильтровать список. Распознавание по-прежнему только открывает тот же диалог подтверждения —
 * само ничего не включает (`MainViewModel.onLoreInput`).
 */
object LoreInputPolicy {

    /** Распознать ввод: только явная отправка, и только если это кодовое слово или фраза из канона. */
    fun shouldActivate(text: String, submitted: Boolean): Boolean =
        submitted && LorePhrases.isActivationPhrase(text)
}
