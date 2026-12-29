package ru.gidravpn.hydra.vpn.dns

/**
 * Файл списка для `--filter-file` dnsproxy (0.8.7). Поставляемый ассет — просто домены построчно
 * (`AdGuardDnsFilter.ASSET`, заголовок — строки `!`); движок матчера в dnsproxy построен на суффиксных
 * правилах AdGuard, поэтому каждый домен превращается в `||domain^`: блокируются и сам домен,
 * и все его поддомены — та же семантика, что у `domain_suffix` в rule_set sing-box.
 */
object DnsFilterFile {

    /** Строки, которые поймёт патч dnsproxy: буквы/цифры/дефисы и точки, без пустых меток. */
    private val DOMAIN = Regex("^(?=.{1,253}$)[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$")

    const val HEADER = "! Hydra VPN: AdGuard DNS Filter — сгенерировано для dnsproxy (--filter-file)"

    /** Результат генерации: [lines] — текст файла, [domains] — сколько правил попало, [skipped] — отброшено. */
    data class Generated(val text: String, val domains: Int, val skipped: Int)

    /**
     * Ассет → текст файла правил. Заголовки (`!`, `#`), пустые строки и всё, что не похожо на домен
     * (URL, маски, модификаторы), пропускаются и считаются в [Generated.skipped] — в файл попадают
     * только правила, которые матчер гарантированно понимает.
     */
    fun generate(assetText: String): Generated {
        val sb = StringBuilder(1 shl 20)
        sb.append(HEADER).append('\n')
        var kept = 0
        var skipped = 0
        val seen = HashSet<String>()
        for (raw in assetText.lineSequence()) {
            val line = raw.trim().lowercase()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("#")) continue
            if (!DOMAIN.matches(line)) { skipped++; continue }
            if (!seen.add(line)) continue
            sb.append("||").append(line).append("^\n")
            kept++
        }
        return Generated(sb.toString(), kept, skipped)
    }
}
