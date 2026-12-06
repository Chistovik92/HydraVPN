package ru.gidravpn.hydra.desktop.core

import org.json.JSONObject

/**
 * zapret2 (0.8.6) — обход DPI на уровне пакетов через `winws2` (bol-van/zapret2 v1.0.8, MIT). Только Windows,
 * только с правами администратора, отдельная вкладка. Это не третий движок профиля «Обход DPI»
 * ([ru.gidravpn.hydra.data.dpi.DpiEngine]): перехват идёт до всяких прокси и не занимает локальный порт.
 *
 * В стратегии — только профили winws2 (`--filter-*`, `--payload`, `--lua-desync`, `--new`); перехват (`--wf-*`) Hydra
 * строит сама из портов профилей — так же работает blockcheck2.
 */
enum class Zapret2Preset(val title: String, val note: String, val strategy: String) {
    /** `NFQWS2_OPT` из config.default апстрима без списков доменов (там MODE_FILTER=none заменяет их пустой строкой). */
    DEFAULT(
        "Стандартный",
        "Как штатный zapret2: фейк с испорченной контрольной суммой и разрез для HTTP и TLS, фейк для QUIC.",
        "--filter-tcp=80 --filter-l7=http --payload=http_req --lua-desync=fake:blob=fake_default_http:tcp_md5 --lua-desync=multisplit:pos=method+2 " +
            "--new --filter-tcp=443 --filter-l7=tls --payload=tls_client_hello " +
            "--lua-desync=fake:blob=fake_default_tls:tcp_md5:tcp_seq=-10000 --lua-desync=multidisorder:pos=1,midsld " +
            "--new --filter-udp=443 --filter-l7=quic --payload=quic_initial --lua-desync=fake:blob=fake_default_quic:repeats=6",
    ),
    /** 50-fake-multi.sh из blockcheck2 с её же значениями по умолчанию (FAKE_REPEATS=1, fooling tcp_md5, разрез «2»). */
    FAKE_SPLIT(
        "Фейк и разрез",
        "Тот же фейк, но разрез обычный: куски уходят по порядку, без сдвига номера серии.",
        "--filter-tcp=80 --filter-l7=http --payload=http_req --lua-desync=fake:blob=fake_default_http:tcp_md5:repeats=1 " +
            "--lua-desync=multisplit:pos=method+2,midsld " +
            "--new --filter-tcp=443 --filter-l7=tls --payload=tls_client_hello " +
            "--lua-desync=fake:blob=fake_default_tls:tcp_md5:repeats=1 --lua-desync=multisplit:pos=2,midsld " +
            "--new --filter-udp=443 --filter-l7=quic --payload=quic_initial --lua-desync=fake:blob=fake_default_quic:repeats=1",
    ),
    /** Разрезы из 20-multi.sh blockcheck2; QUIC не режется и не затрагивается. */
    SPLIT(
        "Только разрез",
        "Без фейков: запрос режется на куски, которые уходят по порядку. QUIC не затрагивается.",
        "--filter-tcp=80 --filter-l7=http --payload=http_req --lua-desync=multisplit:pos=method+2,midsld " +
            "--new --filter-tcp=443 --filter-l7=tls --payload=tls_client_hello --lua-desync=multisplit:pos=2,midsld",
    ),
    CUSTOM("Своя стратегия", "Строка профилей winws2 целиком: --filter-*, --payload, --lua-desync и --new между профилями.", "");

    companion object {
        fun of(name: String?): Zapret2Preset = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

data class Zapret2Settings(
    val preset: Zapret2Preset = Zapret2Preset.DEFAULT,
    /** Строка профилей для [Zapret2Preset.CUSTOM]; для пресетов игнорируется. */
    val custom: String = "",
    /** `--debug=1` в консоль: подробный лог winws2 (журнал Hydra). */
    val debug: Boolean = false,
) {
    /** Строка профилей, которая уйдёт в winws2. */
    val strategy: String get() = if (preset == Zapret2Preset.CUSTOM) custom else preset.strategy

    fun toJson(): JSONObject = JSONObject().put("preset", preset.name).put("custom", custom).put("debug", debug)

    companion object {
        const val MAX_CUSTOM_LENGTH = 4096

        fun fromJson(o: JSONObject?): Zapret2Settings {
            if (o == null) return Zapret2Settings()
            return Zapret2Settings(
                preset = Zapret2Preset.of(o.optString("preset", "")),
                custom = o.optString("custom", "").take(MAX_CUSTOM_LENGTH),
                debug = o.optBoolean("debug", false),
            )
        }
    }
}

/**
 * Командная строка winws2. Строка стратегии — это аргументы процесса, а не shell: пробелы внутри значений,
 * кавычки, `@`-файлы и все прочие опции winws2 (`--lua-init`, `--writable`, `--daemon`, `--wf-*`…) запрещены.
 */
object Zapret2Args {
    private val TOKEN = Regex(
        "--new|--(?:filter-tcp|filter-udp|filter-l7|payload|out-range|lua-desync)=[A-Za-z0-9_.,+~:/<=-]+",
    )
    private val PORTS = Regex("\\d{1,5}(?:-\\d{1,5})?(?:,\\d{1,5}(?:-\\d{1,5})?)*")
    private const val MAX_TOKENS = 400
    private const val LUA_INIT = "--lua-init=@lua/"

    /** Строка, которой winws2 подтверждает, что WinDivert открыт и пакеты перехватываются (DLOG_CONDUP в nfqws.c). */
    const val READY = "windivert initialized. capture is started."

    class Built(val args: List<String>, val error: String?)

    /** [Built.error] — почему стратегию нельзя запустить; null — в [Built.args] готовая командная строка (без exe). */
    fun build(settings: Zapret2Settings): Built {
        val tokens = tokens(settings.strategy)
            ?: return Built(
                emptyList(),
                "Стратегию не понять: допустимы только --new, --filter-tcp, --filter-udp, --filter-l7, --payload, " +
                    "--out-range, --lua-desync и значения без пробелов, кавычек и @.",
            )
        val tcp = linkedSetOf<String>()
        val udp = linkedSetOf<String>()
        for (t in tokens) {
            val portList = when {
                t.startsWith("--filter-tcp=") -> tcp
                t.startsWith("--filter-udp=") -> udp
                else -> continue
            }
            val v = t.substringAfter('=')
            // `*` и `~` (все порты / все, кроме перечисленных) winws2 тоже принимает, но перехват «всех портов»
            // из строки стратегии не выводится — порты задаются явно.
            if (!PORTS.matches(v) || v.split(',').any { badPort(it) }) {
                return Built(emptyList(), "Порт в «$t» задан неявно: нужны номера или диапазоны через дефис, без * и ~.")
            }
            portList += v.split(',')
        }
        if (tcp.isEmpty() && udp.isEmpty()) return Built(emptyList(), "В стратегии не задан ни один порт --filter-tcp / --filter-udp.")
        val args = mutableListOf<String>()
        if (tcp.isNotEmpty()) args += "--wf-tcp-out=" + tcp.joinToString(",")
        if (udp.isNotEmpty()) args += "--wf-udp-out=" + udp.joinToString(",")
        // Своя стратегия может считать пакеты (out-range, n=), а без пустых ACK счётчики недостоверны — как в blockcheck2.
        if (settings.preset == Zapret2Preset.CUSTOM) args += "--wf-tcp-empty=1"
        args += listOf("${LUA_INIT}zapret-lib.lua", "${LUA_INIT}zapret-antidpi.lua")
        if (settings.debug) args += "--debug=1"
        args += tokens
        return Built(args, null)
    }

    private fun badPort(item: String): Boolean {
        val bounds = item.split('-')
        if (bounds.size > 2) return true
        val from = bounds[0].toIntOrNull() ?: return true
        val to = (bounds.getOrNull(1) ?: bounds[0]).toIntOrNull() ?: return true
        return from !in 1..65535 || to !in 1..65535 || from > to
    }

    private fun tokens(strategy: String): List<String>? {
        if (strategy.isBlank() || strategy.length > Zapret2Settings.MAX_CUSTOM_LENGTH) return null
        val out = strategy.trim().split(Regex("\\s+"))
        if (out.size > MAX_TOKENS || out.any { !TOKEN.matches(it) }) return null
        return out
    }
}
