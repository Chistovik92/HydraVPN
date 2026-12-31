package ru.gidravpn.hydra.data.subscription

/**
 * Единая нормализация текста ссылки перед разбором (0.8.7). Все пути импорта — камера, QR из
 * картинки, «Поделиться»/deep-link, буфер обмена, поле ввода, аргумент командной строки ПК —
 * проходят через [normalize], поэтому одна и та же ссылка открывается одинаково везде.
 *
 * Что снимается: пробелы и переносы по краям, BOM (файл из Блокнота), обёртки `<…>`, `«…»`,
 * `"…"`, `'…` (мессенджеры и почтовые клиенты любят оборачивать ссылки). Схема
 * приводится к нижнему регистру — `HYDRA://CRYPT1/…` и `Vless://…` читаются как `hydra://` и
 * `vless://`. Регистр остальной части ссылки не трогается: base64url-полезная нагрузка
 * `crypt1` и токены подписок регистрозависимы.
 */
object LinkText {

    private val wrapping = listOf("<" to ">", "«" to "»", "\"" to "\"", "'" to "'")

    private val schemeChars = Regex("^[A-Za-z][A-Za-z0-9+.-]*$")

    /**
     * Схема до `://` в нижнем регистре; null — если `://` нет или до него не схема (пробел, `:` и т. п.):
     * например, в фразе «See HTTPS://a.com» слово See схемой не считается, текст не меняется.
     */
    fun schemeOf(text: String): String? = text.substringBefore("://", "").lowercase().takeIf { schemeChars.matches(it) }

    fun normalize(raw: String): String {
        var t = raw.trim().removePrefix("\uFEFF").trim()
        var again = true
        while (again) {
            again = false
            // BOM мог остаться внутри обёртки — `<\uFEFFhydra://…>`
            t = t.removePrefix("\uFEFF").trim()
            for ((open, close) in wrapping) {
                if (t.length >= 2 && t.startsWith(open) && t.endsWith(close)) {
                    t = t.substring(1, t.length - 1).trim()
                    again = true
                }
            }
        }
        val scheme = schemeOf(t) ?: return t
        if (scheme == t.substringBefore("://")) return t
        return scheme + t.substring(scheme.length)
    }

    /** true — после нормализации это ссылка нашей схемы `hydra://` (или `hydralite://` для Lite ПК). */
    fun isHydra(raw: String, scheme: String = HydraCryptLink.SCHEME): Boolean = schemeOf(normalize(raw)) == scheme

    /**
     * Аргумент командной строки / файл LinkHandoff → ссылка `hydra://…` (или `hydralite://…` для Lite ПК) или null.
     * ОС подставляет аргумент в кавычках (`"%1"` в реестре, `%u` в .desktop), shell может добавить пробелы —
     * поэтому аргумент сначала нормализуется. Раньше проверка была `startsWith("hydra://")` по сырому аргументу:
     * ссылка с кавычками молча отбрасывалась, запущенный экземпляр её не получал.
     */
    fun hydraFromArg(arg: String, scheme: String = HydraCryptLink.SCHEME): String? =
        normalize(arg).takeIf { schemeOf(it) == scheme }
}
