package ru.gidravpn.hydra.data.dpi

/**
 * Настройки обхода DPI (0.7.12). Движок ([engine], 0.8.6) — ByeDPI (`ciadpi`) или SpoofDPI: локальный SOCKS5, который режет, подделывает и
 * переставляет первые пакеты соединения так, что DPI провайдера не узнаёт запрещённый хост (SNI).
 *
 *  - [strategy] — строка аргументов движка (см. [DpiStrategies]);
 *  - [directViaDpi] — трафик «напрямую» (правила «мимо VPN», страны «напрямую») идёт через обход DPI;
 *  - [proxyViaDpi] — соединение с самим VPN-сервером идёт через обход DPI (цепочка «обход DPI → VPN»; только TCP-протоколы).
 */
data class DpiSettings(
    val enabled: Boolean = false,
    val strategy: String = DpiStrategies.DEFAULT,
    val port: Int = DEFAULT_PORT,
    val directViaDpi: Boolean = true,
    val proxyViaDpi: Boolean = false,
    /** SNI для «фейковых» пакетов — подставляется вместо `{sni}` в стратегии (0.7.15). */
    val fakeSni: String = DpiStrategies.FAKE_SNI,
    /** Движок обхода (0.8.6). В состоянии до 0.8.6 поля нет — ByeDPI. */
    val engine: DpiEngine = DpiEngine.BYEDPI,
    val probe: DpiProbeSettings = DpiProbeSettings(),
) {
    companion object {
        /** Порт локального SOCKS5 ByeDPI (OpenFlux — 10810, olcRTC — 10808, Xray — 10809). */
        const val DEFAULT_PORT = 10880

        /**
         * Порт пробы стратегий (мастер подбора). Не должен совпадать с [ru.gidravpn.hydra.data.routing.RoutePlan.TGWS_PORT] (10881):
         * иначе проба и прокси «Telegram по WebSocket» спорят за один порт (0.8.5).
         */
        const val PROBE_PORT = 10883
    }
}

object DpiArgs {

    /** Ключи, которые ломают подпроцесс (справка/версия — выход сразу; демон — отвязка от нас) или задаются нами. */
    private val BANNED = setOf("-h", "--help", "-v", "--version", "-D", "--daemon", "-w", "--pidfile", "-P")
    private val OWN = setOf("-i", "--ip", "-p", "--port")

    /** Разбор строки как в командной оболочке: пробелы разделяют, кавычки группируют. */
    fun shellSplit(s: CharSequence): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quote = 0.toChar()
        var has = false
        for (c in s) {
            when {
                quote != 0.toChar() -> if (c == quote) quote = 0.toChar() else cur.append(c)
                c == '"' || c == '\'' -> { quote = c; has = true }
                c.isWhitespace() -> if (has || cur.isNotEmpty()) { out += cur.toString(); cur.setLength(0); has = false }
                else -> cur.append(c)
            }
        }
        if (has || cur.isNotEmpty()) out += cur.toString()
        return out
    }

    /** Строка стратегии без служебного: `{sni}` подставлен, опасные и «наши» ключи убраны. */
    fun sanitize(strategy: String, sni: String = DpiStrategies.FAKE_SNI): List<String> {
        val toks = shellSplit(strategy.replace("{sni}", sni.trim().ifEmpty { DpiStrategies.FAKE_SNI })).dropWhile { !it.startsWith("-") }
        val out = mutableListOf<String>()
        var i = 0
        while (i < toks.size) {
            val t = toks[i]
            val key = t.substringBefore('=')
            when {
                key in BANNED -> if (key in setOf("-w", "--pidfile", "-P") && !t.contains('=')) i++
                key in OWN -> if (!t.contains('=')) i++
                // «слитные» формы -i127.0.0.1 / -p1080
                t.length > 2 && t[0] == '-' && t[1] != '-' && (t[1] == 'i' || t[1] == 'p') && t.drop(2).all { it.isDigit() || it == '.' || it == ':' } -> Unit
                else -> out += t
            }
            i++
        }
        return out
    }

    /** Полный список аргументов для движка [engine] (без имени программы). */
    fun build(strategy: String, port: Int = DpiSettings.DEFAULT_PORT, ip: String = "127.0.0.1", sni: String = DpiStrategies.FAKE_SNI, engine: DpiEngine = DpiEngine.BYEDPI): List<String> =
        when (engine) {
            DpiEngine.BYEDPI -> listOf("-i", ip, "-p", port.toString()) + sanitize(strategy.ifBlank { DpiStrategies.DEFAULT }, sni)
            DpiEngine.SPOOFDPI -> spoofBase(port, ip) + spoofSanitize(strategy.ifBlank { DpiStrategies.SPOOF_DEFAULT }, sni)
        }

    /**
     * «Просто прокси, без обхода» — для проверки «без обхода» в мастере подбора: у ByeDPI это запуск без стратегии,
     * у SpoofDPI разрез включён по умолчанию, поэтому он отключается явно.
     */
    fun bare(port: Int = DpiSettings.DEFAULT_PORT, ip: String = "127.0.0.1", engine: DpiEngine = DpiEngine.BYEDPI): List<String> = when (engine) {
        DpiEngine.BYEDPI -> listOf("-i", ip, "-p", port.toString())
        DpiEngine.SPOOFDPI -> spoofBase(port, ip) + listOf("--desync-tls-skip")
    }

    /** Строка нормальная, если после очистки осталось хоть что-то (движок без аргументов — просто прокси без обхода). */
    fun isUsable(strategy: String, engine: DpiEngine = DpiEngine.BYEDPI): Boolean = when (engine) {
        DpiEngine.BYEDPI -> sanitize(strategy).isNotEmpty()
        // В стратегии SpoofDPI обязателен разрез: без него остались бы только сброс QUIC и отключения, то есть не обход.
        DpiEngine.SPOOFDPI -> "--desync-tls-split-mode" in spoofSanitize(strategy)
    }

    // ---- SpoofDPI 1.7.0 ----

    /**
     * Флаги SpoofDPI, разрешённые в стратегии, → число значений. Поддельные пакеты SpoofDPI требуют raw-сокет (права
     * администратора/root), а на Windows в 1.7.0 не работают вовсе, поэтому Hydra их не использует: сюда входят только разрез
     * ClientHello, перестановка кусков, сброс QUIC и отключения (проверено запуском `spoofdpi serve` 1.7.0: с любым
     * `--desync-*fake*`, `--desync-quic-mode fake`, с повтором флага или с неизвестным флагом процесс падает при старте).
     */
    private val SPOOF_ALLOWED = mapOf(
        "--desync-tls-split-mode" to 1, "--desync-tls-disorder" to 0,
        "--desync-quic-mode" to 1, "--desync-quic-skip" to 0, "--desync-udp-skip" to 0,
    )

    /** socks5-режим без терминала и без чтения файлов конфигурации (`--clean`). */
    fun spoofBase(port: Int, ip: String = "127.0.0.1"): List<String> =
        listOf("--app-mode", "socks5", "--no-tui", "--clean", "--listen-addr", "$ip:$port")

    /** Значение `--desync-tls-split-mode`: только то, что задаётся флагом (`custom` требует файл конфигурации — заменяется на `chunk`). */
    fun spoofSplitMode(v: String): String {
        val m = v.lowercase()
        if (m in setOf("sni", "random", "chunk", "first-byte")) return m
        val n = m.removePrefix("chunk:").toIntOrNull()
        return if (m.startsWith("chunk:") && n != null && n in 1..255) "chunk:$n" else "chunk"
    }

    /**
     * Аргументы SpoofDPI без служебных и без того, что не работает без прав; `{sni}` подставлен; повтор флага — последний.
     * Флаг без значения оставляет умолчание самого SpoofDPI.
     */
    fun spoofSanitize(strategy: String, sni: String = DpiStrategies.FAKE_SNI): List<String> {
        val toks = shellSplit(strategy.replace("{sni}", sni.trim().ifEmpty { DpiStrategies.FAKE_SNI }))
        val kept = LinkedHashMap<String, String>()   // флаг → значение (для флага-переключателя: «true»/«false»)
        var i = 0
        while (i < toks.size) {
            val t = toks[i]
            val key = t.substringBefore('=').lowercase()
            val values = SPOOF_ALLOWED[key]
            if (values == null || !t.startsWith("-")) { i++; continue }
            val takesValue = values == 1 && !t.contains('=')
            val next = toks.getOrNull(i + 1)?.lowercase()
            val value = when {
                !takesValue -> if (t.contains('=')) t.substringAfter('=').lowercase() else "true"
                next != null && !next.startsWith("--") -> next
                else -> null
            }
            kept[key] = value ?: ""   // флаг без значения → значение по умолчанию самого SpoofDPI
            i += if (takesValue && value != null && next == value) 2 else 1
        }
        val out = mutableListOf<String>()
        kept.forEach { (k, v) ->
            val on = SPOOF_ALLOWED.getValue(k) == 0 && v !in setOf("false", "0")
            val value = when (k) {
                "--desync-tls-split-mode" -> spoofSplitMode(v)
                "--desync-quic-mode" -> "drop"
                else -> null
            }
            if (on) out += k
            if (value != null) out += listOf(k, value)
        }
        return out
    }
}
