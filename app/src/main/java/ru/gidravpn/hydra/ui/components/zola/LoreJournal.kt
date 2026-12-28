package ru.gidravpn.hydra.ui.components.zola

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import ru.gidravpn.hydra.data.model.DnsProvider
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
 * Временный уровень допуска до слияния с `claude/0-8-7-lore`: формула живёт только здесь.
 *
 * TODO(merge): replace with ShieldClearance (claude/0-8-7-lore) — удалить эту функцию и её тест,
 * уровень брать из `ShieldClearance` (общая Kotlin-логика в `:shared`).
 *
 * Уровень отражает **реально включённые** настройки защиты и monotone: больше защиты — уровень не ниже.
 * База 1 («КУРЬЕР»). Kill Switch, системный Always-on VPN, блокировка IPv6 и AdGuard DNS дают по +1;
 * «Паранойя» (строгий Kill Switch, в нём Kill Switch уже включён) — +2: всё включено = 7, «Совет Щ.И.Т.».
 * `hydra` (Hail Hydra) — всегда 7: в каноне «Радара» это режим «контроль потерян», а не привилегия.
 */
// TODO(merge): replace with ShieldClearance (claude/0-8-7-lore)
fun provisionalClearance(
    killSwitch: Boolean,
    paranoia: Boolean,
    adguardDns: Boolean,
    ipv6Blocked: Boolean,
    alwaysOn: Boolean,
    hydra: Boolean,
): Int {
    if (hydra) return LORE_MAX_CLEARANCE
    var level = 1
    if (killSwitch) level++
    if (alwaysOn) level++
    if (ipv6Blocked) level++
    if (adguardDns) level++
    if (paranoia) level += 2
    return level.coerceIn(1, LORE_MAX_CLEARANCE)
}

const val LORE_MAX_CLEARANCE = 7

/** Семь уровней допуска Щ.И.Т. — те же названия, что в «Радаре» (`HudOverlay.tsx` → CLEARANCE_LABELS). */
val LORE_CLEARANCE_LABELS: List<String> = listOf(
    "КУРЬЕР",
    "АГЕНТ",
    "ОПЕРАТИВНИК",
    "АНАЛИТИК",
    "РУКОВОДИТЕЛЬ СТАНЦИИ",
    "ДИРЕКТОРАТ",
    "СОВЕТ Щ.И.Т. // УРОВЕНЬ 7",
)

/** Собрать состояние бейджа из реальных настроек. */
fun loreBadgeState(
    killSwitch: Boolean,
    paranoia: Boolean,
    dnsProvider: DnsProvider,
    ipv6Mode: Ipv6Mode,
    alwaysOn: Boolean,
    hydra: Boolean,
): LoreBadgeState {
    val level = provisionalClearance(
        killSwitch = killSwitch,
        paranoia = paranoia,
        adguardDns = dnsProvider == DnsProvider.ADGUARD,
        ipv6Blocked = ipv6Mode == Ipv6Mode.BLOCK,
        alwaysOn = alwaysOn,
        hydra = hydra,
    )
    return LoreBadgeState(
        level = level,
        label = LORE_CLEARANCE_LABELS[level - 1],
        controlLost = hydra,
    )
}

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
