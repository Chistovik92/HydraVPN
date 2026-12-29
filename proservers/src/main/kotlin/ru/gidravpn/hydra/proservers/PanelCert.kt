package ru.gidravpn.hydra.proservers

/**
 * Сертификат панели на домен из анкеты (0.8.7, [ServiceForm.fqdn]) — общая часть для всех панелей: где лежат файлы, кто их
 * выпускает и продлевает, что перезапускается после продления. Движок один — acme.sh в режиме standalone на 80/tcp
 * ([XuiPanel.certIssueSteps], тот же, что для 3x-ui), кроме панелей, у которых есть собственный механизм: PasarGuard
 * (установщик ставит свой acme.sh с продлением и reload-командой), Remnawave (Caddy продлевает сам), Hiddify (панель
 * выпускает и продляет сама через `hiddify-panel-cli issue-certificates`).
 *
 * Правила владельца: ничего не открывается наружу без явного согласия (файрвол — только по галочке «открыть порты»);
 * неудачный шаг откатывается и оставляет панель работающей; закреплённые версии и хеши не меняются.
 */
object PanelCert {
    /** Домен анкеты или null: пустое поле — «без домена», поведение панелей не меняется. */
    fun domain(fqdn: String): String? = Fqdn.of(fqdn).ifBlank { null }

    /** Какая панель умеет сертификат на домен из Hydra (WDTT — нет: админ-панель защищена токеном и закреплённым отпечатком). */
    fun supports(kind: PanelKind): Boolean = kind != PanelKind.WDTT

    /** Файлы сертификата Hydra для панелей без собственного механизма — по каталогу на панель, чтобы не мешать 3x-ui. */
    fun dir(kind: PanelKind): String = "${XuiPanel.CERT_DIR.substringBeforeLast('/')}/${kind.name.lowercase().replace('_', '-')}"

    /**
     * Где лежит сертификат панели (первый существующий файл — для срока годности на карточке). Только пути, сверенные
     * с исходниками закреплённых выпусков: Nexora/AdGuard — файлы Hydra ([dir]); PasarGuard — `$DATA/certs/<домен>/`
     * (`setup_ssl_certificate`, pasarguard.sh v0.1.11); Hiddify — `/opt/hiddify-manager/data/cert/<домен>.crt`
     * (`proxy_v3/tls_store_sync.py`: `CERT_ROOT`, `cert_paths_for_domain`); Remnawave — том Caddy (файлы внутри
     * контейнера, на хосте их нет — срок не показывается).
     */
    fun certFiles(kind: PanelKind, fqdn: String): List<String> = when (kind) {
        PanelKind.PASARGUARD -> listOf("${PasarGuardPanel.DATA}/certs/$fqdn/fullchain.pem")
        PanelKind.HIDDIFY -> listOf("${HiddifyPanel.HOME}/data/cert/$fqdn.crt")
        PanelKind.REMNAWAVE -> emptyList()
        else -> listOf("${dir(kind)}/fullchain.pem")
    }

    /** Дата окончания сертификата (для карточки): `openssl x509 -enddate` по первому из известных файлов панели; null — файлов нет. */
    fun expiryCommand(kind: PanelKind, fqdn: String): String? {
        if (fqdn.isBlank()) return null
        val files = certFiles(kind, fqdn)
        if (files.isEmpty()) return null
        return "for f in ${files.joinToString(" ")}; do [ -s \"\$f\" ] && { openssl x509 -in \"\$f\" -noout -enddate 2>/dev/null | cut -d= -f2; break; }; done; true"
    }

    /**
     * Шаги выпуска сертификата Hydra (acme.sh standalone, 80/tcp) в каталог панели [dir] с продлением по cron acme.sh;
     * после каждого продления выполняется [reload]. Файрвол открывает 80/tcp только по [openFirewall].
     * [serverIp] — публичный IPv4 сервера, если он известен: перед выпуском проверяется, что A-запись домена указывает на него
     * ([aRecordStep]); null — без проверки.
     */
    fun issueSteps(kind: PanelKind, fqdn: String, openFirewall: Boolean, firewall: String, reload: String, serverIp: String? = null): List<Step> {
        Fqdn.requireSafe(fqdn)
        // имя службы движку нужно только для прежней проверки формата; в команды попадает лишь [reload]
        return XuiPanel.certIssueSteps(fqdn, openFirewall, firewall, "panel", certDir = dir(kind), reload = reload, checkA = serverIp)
    }

    /** IPv4-адрес сервера ([host] анкеты — адрес, а не имя) или null — тогда A-запись не проверяется. */
    fun serverIpv4(host: String): String? = if (Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(host)) host else null

    /**
     * Проверка A-записи с самого сервера (для панелей с собственным механизмом выпуска: PasarGuard, Hiddify, Remnawave):
     * резолвер сервера видит ту же запись, что и Let's Encrypt. Не совпала — шаг завершается ошибкой до того, как панель
     * начнёт выпуск; после исправления записи установку просто повторяют.
     */
    fun aRecordStep(domain: String, serverIp: String): Step? {
        Fqdn.requireSafe(domain)
        return XuiPanel.certIssueSteps(domain, false, "none", "panel", certDir = dir(PanelKind.XUI3), checkA = serverIp).firstOrNull { it.id == "cert-a" }
    }

    /**
     * Удалить только то, что выпустила Hydra (acme.sh-запись домена и файлы [dir]); чужие сертификаты не трогаются.
     * Панели с собственным механизмом (PasarGuard — acme.sh своего установщика, Hiddify — панель, Remnawave — Caddy) сами
     * убирают свои сертификаты вместе со своей установкой; Hydra снимает лишь запись `~/.acme.sh/<домен>`, если она есть.
     */
    fun revokeCommand(kind: PanelKind, fqdn: String): String? {
        val d = domain(fqdn) ?: return null
        Fqdn.requireSafe(d)
        val acme = "~/.acme.sh/acme.sh"
        // панели с собственным механизмом: Hydra снимает лишь запись acme.sh (если она есть), их каталоги не трогает
        val mine = if (kind == PanelKind.PASARGUARD || kind == PanelKind.HIDDIFY || kind == PanelKind.REMNAWAVE) "" else "; rm -rf ${dir(kind)}"
        return "[ -x $acme ] && $acme --remove -d ${Installer.shq(d)} >/dev/null 2>&1$mine; true"
    }

    /**
     * `openssl x509 -enddate` → `notAfter=Mar  1 12:00:00 2027 GMT` (день без ведущего нуля — два пробела) → эпоха
     * миллисекунд, или null. `parseStatus` передаёт строку уже без `notAfter=` (`cut -d= -f2`).
     */
    fun parseExpiry(line: String): Long? {
        // день месяца без ведущего нуля даёт два пробела — схлопываем до разбора
        val v = line.trim().removePrefix("notAfter=").trim().replace(Regex("\\s+"), " ")
        if (v.isEmpty()) return null
        val f = java.time.format.DateTimeFormatter.ofPattern("MMM d HH:mm:ss yyyy zzz", java.util.Locale.ENGLISH)
            .withZone(java.time.ZoneOffset.UTC)
        return runCatching { java.time.ZonedDateTime.parse(v, f).toInstant().toEpochMilli() }
            .getOrElse { runCatching { java.time.ZonedDateTime.parse(v, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() }
    }
}
