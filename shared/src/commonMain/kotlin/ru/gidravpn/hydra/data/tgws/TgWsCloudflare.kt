package ru.gidravpn.hydra.data.tgws

/**
 * Выход «Telegram через WebSocket», когда прямые адреса ЦОД заблокированы по IP (0.8.5, владелец 05.12.2026: все
 * `kws*.web.telegram.org` и подсети Telegram не отвечают даже через ByeDPI). Идея и параметры — Flowseal/tg-ws-proxy.
 *
 * - **CfProxy**: свой домен на Cloudflare, где `kws<N>.<домен>` — A-запись на адрес ЦОДа N, SSL для этих имён — Flexible.
 *   Cloudflare принимает WebSocket у себя и отдаёт его ЦОДу по HTTP — тот же `/apiws`, меняется только адрес и SNI.
 * - **Worker**: свой Cloudflare Worker (код — в документации Hydra), «труба» до ЦОДа: `/apiws?dst=<адрес ЦОДа>&dc=<N>`.
 *
 * MTProto зашифрован end-to-end, поэтому Cloudflare и Worker видят только шифротекст. Оба режима выключены, пока не заданы
 * (домен CfProxy может прийти из сборки — [DEFAULT_CF_PROXY_DOMAIN]). Если ничего не задано — прокси работает напрямую.
 */
data class TgWsCloudflare(
    val cfProxyDomain: String = "",
    val workerDomains: List<String> = emptyList(),
) {
    val isConfigured get() = cfProxyDomain.isNotBlank() || workerDomains.isNotEmpty()

    companion object {
        /**
         * Домен CfProxy по умолчанию — приходит из сборки ([TgWsBuild], свойство `hydraTgWsCfDomain` / `HYDRA_TGWS_CF_DOMAIN`),
         * в репозитории его нет. Пусто — режим выключен, пока пользователь не впишет домен в настройках.
         */
        val DEFAULT_CF_PROXY_DOMAIN: String get() = TgWsBuild.CF_PROXY_DOMAIN

        /** Максимум доменов Worker в одной попытке. */
        private const val MAX_WORKERS = 4

        /** Чистая запись домена: без схемы, пути и пробелов, в нижнем регистре; null — если это не домен. */
        fun normalize(raw: String): String? {
            var d = raw.trim().lowercase()
            listOf("https://", "http://", "*.", ".").forEach { if (d.startsWith(it)) d = d.drop(it.length) }
            d = d.substringBefore('/').trimEnd('.')
            if (d.isEmpty() || d.length > 253) return null
            if (!d.contains('.') || d.startsWith('-') || d.endsWith('-')) return null
            val ok = d.all { it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '.' }
            return if (ok) d else null
        }

        /** Несколько доменов через запятую, пробел или перевод строки. */
        fun parseWorkers(raw: String): List<String> =
            raw.split(',', ' ', '\n', ';').mapNotNull(::normalize).distinct().take(MAX_WORKERS)

        /** Имя на домене CfProxy: у ЦОДа 203 — своя запись `kws203`. */
        fun cfHost(dc: Int, domain: String): String = "kws$dc.$domain"

        /** Путь на Worker: адрес ЦОДа и его номер. */
        fun workerPath(dcIp: String, dc: Int): String = "/apiws?dst=$dcIp&dc=$dc"
    }
}
