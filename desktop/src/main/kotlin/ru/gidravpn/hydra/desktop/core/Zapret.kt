package ru.gidravpn.hydra.desktop.core

/**
 * Пакетные движки обхода DPI (0.8.6-b2): перехват на уровне пакетов через WinDivert. Не прокси и не движки
 * профиля «Обход DPI» ([ru.gidravpn.hydra.data.dpi.DpiEngine]): правят пакеты всех программ системы, пока их не
 * остановят. Оба лежат в пакете как готовые бинари (MIT), только Windows 10+ (x64, x86), только с правами
 * администратора.
 *
 * - [ZAPRET] — bol-van/zapret v72.13, `winws.exe`: профили `--filter-tcp/udp`, `--dpi-desync*`, `--new`.
 * - [ZAPRET2] — bol-van/zapret2 v1.0.8, `winws2.exe`: профили `--filter-*`, `--payload`, `--lua-desync`, `--new`.
 */
enum class ZapretEngine(val id: String, val title: String, val exe: String, val dir: String) {
    ZAPRET("zapret", "zapret", "winws", "zapret"),
    ZAPRET2("zapret2", "zapret2", "winws2", "zapret2");

    companion object {
        /** Значение из настроек; отсутствующее и неизвестное — [ZAPRET2] (в 0.8.6-b была только вкладка zapret2). */
        fun of(id: String?): ZapretEngine = entries.firstOrNull { it.id == id?.trim()?.lowercase() } ?: ZAPRET2
    }
}

/**
 * Что открыто в списке «Движок» вкладки «Обход DPI» (0.8.6-b2): прокси-движок профиля «Обход DPI» (ByeDPI / SpoofDPI —
 * тогда показывается `routes.dpi`) либо пакетный движок (zapret / zapret2 — своя копия настроек).
 */
sealed interface DpiEngineChoice {
    data class Proxy(val engine: ru.gidravpn.hydra.data.dpi.DpiEngine) : DpiEngineChoice
    data class Packet(val engine: ZapretEngine) : DpiEngineChoice
}

/** Выбор движка по сохранённому значению `dpiEngine` и движку профиля `routes.dpi.engine` ([DesktopSettings.dpiEngine]). */
fun dpiEngineChoice(dpiEngine: String, proxy: ru.gidravpn.hydra.data.dpi.DpiEngine): DpiEngineChoice {
    val id = dpiEngine.trim().lowercase()
    return if (id == ZapretEngine.ZAPRET.id || id == ZapretEngine.ZAPRET2.id) DpiEngineChoice.Packet(ZapretEngine.of(id)) else DpiEngineChoice.Proxy(proxy)
}

/** Названия пресетов пакетных движков (общие для zapret и zapret2): имя в [Zapret2Preset] → заголовок. */
val packetPresets: List<Pair<String, String>> = Zapret2Preset.entries.map { it.name to it.title }

/**
 * Готовые стратегии zapret (v72.13). Те же четыре названия, что у [Zapret2Preset], поэтому настройка пресета
 * ([Zapret2Settings.preset]) общая для обоих движков и хранится по имени.
 */
enum class Zapret1Preset(val title: String, val note: String, val strategy: String) {
    /** `NFQWS_OPT` из config.default апстрима. */
    DEFAULT(
        "Стандартный",
        "Как штатный zapret: фейк с испорченной контрольной суммой и разрез для HTTP и TLS, фейк для QUIC.",
        "--filter-tcp=80 --dpi-desync=fake,multisplit --dpi-desync-split-pos=method+2 --dpi-desync-fooling=md5sig " +
            "--new --filter-tcp=443 --dpi-desync=fake,multidisorder --dpi-desync-split-pos=1,midsld --dpi-desync-fooling=badseq,md5sig " +
            "--new --filter-udp=443 --dpi-desync=fake --dpi-desync-repeats=6",
    ),
    /** Тот же фейк, но разрез обычный: куски уходят по порядку. */
    FAKE_SPLIT(
        "Фейк и разрез",
        "Тот же фейк, но разрез обычный: куски уходят по порядку, без сдвига номера серии.",
        "--filter-tcp=80 --dpi-desync=fake,multisplit --dpi-desync-split-pos=method+2,midsld --dpi-desync-fooling=md5sig " +
            "--new --filter-tcp=443 --dpi-desync=fake,multisplit --dpi-desync-split-pos=2,midsld --dpi-desync-fooling=md5sig " +
            "--new --filter-udp=443 --dpi-desync=fake --dpi-desync-repeats=1",
    ),
    /** Без фейков: только разрезы; QUIC не затрагивается. */
    SPLIT(
        "Только разрез",
        "Без фейков: запрос режется на куски, которые уходят по порядку. QUIC не затрагивается.",
        "--filter-tcp=80 --dpi-desync=multisplit --dpi-desync-split-pos=method+2,midsld " +
            "--new --filter-tcp=443 --dpi-desync=multisplit --dpi-desync-split-pos=2,midsld",
    ),
    CUSTOM("Своя стратегия", "Строка профилей winws целиком: --filter-*, --dpi-desync* и --new между профилями.", "");

    companion object {
        fun of(name: String?): Zapret1Preset = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** Стратегия пакетного движка из общих настроек: пресет по имени либо своя строка. */
internal fun packetStrategy(engine: ZapretEngine, s: Zapret2Settings): String = when (engine) {
    ZapretEngine.ZAPRET2 -> s.strategy
    ZapretEngine.ZAPRET -> Zapret1Preset.of(s.preset.name).let { if (it == Zapret1Preset.CUSTOM) s.custom else it.strategy }
}

/**
 * Кандидаты мастера подбора для пакетных движок: как blockcheck / blockcheck2, по очереди запускается каждая
 * стратегия и сайты проверяются напрямую (без прокси — движок правит пакеты самой проверки).
 */
object PacketWizard {
    data class Candidate(val title: String, val strategy: String)

    /** Уровень «быстро» — первые столько кандидатов. */
    const val QUICK = 3

    private const val HTTP_FAKE = "--filter-tcp=80 --dpi-desync=fake,multisplit --dpi-desync-split-pos=method+2,midsld --dpi-desync-fooling=md5sig"
    private const val HTTP_SPLIT = "--filter-tcp=80 --dpi-desync=multisplit --dpi-desync-split-pos=method+2,midsld"
    private const val QUIC_FAKE = "--filter-udp=443 --dpi-desync=fake --dpi-desync-repeats=6"

    private const val Z2_HTTP_FAKE = "--filter-tcp=80 --filter-l7=http --payload=http_req --lua-desync=fake:blob=fake_default_http:tcp_md5 --lua-desync=multisplit:pos=method+2,midsld"
    private const val Z2_HTTP_SPLIT = "--filter-tcp=80 --filter-l7=http --payload=http_req --lua-desync=multisplit:pos=method+2,midsld"
    private const val Z2_QUIC = "--filter-udp=443 --filter-l7=quic --payload=quic_initial --lua-desync=fake:blob=fake_default_quic:repeats=6"

    /** Профили через `--new`; пустые (например, QUIC в «только разрез») пропускаются. */
    private fun join(vararg profiles: String) = profiles.filter { it.isNotEmpty() }.joinToString(" --new ")
    private fun z1(tls: String, http: String = HTTP_FAKE, quic: String = QUIC_FAKE) = join(tls, http, quic)
    private fun z2(tls: String, http: String = Z2_HTTP_FAKE, quic: String = Z2_QUIC) = join(tls, http, quic)

    fun candidates(engine: ZapretEngine): List<Candidate> = when (engine) {
        ZapretEngine.ZAPRET -> listOf(
            Candidate("Фейк и беспорядок (стандарт)", z1("--filter-tcp=443 --dpi-desync=fake,multidisorder --dpi-desync-split-pos=1,midsld --dpi-desync-fooling=badseq,md5sig")),
            Candidate("Фейк и разрез по порядку", z1("--filter-tcp=443 --dpi-desync=fake,multisplit --dpi-desync-split-pos=2,midsld --dpi-desync-fooling=md5sig")),
            Candidate("Только разрез", z1("--filter-tcp=443 --dpi-desync=multisplit --dpi-desync-split-pos=2,midsld", HTTP_SPLIT, "")),
            Candidate("Только беспорядок", z1("--filter-tcp=443 --dpi-desync=multidisorder --dpi-desync-split-pos=1,midsld", HTTP_SPLIT, "")),
            Candidate("Фейк и разрез по 2 байта", z1("--filter-tcp=443 --dpi-desync=fake,split2 --dpi-desync-fooling=md5sig")),
            Candidate("Фейк и беспорядок по 2 байта", z1("--filter-tcp=443 --dpi-desync=fake,disorder2 --dpi-desync-fooling=md5sig")),
            Candidate("Фейк, разрез и сдвиг номера", z1("--filter-tcp=443 --dpi-desync=fake,multisplit --dpi-desync-split-pos=1,midsld --dpi-desync-split-seqovl=2 --dpi-desync-fooling=md5sig")),
            Candidate("Фейк без обмана контрольной суммы", z1("--filter-tcp=443 --dpi-desync=fake,multidisorder --dpi-desync-split-pos=1,midsld")),
        )
        ZapretEngine.ZAPRET2 -> listOf(
            Candidate("Фейк и беспорядок (стандарт)", z2("--filter-tcp=443 --filter-l7=tls --payload=tls_client_hello --lua-desync=fake:blob=fake_default_tls:tcp_md5:tcp_seq=-10000 --lua-desync=multidisorder:pos=1,midsld")),
            Candidate("Фейк и разрез по порядку", z2("--filter-tcp=443 --filter-l7=tls --payload=tls_client_hello --lua-desync=fake:blob=fake_default_tls:tcp_md5:repeats=1 --lua-desync=multisplit:pos=2,midsld")),
            Candidate("Только разрез", z2("--filter-tcp=443 --filter-l7=tls --payload=tls_client_hello --lua-desync=multisplit:pos=2,midsld", Z2_HTTP_SPLIT, "")),
            Candidate("Только беспорядок", z2("--filter-tcp=443 --filter-l7=tls --payload=tls_client_hello --lua-desync=multidisorder:pos=1,midsld", Z2_HTTP_SPLIT, "")),
            Candidate("Двойной фейк", z2("--filter-tcp=443 --filter-l7=tls --payload=tls_client_hello --lua-desync=fake:blob=fake_default_tls:tcp_md5:repeats=2 --lua-desync=multisplit:pos=1,midsld")),
            Candidate("Фейк без обмана контрольной суммы", z2("--filter-tcp=443 --filter-l7=tls --payload=tls_client_hello --lua-desync=fake:blob=fake_default_tls --lua-desync=multidisorder:pos=1,midsld")),
        )
    }

    /** Кандидаты по уровню скана: «быстро» — первые [QUICK], иначе все. */
    fun candidates(engine: ZapretEngine, quick: Boolean): List<Candidate> = candidates(engine).let { if (quick) it.take(QUICK) else it }
}
