package ru.gidravpn.hydra.data.model

/**
 * «Код доступа Щ.И.Т.» — короткий детерминированный код профиля/устройства в формате досье (0.8.7, слой 3.3).
 *
 *      AccessCode.of("…") == "SHIELD-K7PQ-2MZX"
 *
 * Это **не** секрет и **не** ключ: код считается только от публичного идентификатора установки, который
 * клиент и так показывает в «Профиле» и отдаёт панелям (`x-hwid`, `HydraDevice.hwid` на Android,
 * `HydraDevice.hwid` на iOS, тот же UUID на ПК). Вызывать его с ключами, UUID серверов, токенами или паролями
 * нельзя — на вход подаётся только публичный идентификатор.
 *
 * Алфавит — 32 символа без неоднозначных `0/O` и `1/I`; одинаковый ввод даёт одинаковый код на Android, ПК и iOS.
 */
object AccessCode {
    /** 32 символа без `0`, `O`, `1`, `I`. */
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val GROUP = 4
    const val PREFIX = "SHIELD"

    /** Пустой идентификатор — код «без устройства»: стабильный, но явно не от реального ввода. */
    const val EMPTY_INPUT_CODE = "SHIELD-XXXX-XXXX"

    /** Первая группа — хэш с одной солью, вторая — с другой: обе равномерно распределены по алфавиту. */
    private const val SALT_A = "shield-access|a|"
    private const val SALT_B = "shield-access|b|"

    /** Стабильный хэш публичного идентификатора (FNV-1a, 32 бита, по кодовым единицам UTF-16 — как `MarvelTimeline.hash`). */
    fun hashOf(publicInstallId: String): Long = MarvelTimeline.hash(publicInstallId.trim())

    private fun group(h: Long): String {
        val chars = ALPHABET.toCharArray()
        var v = h.toULong() and 0xFFFFFFFFu
        return buildString(GROUP) {
            for (i in 0 until GROUP) {
                append(chars[(v % chars.size.toULong()).toInt()])
                v /= chars.size.toULong()
            }
        }
    }

    /** Код доступа: `SHIELD-XXXX-XXXX`. Пустой/пробельный ввод → [EMPTY_INPUT_CODE]. */
    fun of(publicInstallId: String): String {
        val s = publicInstallId.trim()
        if (s.isEmpty()) return EMPTY_INPUT_CODE
        val a = group(MarvelTimeline.hash(SALT_A + s))
        val b = group(MarvelTimeline.hash(SALT_B + s))
        return "$PREFIX-$a-$b"
    }

    /** То же, что [of], но для списка идентификаторов — удобно для тестов и досье. */
    fun ofAll(publicInstallIds: List<String>): List<String> = publicInstallIds.map(::of)
}
