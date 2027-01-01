package ru.gidravpn.hydra.data.model

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

/**
 * Уровень допуска Щ.И.Т. — бейдж `SHIELD CLEARANCE LEVEL N` в статус-баре Zola (0.8.7, слой 3.3).
 *
 * Семь уровней — ровно как в «Радаре» (`HudOverlay.tsx`, `CLEARANCE_LABELS`), чтобы пользователь, пришедший из бота,
 * узнавал те же слова. Уровень — **не** показатель платности или прав: он только отражает, какие настройки защиты
 * реально включены, и считается по опубликованной формуле:
 *
 *      level = 1 + число включённых факторов упрочения, но не больше 6;
 *      hydra = true → 7 и `controlLost = true` («КОНТРОЛЬ ПОТЕРЯН», как в «Радаре»).
 *
 * Функция чистая: «никогда не понижается молча» — забота UI, которое решает, когда её звать.
 */
object ShieldClearance {
    /** Метки уровней 1..7 — по порядку, как в «Радаре». */
    val LABELS: List<String> = listOf(
        tr("sd226a9414b"),
        tr("sb661ebccd0"),
        tr("s0ee8c7fe34"),
        tr("s115f407233"),
        tr("sa2a49e02ea"),
        tr("sd9cac3ab80"),
        tr("sf9a8f2553c"),
    )

    const val MAX_LEVEL = 7
    const val MAX_HARDENED = 6

    /** Формула уровня: чистая, детерминированная, монотонная. */
    fun levelOf(f: ClearanceFactors): Int =
        if (f.hydra) MAX_LEVEL else (1 + f.enabledCount()).coerceAtMost(MAX_HARDENED)

    /** В Hail Hydra уровень 7 присваивается поверх формулы — контроль «потерян» (как в «Радаре»). */
    fun controlLost(f: ClearanceFactors): Boolean = f.hydra

    /** Бейдж статус-бара: `SHIELD CLEARANCE LEVEL 3`. */
    fun badge(level: Int): String = "SHIELD CLEARANCE LEVEL ${level.coerceIn(1, MAX_LEVEL)}"

    /** Метка уровня: `АНАЛИТИК`. Вне 1..7 — ближайшая. */
    fun label(level: Int): String = LABELS[(level - 1).coerceIn(0, LABELS.size - 1)]

    /** Всплывающая подпись бейджа: `Щ.И.Т. // уровень допуска 3: АНАЛИТИК`. */
    fun title(level: Int): String = t("s770b45b970", "Щ.И.Т. // уровень допуска {0}: {1}", level.coerceIn(1, MAX_LEVEL), label(level))

    /** Пометка режима Hail Hydra — та же, что в `HYDRA_STATUS_LINES` «Радара». */
    val CONTROL_LOST = tr("sb9e2d3f27b")

    /** `Щ.И.Т. // уровень допуска 7: СОВЕТ Щ.И.Т. // УРОВЕНЬ 7 :: КОНТРОЛЬ ПОТЕРЯН` — если контроль потерян. */
    fun titleWithControl(f: ClearanceFactors): String {
        val base = title(levelOf(f))
        return if (controlLost(f)) "$base :: $CONTROL_LOST" else base
    }

    /** Строка для `/clearance`: какие реальные факторы включены. Пусто — «базовая защита». */
    fun factorsLine(f: ClearanceFactors): String {
        val on = f.enabledNames()
        return if (on.isEmpty()) tr("s36c9c496a0") else on.joinToString(" · ")
    }
}

/**
 * Реальные настройки защиты — по одному булеву на каждую. Имена совпадают с полями хранилищ платформ:
 *
 *  - [killSwitch]   — `VpnSettingsRepository.killSwitch` (Android), `AppSettings.killSwitch` (iOS), `DesktopSettings.killSwitch`;
 *  - [dnsLocked]    — DNS не системный: `DnsProvider != SYSTEM` (Android/iOS `RoutingSettings`), `RoutingSettings.dns != "system"` (ПК);
 *  - [ipv6Blocked]  — `Ipv6Mode.BLOCK` (Android/iOS), `!RoutingSettings.ipv6` (ПК);
 *  - [strictGuard]  — системный Always-on VPN + «Блокировать соединения без VPN» (`VpnState.alwaysOn`, Android),
 *                     `AppSettings.onDemand` (iOS); на ПК такого нет — передавать `false`;
 *  - [tlsFragment]  — `TlsFragmentMode != OFF` (все платформы), дополнительное упрочнение;
 *  - [hydra]        — режим Hail Hydra (явное действие пользователя; даёт уровень 7 и «контроль потерян»).
 *
 * Настройки «Паранойя» в коде пока нет — это будущее состояние Hail Hydra, поэтому отдельного поля тут нет.
 * Если фактора на платформе нет — передать `false`.
 */
data class ClearanceFactors(
    val killSwitch: Boolean = false,
    val dnsLocked: Boolean = false,
    val ipv6Blocked: Boolean = false,
    val strictGuard: Boolean = false,
    val tlsFragment: Boolean = false,
    val hydra: Boolean = false,
) {
    /** Число включённых факторов упрочения (без `hydra`). */
    fun enabledCount(): Int =
        (if (killSwitch) 1 else 0) + (if (dnsLocked) 1 else 0) + (if (ipv6Blocked) 1 else 0) +
            (if (strictGuard) 1 else 0) + (if (tlsFragment) 1 else 0)

    /** Названия включённых факторов — реальные настройки, без «hydra». */
    fun enabledNames(): List<String> = buildList {
        if (killSwitch) add("Kill Switch")
        if (dnsLocked) add(tr("s6d4f79d301"))
        if (ipv6Blocked) add(tr("s6c599b7810"))
        if (strictGuard) add(tr("s8c9c394138"))
        if (tlsFragment) add(tr("s5fa25224e7"))
    }

    /** Сборка из реальных типов настроек Android/shared без ручных сравнений с enum. */
    companion object {
        fun of(
            killSwitch: Boolean,
            dnsProvider: DnsProvider,
            ipv6Mode: Ipv6Mode,
            strictGuard: Boolean,
            tlsFragment: TlsFragmentMode,
            hydra: Boolean = false,
        ): ClearanceFactors = ClearanceFactors(
            killSwitch = killSwitch,
            dnsLocked = dnsProvider != DnsProvider.SYSTEM,
            ipv6Blocked = ipv6Mode == Ipv6Mode.BLOCK,
            strictGuard = strictGuard,
            tlsFragment = tlsFragment != TlsFragmentMode.OFF,
            hydra = hydra,
        )
    }
}
