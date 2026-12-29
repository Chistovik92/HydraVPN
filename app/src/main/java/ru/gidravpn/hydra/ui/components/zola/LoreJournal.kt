package ru.gidravpn.hydra.ui.components.zola

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import ru.gidravpn.hydra.data.model.DnsProvider
import ru.gidravpn.hydra.data.model.ClearanceFactors
import ru.gidravpn.hydra.data.model.ShieldClearance
import ru.gidravpn.hydra.data.model.TlsFragmentMode
import ru.gidravpn.hydra.data.model.Ipv6Mode

/**
 * Нижняя док-панель ZOLA-OS (0.8.7, план 3.2 + 3.3): бейдж допуска Щ.И.Т. и «Журнал наблюдений».
 *
 * Жёсткое правило канона (`docs/versions/0.8.7.md` → 3.3): лор живёт только в статус-баре, карточке узла,
 * ленте/консоли и доке и **никогда молча не меняет защиту**. Каждая строка журнала — реальное событие
 * (смена состояния соединения, реальный лог, синхронизация подписки, обновление geo-баз, проверка
 * обновлений). Никакой симулированной телеметрии и вымышленных процентов.
 *
 * Чистая логика без Compose/Android — покрыта юнит-тестами ([LoreJournalTest]).
 */

/** Что рисует бейдж допуска. Уровень и подпись вычисляются вне UI, док только показывает. */
data class LoreBadgeState(
    /** 1..7 — от «КУРЬЕР» до «СОВЕТ Щ.И.Т. // УРОВЕНЬ 7». */
    val level: Int,
    /** Кодовое название уровня (КУРЬЕР, АГЕНТ, …) — декорация, не переводится. */
    val label: String,
    /** Багровый вариант Г.И.Д.Р.А. («контроль потерян») — только отображение, ничего не включает. */
    val controlLost: Boolean,
)

/**
 * Уровень допуска считается общей формулой `ShieldClearance` (`:shared`, слой 3.3) из **реально включённых** настроек.
 *
 * Android передаёт четыре реальных фактора (Kill Switch, DNS не системный, IPv6 заблокирован, системный
 * Always-on); фрагментации TLS здесь нет → `false`. Без «Hail Hydra» максимум — 1 + число факторов.
 *
 * `hydra` (Hail Hydra) — всегда 7 с `controlLost`: в каноне «Радара» это режим «контроль потерян», а не привилегия.
 */
fun loreBadgeFactors(
    killSwitch: Boolean,
    dnsProvider: DnsProvider,
    ipv6Mode: Ipv6Mode,
    alwaysOn: Boolean,
    hydra: Boolean,
): ClearanceFactors = ClearanceFactors.of(
    killSwitch = killSwitch, dnsProvider = dnsProvider, ipv6Mode = ipv6Mode,
    strictGuard = alwaysOn, tlsFragment = TlsFragmentMode.OFF, hydra = hydra,
)

const val LORE_MAX_CLEARANCE = ShieldClearance.MAX_LEVEL

/** Семь уровней допуска Щ.И.Т. — та же таблица, что в `ShieldClearance` («Радар» → CLEARANCE_LABELS). */
val LORE_CLEARANCE_LABELS: List<String> = ShieldClearance.LABELS

/** Собрать состояние бейджа из реальных настроек. */
fun loreBadgeState(
    killSwitch: Boolean,
    dnsProvider: DnsProvider,
    ipv6Mode: Ipv6Mode,
    alwaysOn: Boolean,
    hydra: Boolean,
): LoreBadgeState {
    val factors = loreBadgeFactors(killSwitch, dnsProvider, ipv6Mode, alwaysOn, hydra)
    return LoreBadgeState(
        level = ShieldClearance.levelOf(factors),
        label = ShieldClearance.label(ShieldClearance.levelOf(factors)),
        controlLost = ShieldClearance.controlLost(factors),
    )
}

/**
 * `VpnState.alwaysOn` — `(isAlwaysOn, isLockdownEnabled)` — в фактор `strictGuard` канона: «системный Always-on VPN
 * **и** „Блокировать соединения без VPN"». Аудит Android 0.8.7: док передавал только первый элемент пары, и уровень
 * допуска завышался на единицу при включённом Always-on без блокировки. Уровень отражает только реальные настройки,
 * поэтому без блокировки (или пока значение неизвестно — `null`) строгой защиты нет.
 */
fun strictGuardOf(alwaysOn: Pair<Boolean, Boolean>?): Boolean = alwaysOn == (true to true)

/** Тег журнала — декорация канона («Радар» → Journal), содержимое строки всегда реальное. */
enum class LoreTag(val label: String) {
    SHIELD("[SHIELD]"),
    INSIGHT("[INSIGHT]"),
    TVA("[TVA]"),
    ZOLA("[ZOLA]"),
    QUADJET("[QUADJET]"),
    DOSSIER("[DOSSIER]"),
}

/** Одна запись журнала: уже собранная локализованная строка + тег. */
data class LoreEntry(val tag: LoreTag, val line: String)

/**
 * «Журнал наблюдений» — кольцевой буфер последних реальных событий.
 *
 * Потокобезопасен: [offer] зовётся из корутин на любом диспетчере, читается — из композиции.
 * Пока событий не было, журнал пуст и док показывает честную строку простоя («наблюдение без активации»),
 * а не поддельную вращающуюся ленту.
 */
class LoreJournal(private val capacity: Int = DEFAULT_CAPACITY) {
    private val _entries = MutableStateFlow<List<LoreEntry>>(emptyList())
    val entries: StateFlow<List<LoreEntry>> = _entries.asStateFlow()

    /** Последняя запись или null — её показывает бегущая строка дока. */
    val latest: LoreEntry? get() = _entries.value.lastOrNull()

    /** Добавить реальное событие. Пустые строки и повтор подряд той же строки не добавляются. */
    fun offer(tag: LoreTag, line: String) {
        val clean = line.trim()
        if (clean.isEmpty()) return
        _entries.update { current ->
            val last = current.lastOrNull()
            if (last != null && last.tag == tag && last.line == clean) current
            else (current + LoreEntry(tag, clean)).takeLast(capacity)
        }
    }

    fun clear() = _entries.update { emptyList() }

    companion object {
        const val DEFAULT_CAPACITY = 24
    }
}

/**
 * Какую строку показать в бегущей строке: последнюю реальную запись, а пока журнала нет — честный простой.
 * [idleLine] приходит из ресурсов (локализуется), поэтому функция чистая и тестируемая.
 */
fun loreTickerText(entries: List<LoreEntry>, idleLine: String): String {
    val last = entries.lastOrNull() ?: return idleLine
    return "${last.tag.label} ${last.line}"
}
