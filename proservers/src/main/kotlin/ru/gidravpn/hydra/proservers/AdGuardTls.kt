package ru.gidravpn.hydra.proservers

import org.json.JSONObject

/**
 * Запрос «Свой домен и сертификат» для AdGuard Home ([AdGuardTls]): явное действие пользователя после установки панели.
 *
 * [hosts] — 1..5 имён, которые уже указывают на сервер (первое — основное, оно же в адресах DoH/DoT);
 * [method] — [AdGuardTls.METHOD_CLOUDFLARE] (DNS-01 по токену Cloudflare) или [AdGuardTls.METHOD_HTTP] (HTTP-01, нужен порт 80);
 * [doh]/[dot]/[doq] — какие службы открыть (по умолчанию все выключены); [openWeb] — DoH на всех адресах сервера
 * (иначе DoH доступен только через туннель Hydra: AdGuard Home отдаёт DoH тем же слушателем, что и сайт панели).
 */
data class AdGuardTlsRequest(
    val hosts: List<String>,
    val method: String,
    val cloudflareToken: String = "",
    val doh: Boolean = false,
    val dot: Boolean = false,
    val doq: Boolean = false,
    val openWeb: Boolean = false,
) {
    val primaryHost: String get() = hosts.first()
}

/**
 * «Свой домен и сертификат» для AdGuard Home v1.0.3 (0.8.7, задача 5.1 п. 5): шифрованный DNS (DoH, DoT, DoQ) на своём сервере
 * с настоящим сертификатом Let's Encrypt, который выпускается и продлевается автоматически.
 *
 * Сверено с исходниками v1.0.3: встроенного ACME-клиента у AdGuard Home **нет** (нет `internal/acme`, lego/certmagic
 * в go.mod тоже нет) — сертификат выпускает отдельная программа [LEGO_REPO] [LEGO_VERSION] (закреплённый выпуск с GitHub,
 * SHA-256 — в [ScriptPins]). Она кладёт файлы в `/opt/hydra-adguard/acme/`, а AdGuard Home получает их через
 * `certificate_path`/`private_key_path` (`POST /control/tls/configure`, internal/home/web.go) и сама перечитывает файлы
 * при изменении (FSWatcher следит за каталогом, defaultmanager.go) — продление проходит без перезапуска панели.
 *
 * Что открывается — только по явному выбору: DoH (443/tcp), DoT (853/tcp), DoQ (853/udp); каждый — отдельный флажок.
 * DoH обслуживает тот же слушатель, что и сайт панели (web.go, `serveTLS`: адрес сайта + порт HTTPS). У Hydra сайт привязан
 * к петле сервера (`--web-addr 127.0.0.1:3000`), поэтому DoH доступен только через туннель Hydra — пока пользователь не включит
 * «DoH на всех адресах» ([AdGuardTlsRequest.openWeb]): тогда сайт панели слушает все адреса, поэтому порт сайта закрывается
 * явным запретом файрвола (шаг возможен только при ufw/firewalld), а по порту 443 панель доступна по HTTPS под паролем.
 *
 * Секреты: токен Cloudflare — только файлом 0600 (`CF_DNS_API_TOKEN_FILE`: в командной строке путь к файлу, не токен),
 * логин/пароль и тело запроса — файлами 0600. Ключи ACME и сертификат — в `/opt/hydra-adguard/acme/` (0700).
 *
 * Откат — на каждом шаге свой: неудачный выпуск не трогает панель; неудачная настройка возвращает прежний файл настроек
 * и перезапускает службу. Служба DNS остаётся работать.
 */
object AdGuardTls {
    const val LEGO_REPO = "go-acme/lego"
    /** Закреплённый выпуск lego (в v5 нет команды `renew`: `lego run` и выпускает, и продлевает — сверено по `--help` на стенде). */
    const val LEGO_VERSION = "v5.10.3"
    const val ACME_DIR = "${AdGuardPanel.DIR}/acme"
    const val LEGO_BIN = "$ACME_DIR/lego"
    const val CERT = "$ACME_DIR/cert.pem"
    const val KEY = "$ACME_DIR/key.pem"
    /** Токен Cloudflare (0600) — нужен и для продления, поэтому остаётся на сервере до удаления. */
    const val TOKEN_FILE = "$ACME_DIR/cloudflare.token"
    const val RENEW_SCRIPT = "$ACME_DIR/renew.sh"
    const val TIMER = "hydra-adguard-cert"
    const val STATE = "${ServerOps.STATE_DIR}/adguard.tls"
    const val METHOD_CLOUDFLARE = "cloudflare"
    const val METHOD_HTTP = "http"
    const val PORT_HTTP = 80
    const val PORT_DOH = 443
    const val PORT_DOT = 853
    val DOH_PORTS = listOf("$PORT_DOH/tcp")
    val DOT_PORTS = listOf("$PORT_DOT/tcp")
    val DOQ_PORTS = listOf("$PORT_DOT/udp")
    /** Все порты, которые Hydra могла открыть для шифрованного DNS (закрываются при удалении). */
    val ALL_PORTS = DOH_PORTS + DOT_PORTS + DOQ_PORTS
    /** Запрет порта сайта панели в [ServerOps.FW_LIST] — когда сайт слушает все адреса ради DoH. */
    const val WEB_DENY = "ufw-deny ${AdGuardPanel.WEB_PORT}/tcp"
    val MAX_HOSTS = 5
    private val HOST = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")
    private val TOKEN = Regex("^[A-Za-z0-9_-]{20,64}$")
    private const val TGZ = "/tmp/.hydra-lego.tar.gz"
    private const val UNPACK = "/tmp/.hydra-lego-unpack"
    private const val LOGIN_TMP = "/tmp/.hydra-adguard-tls-login.json"
    private const val BODY_TMP = "/tmp/.hydra-adguard-tls.json"
    private const val COOKIE = "/tmp/.hydra-adguard-tls.cookie"
    private const val BAK = "${AdGuardPanel.CONFIG}.hydra-tls-bak"
    private const val NOT_ISSUER = "grep -v '\\.issuer\\.crt\\$'"
    private const val RENEW_DAYS = 30
    private const val UNIT_DIR = "/etc/systemd/system"

    fun legoUrl(arch: String) = "https://github.com/$LEGO_REPO/releases/download/$LEGO_VERSION/lego_${LEGO_VERSION.removePrefix("v")}_linux_$arch.tar.gz"
    fun pinnedSha256(arch: String): String? = ScriptPins.sha256(LEGO_REPO, LEGO_VERSION, "lego_${LEGO_VERSION.removePrefix("v")}_linux_$arch.tar.gz")

    /** Имя: только строчные буквы, цифры, дефис и точки; без `*` (HTTP-01 не выпускает, а имя нужно для адресов DoH/DoT). */
    fun validHost(h: String): Boolean = h.length <= 253 && HOST.matches(h)
    fun validToken(t: String) = TOKEN.matches(t)

    /** Адрес DoH для клиента «Свой AdGuard». */
    fun dohUrl(host: String) = "https://$host/dns-query"
    /** Адрес DoT для устройств сети (iOS, Android «Приватный DNS»). */
    fun dotUrl(host: String) = "tls://$host"

    /** Загрузить lego и сверить SHA-256 с закреплённым (без совпадения файл не распаковывается); пути — параметры, чтобы сценарию
     *  продления достались относительные имена внутри [ACME_DIR]. */
    fun fetchLegoCommand(arch: String, tgz: String = TGZ, unpack: String = UNPACK, bin: String = LEGO_BIN): String {
        val sha = pinnedSha256(arch) ?: throw IllegalArgumentException("archive not configured: архив lego $LEGO_VERSION ($arch) не закреплён в ScriptPins ($LEGO_REPO@$LEGO_VERSION)")
        return "curl -fL -m 600 --retry 3 -o $tgz ${Installer.shq(legoUrl(arch))} && echo \"$sha  $tgz\" | sha256sum -c - >/dev/null && " +
            "rm -rf $unpack && mkdir -p $unpack && tar -xzf $tgz -C $unpack && rm -f $tgz && mv -f $unpack/lego $bin && rm -rf $unpack && chmod 700 $bin"
    }

    /**
     * План «Свой домен и сертификат». Порядок: проверка панели → домены → порты → инструменты → lego (с проверкой SHA-256) →
     * токен (только DNS-01) → порт 80 в файрволе (только HTTP-01) → выпуск → установка файлов → копия настроек → файлы входа
     * и запроса → настройка → проверка → адрес сайта (только по выбору) → таймер продления → файрвол → метка.
     * Без закреплённого хеша lego не скачивается.
     * [firewall] — `ufw`, `firewalld` или пусто (файрвола нет): в нём открываются только порты выбранных пользователем служб
     * (и 80 для проверки по HTTP) — каждый шаг виден в плане до запуска.
     */
    fun steps(arch: String, firewall: String, user: String, password: String, r: AdGuardTlsRequest): List<Step> {
        require(arch in AdGuardPanel.ARCHS) { "Для процессора $arch выпуска lego нет (есть amd64 и arm64)" }
        pinnedSha256(arch) ?: throw IllegalArgumentException("archive not configured: архив lego $LEGO_VERSION ($arch) не закреплён в ScriptPins ($LEGO_REPO@$LEGO_VERSION)")
        require(r.hosts.isNotEmpty() && r.hosts.size <= MAX_HOSTS && r.hosts.all { validHost(it) } && r.hosts.distinct().size == r.hosts.size) { "Неверное имя домена" }
        require(r.method == METHOD_HTTP || r.method == METHOD_CLOUDFLARE) { "Неизвестный способ проверки домена" }
        if (r.method == METHOD_CLOUDFLARE) require(validToken(r.cloudflareToken)) { "Неверный токен Cloudflare" }
        require(r.doh || r.dot || r.doq) { "Выберите хотя бы одну службу (DoH, DoT или DNS-over-QUIC)" }
        require(!r.openWeb || r.doh) { "DoH на всех адресах имеет смысл только вместе с DoH" }
        require(!r.openWeb || firewall in listOf("ufw", "firewalld")) { "DoH на всех адресах — только с файрволом ufw или firewalld (иначе сайт панели останется открытым в сеть)" }
        require(Regex("[a-z0-9]{4,32}").matches(user)) { "Неверный логин" }
        require(password.length >= 16 && password.none { it == '"' || it == '\\' || it.isWhitespace() }) { "Неверный пароль" }
        val hosts = r.hosts.joinToString(" ")
        val domainArgs = r.hosts.joinToString(" ") { "--domains '$it'" }
        val challenge = if (r.method == METHOD_CLOUDFLARE) "--dns cloudflare" else "--http"
        val env = if (r.method == METHOD_CLOUDFLARE) "CF_DNS_API_TOKEN_FILE=$TOKEN_FILE " else ""
        val ports = listOfNotNull(if (r.doh) DOH_PORTS[0] else null, if (r.dot) DOT_PORTS[0] else null,
            if (r.doq) DOQ_PORTS[0] else null, if (r.method == METHOD_HTTP) "$PORT_HTTP/tcp" else null)
        val portsBusy = ports.joinToString("; ") { p ->
            val n = p.substringBefore('/'); val ss = if (p.endsWith("/udp")) "ss -lunH" else "ss -ltnH"
            "$ss 2>/dev/null | grep -qE '[:.]$n ' && { echo \"порт $n занят\"; exit 1; }"
        }
        val restore = "if [ -f $BAK ]; then mv -f $BAK ${AdGuardPanel.CONFIG}; systemctl restart ${AdGuardPanel.SERVICE} >/dev/null 2>&1; fi; rm -f $LOGIN_TMP $BODY_TMP $COOKIE; true"
        val login = "for i in \$(seq 1 20); do c=\$(curl -s -o /dev/null -w '%{http_code}' -m 3 http://127.0.0.1:${AdGuardPanel.WEB_PORT}/control/status); case \$c in 200|401) break;; esac; sleep 1; done; " +
            "curl -fsS -m 10 -c $COOKIE -X POST -H 'Content-Type: application/json' --data-binary @$LOGIN_TMP http://127.0.0.1:${AdGuardPanel.WEB_PORT}/control/login >/dev/null"
        val services = listOfNotNull(if (r.doh) "DoH (443)" else null, if (r.dot) "DoT (853)" else null, if (r.doq) "DNS-over-QUIC (853/udp)" else null).joinToString(", ")
        val opened = openedPorts(r)
        return listOf(
            Step("agt-os", "Проверить: AdGuard Home поставлена Hydra и работает",
                "test -f ${AdGuardPanel.MARK} && systemctl is-active --quiet ${AdGuardPanel.SERVICE}",
                failHint = "Сначала установите AdGuard Home на этом сервере"),
            // домены должны указывать на этот сервер: адреса его интерфейсов и внешний адрес; иначе сертификат не выпустить
            Step("agt-domain", "Проверить, что домены ${r.hosts.joinToString(", ")} указывают на этот сервер",
                "pub=\$(curl -4 -fsS -m 8 https://api.ipify.org 2>/dev/null || curl -4 -fsS -m 8 https://ifconfig.me 2>/dev/null || true); " +
                    "mine=\"\$(ip -o -4 addr show scope global 2>/dev/null | awk '{print \$4}' | cut -d/ -f1) \$(ip -o -6 addr show scope global 2>/dev/null | awk '{print \$4}' | cut -d/ -f1) \$pub\"; " +
                    "for h in $hosts; do ips=\$(getent ahostsv4 \"\$h\" 2>/dev/null | awk '{print \$1}' | sort -u) \$(getent ahostsv6 \"\$h\" 2>/dev/null | awk '{print \$1}' | grep -v '^::ffff:' | sort -u); ok=0; " +
                    "for ip in \$ips; do case \" \$mine \" in *\" \$ip \"*) ok=1;; esac; done; " +
                    "if [ \"\$ok\" != 1 ]; then echo \"домен \$h указывает на: \$(echo \$ips | tr ' ' ','); адреса сервера: \$(echo \$mine | tr ' ' ',')\"; exit 1; fi; done",
                failHint = "Домен не указывает на этот сервер — запись A/AAAA должна вести на адрес сервера (проверьте DNS у регистратора или в Cloudflare; новая запись действует не сразу)"),
            Step("agt-ports", "Проверить, что порты для шифрованного DNS свободны", portsBusy,
                failHint = "Порт 80, 443 или 853 занят другой программой на сервере"),
            Step("agt-tools", "Поставить инструменты (curl, tar, getent)",
                ". /etc/os-release; export DEBIAN_FRONTEND=noninteractive; " +
                    "case \"\$ID\" in ubuntu|debian|linuxmint|pop) apt-get update -q >/dev/null 2>&1; apt-get -o DPkg::Lock::Timeout=120 install -y -q curl tar libc-bin >/dev/null 2>&1;; " +
                    "centos|rhel|rocky|almalinux|oracle|fedora) if command -v dnf >/dev/null; then dnf install -y -q curl tar glibc-common >/dev/null 2>&1; else yum install -y -q curl tar glibc-common >/dev/null 2>&1; fi;; " +
                    "arch|manjaro|endeavouros) pacman -Sy --noconfirm --needed curl tar glibc >/dev/null 2>&1;; esac; " +
                    "command -v curl >/dev/null && command -v tar >/dev/null && command -v getent >/dev/null",
                failHint = "Не удалось поставить curl и tar — проверьте, что сервер выходит в интернет"),
            Step("agt-lego", "Загрузить lego $LEGO_VERSION ($arch) с GitHub и сверить SHA-256",
                "mkdir -m 700 -p $ACME_DIR && ${fetchLegoCommand(arch)} && $LEGO_BIN --version 2>/dev/null | grep -q '${LEGO_VERSION.removePrefix("v")}'",
                rollback = "rm -rf $ACME_DIR $UNPACK; rm -f $TGZ", failHint = "Не удалось скачать lego $LEGO_VERSION с GitHub или его SHA-256 не совпал с закреплённым"),
        ) + (if (r.method == METHOD_CLOUDFLARE) listOf(
            Step("agt-token", "Записать токен Cloudflare (файл 0600; в командной строке — только путь к файлу)",
                upload = Step.Upload(TOKEN_FILE, (r.cloudflareToken + "\n").toByteArray(), 384), rollback = "rm -f $TOKEN_FILE"),
        ) else emptyList()) + listOfNotNull(httpFwStep(firewall, r)) + listOf(
            // Let's Encrypt: выпуск. Вывод lego идёт в журнал (там нет секретов: токен читается из файла)
            Step("agt-issue", "Выпустить сертификат Let's Encrypt для ${r.hosts.joinToString(", ")}" +
                (if (r.method == METHOD_CLOUDFLARE) " (проверка через DNS Cloudflare)" else " (проверка по HTTP: порт 80 должен быть доступен из интернета)"),
                "cd $ACME_DIR && $env$LEGO_BIN run --path $ACME_DIR --accept-tos $challenge $domainArgs </dev/null; " +
                    "ls $ACME_DIR/certificates/*.crt 2>/dev/null | $NOT_ISSUER | grep -q .",
                rollback = "rm -rf $ACME_DIR/certificates $ACME_DIR/accounts; true",
                failHint = if (r.method == METHOD_CLOUDFLARE) "Let's Encrypt не выпустил сертификат через Cloudflare: проверьте токен (права Zone:Read и DNS:Edit для этого домена) и что домен обслуживается Cloudflare"
                    else "Let's Encrypt не смог проверить домен по HTTP: порт 80 должен быть доступен из интернета (файрвол сервера и облачный файрвол)"),
            Step("agt-install", "Положить сертификат и ключ на место (0600)",
                "c=\$(ls $ACME_DIR/certificates/*.crt | $NOT_ISSUER | head -1); k=\$(ls $ACME_DIR/certificates/*.key | head -1); " +
                    "cat \"\$c\" > $CERT.tmp && chmod 600 $CERT.tmp && mv -f $CERT.tmp $CERT && cat \"\$k\" > $KEY.tmp && chmod 600 $KEY.tmp && mv -f $KEY.tmp $KEY && " +
                    "head -1 $CERT | grep -q 'BEGIN CERTIFICATE' && head -1 $KEY | grep -q 'PRIVATE KEY'",
                rollback = "rm -f $CERT $KEY $CERT.tmp $KEY.tmp", failHint = "Файлы сертификата не создались"),
            Step("agt-safe", "Сохранить копию настроек AdGuard Home на случай отката", "cp -f ${AdGuardPanel.CONFIG} $BAK && chmod 600 $BAK && test -s $BAK",
                rollback = "rm -f $BAK", failHint = "Не удалось сохранить копию настроек (нет места?) — настройки не тронуты"),
            Step("agt-login-file", "Записать файл входа администратора (логин и пароль, 0600)",
                upload = Step.Upload(LOGIN_TMP, AdGuardPanel.loginBody(user, password).toByteArray(), 384), rollback = "rm -f $LOGIN_TMP"),
            Step("agt-body", "Записать запрос настройки шифрованного DNS (файл 0600)",
                upload = Step.Upload(BODY_TMP, configureBody(r).toByteArray(), 384), rollback = "rm -f $BODY_TMP"),
            Step("agt-configure", "Включить шифрованный DNS в AdGuard Home: $services (сертификат — из файлов, продление подхватывается само)",
                "$login && out=\$(curl -sS -m 30 -b $COOKIE -X POST -H 'Content-Type: application/json' --data-binary @$BODY_TMP " +
                    "http://127.0.0.1:${AdGuardPanel.WEB_PORT}/control/tls/configure 2>&1); rc=\$?; rm -f $BODY_TMP $LOGIN_TMP $COOKIE; " +
                    "[ \$rc -eq 0 ] && echo \"\$out\" | grep -q '\"valid_pair\":true' && echo \"\$out\" | grep -q '\"valid_chain\":true'",
                rollback = restore, failHint = "AdGuard Home не приняла настройку шифрованного DNS — прежние настройки возвращены, DNS работает как раньше"),
            Step("agt-verify", "Проверить: сертификат действителен, слушатели ($services) работают",
                verifyCommand(r), rollback = restore,
                failHint = "Шифрованный DNS не поднялся — прежние настройки возвращены, DNS работает как раньше"),
        ) + (if (r.doh && r.openWeb) listOf(
            Step("agt-web", "DoH на всех адресах сервера: сайт панели слушает все адреса, порт сайта ${AdGuardPanel.WEB_PORT} закрыт файрволом, вход — по паролю администратора",
                "${webAddrCommand(open = true)} && ${denyWebCommand(firewall)}", rollback = "${denyWebRollback(firewall)}; ${webAddrCommand(open = false)}",
                failHint = "Не удалось переключить адрес сайта панели — прежний адрес возвращён"),
        ) else emptyList()) + listOf(
            Step("agt-timer", "Настроить автоматическое продление сертификата (таймер systemd, раз в сутки)",
                "printf '%s' ${Installer.shq(renewScript(arch, r))} > $RENEW_SCRIPT.tmp && chmod 700 $RENEW_SCRIPT.tmp && mv -f $RENEW_SCRIPT.tmp $RENEW_SCRIPT && ${ensureTimerCommand()}",
                rollback = "${removeTimerCommand()}true", failHint = "Таймер продления не установился — сертификат не будет продлеваться сам (повторите шаг)"),
        ) + opened.mapIndexedNotNull { i, port -> ServerOps.openPortStep(firewall, port)?.let { s -> Step("agt-fw-$i", s.title, s.command, rollback = s.rollback) } } + listOf(
            Step("agt-mark", "Запомнить настройку (домен, способ проверки)",
                "mkdir -p ${ServerOps.STATE_DIR} && chmod 700 ${ServerOps.STATE_DIR} && printf '%s' '${r.primaryHost} ${r.method}' > $STATE.tmp && " +
                    "mv -f $STATE.tmp $STATE && chmod 600 $STATE"),
        )
    }

    private fun openedPorts(r: AdGuardTlsRequest) = ALL_PORTS.filter { p -> (r.doh && p in DOH_PORTS) || (r.dot && p in DOT_PORTS) || (r.doq && p in DOQ_PORTS) }

    /** Для проверки по HTTP порт 80 открывается в файрволе **до** выпуска и остаётся открытым для продлений — так же, как
     *  в выпуске сертификата панелей ([XuiPanel.certIssueSteps], шаг `cert-fw80`). Для проверки через Cloudflare — не нужно. */
    private fun httpFwStep(firewall: String, r: AdGuardTlsRequest): Step? =
        if (r.method == METHOD_HTTP) ServerOps.openPortStep(firewall, "$PORT_HTTP/tcp")
            ?.let { Step("agt-fw-80", "Открыть 80/tcp для проверки домена и продления сертификата", it.command, rollback = it.rollback) } else null

    /** Тело `POST /control/tls/configure` (tls.go, `tlsConfigSettings`): сертификат из файлов, порты — только выбранные. */
    fun configureBody(r: AdGuardTlsRequest): String = JSONObject()
        .put("enabled", true)
        .put("server_name", r.primaryHost)
        .put("certificate_path", CERT)
        .put("private_key_path", KEY)
        .put("port_https", if (r.doh) PORT_DOH else 0)
        .put("port_dns_over_tls", if (r.dot) PORT_DOT else 0)
        .put("port_dns_over_quic", if (r.doq) PORT_DOT else 0)
        .put("force_https", false)
        .put("serve_plain_dns", true)
        .toString()

    /**
     * Проверка после настройки: слушатели выбранных служб стоят, DoH отвечает по имени с этим сертификатом — curl сверяет
     * цепочку с хранилищем системы, так что самоподписанный или чужой сертификат здесь не пройдёт.
     */
    fun verifyCommand(r: AdGuardTlsRequest): String {
        val h = r.primaryHost
        val listeners = listOfNotNull(
            if (r.doh) "ss -ltnH 2>/dev/null | grep -qE '[:.]$PORT_DOH '" else null,
            if (r.dot) "ss -ltnH 2>/dev/null | grep -qE '[:.]$PORT_DOT '" else null,
            if (r.doq) "ss -lunH 2>/dev/null | grep -qE '[:.]$PORT_DOT '" else null,
        )
        val doh = if (r.doh) " && code=\$(curl -sS -o /dev/null -w '%{http_code}' -m 10 --resolve '$h:$PORT_DOH:127.0.0.1' https://$h:$PORT_DOH/dns-query 2>&1); " +
            "case \"\$code\" in 200|400|405) true;; *) echo \"DoH на https://$h/dns-query не ответил (curl: \$code)\"; exit 1;; esac" else ""
        return "${AdGuardPanel.WAIT_UP}systemctl is-active --quiet ${AdGuardPanel.SERVICE} && ${listeners.joinToString(" && ")}$doh"
    }

    /** Переключить адрес сайта панели в unit-файле службы (тот же аргумент, что пишет `-s install`). */
    private fun webAddrCommand(open: Boolean): String {
        val from = if (open) "127.0.0.1" else "0.0.0.0"; val to = if (open) "0.0.0.0" else "127.0.0.1"
        return "sed -i 's|--web-addr $from:${AdGuardPanel.WEB_PORT}|--web-addr $to:${AdGuardPanel.WEB_PORT}|' $UNIT_DIR/${AdGuardPanel.SERVICE}.service && " +
            "grep -q -- '--web-addr $to:${AdGuardPanel.WEB_PORT}' $UNIT_DIR/${AdGuardPanel.SERVICE}.service && systemctl daemon-reload && " +
            "systemctl restart ${AdGuardPanel.SERVICE} >/dev/null 2>&1; ${AdGuardPanel.WAIT_UP}systemctl is-active ${AdGuardPanel.SERVICE}"
    }

    /** Порт сайта панели — закрыт извне (сайт слушает все адреса ради DoH). Для firewalld достаточно не открывать порт. */
    private fun denyWebCommand(firewall: String) = when (firewall) {
        "ufw" -> "ufw deny ${AdGuardPanel.WEB_PORT}/tcp >/dev/null && mkdir -p ${ServerOps.STATE_DIR} && echo '$WEB_DENY' >> ${ServerOps.FW_LIST}"
        else -> "true"
    }
    private fun denyWebRollback(firewall: String) = when (firewall) {
        "ufw" -> "if grep -qx '$WEB_DENY' ${ServerOps.FW_LIST} 2>/dev/null; then ufw delete deny ${AdGuardPanel.WEB_PORT}/tcp >/dev/null 2>&1; sed -i '\\|$WEB_DENY\\$|d' ${ServerOps.FW_LIST}; fi; "
        else -> ""
    }

    /**
     * Сценарий продления (запускается таймером): `lego run` продлевает сертификат, когда до конца осталось меньше [RENEW_DAYS]
     * дней; файлы AdGuard Home заменяются только новее — панель перечитывает их сама. ASCII, без секретов (токен — файлом).
     * Если программы lego нет (копия перенесена на другой сервер), она скачивается и проверяется тем же закреплённым хешем.
     */
    fun renewScript(arch: String, r: AdGuardTlsRequest): String {
        val challenge = if (r.method == METHOD_CLOUDFLARE) "--dns cloudflare" else "--http"
        val env = if (r.method == METHOD_CLOUDFLARE) "CF_DNS_API_TOKEN_FILE=$TOKEN_FILE " else ""
        val fetch = fetchLegoCommand(arch, "\"\$D/.lego.tgz\"", "\"\$D/.lego-unpack\"", "\"\$D/lego\"")
        return "#!/bin/sh\n" +
            "# Hydra VPN: renewal of the AdGuard Home certificate (lego $LEGO_VERSION). Started daily by a systemd timer.\n" +
            "D=$ACME_DIR\n" +
            "cd \"\$D\" || exit 1\n" +
            "[ -x lego ] || { $fetch; } || exit 1\n" +
            "$env./lego run --path \"\$D\" --renew-days $RENEW_DAYS --accept-tos $challenge ${r.hosts.joinToString(" ") { "--domains '$it'" }} </dev/null; rc=\$?\n" +
            "c=\$(ls certificates/*.crt 2>/dev/null | $NOT_ISSUER | head -1); k=\$(ls certificates/*.key 2>/dev/null | head -1)\n" +
            "if [ -n \"\$c\" ] && [ -n \"\$k\" ] && [ \"\$c\" -nt cert.pem ]; then\n" +
            "  cat \"\$c\" > cert.pem.tmp && chmod 600 cert.pem.tmp && mv -f cert.pem.tmp cert.pem\n" +
            "  cat \"\$k\" > key.pem.tmp && chmod 600 key.pem.tmp && mv -f key.pem.tmp key.pem\n" +
            "  echo 'certificate renewed'\n" +
            "fi\n" +
            "exit \$rc\n"
    }

    fun renewServiceUnit() = "[Unit]\nDescription=AdGuard Home certificate renewal (Hydra VPN)\nWants=network-online.target\nAfter=network-online.target\n\n[Service]\nType=oneshot\nExecStart=$RENEW_SCRIPT\n"
    fun renewTimerUnit() = "[Unit]\nDescription=Daily AdGuard Home certificate renewal (Hydra VPN)\n\n[Timer]\nOnCalendar=daily\nRandomizedDelaySec=1h\nPersistent=true\n\n[Install]\nWantedBy=timers.target\n"

    /** Записать unit-файлы таймера и включить его (после настройки и после восстановления копии). */
    fun ensureTimerCommand(): String =
        "printf '%s' ${Installer.shq(renewServiceUnit())} > $UNIT_DIR/$TIMER.service.tmp && mv -f $UNIT_DIR/$TIMER.service.tmp $UNIT_DIR/$TIMER.service && " +
            "printf '%s' ${Installer.shq(renewTimerUnit())} > $UNIT_DIR/$TIMER.timer.tmp && mv -f $UNIT_DIR/$TIMER.timer.tmp $UNIT_DIR/$TIMER.timer && " +
            "systemctl daemon-reload && systemctl enable --now $TIMER.timer >/dev/null 2>&1 && systemctl is-enabled --quiet $TIMER.timer && systemctl is-active --quiet $TIMER.timer"

    /** Снять таймер продления и его unit-файлы. */
    fun removeTimerCommand(): String =
        "systemctl disable --now $TIMER.timer >/dev/null 2>&1; rm -f $UNIT_DIR/$TIMER.service $UNIT_DIR/$TIMER.timer $UNIT_DIR/$TIMER.timer.tmp $UNIT_DIR/$TIMER.service.tmp; systemctl daemon-reload; "

    /** Удаление настройки шифрованного DNS: таймер продления, сертификаты и ключи ACME, файлы запросов; служба DNS не трогается.
     *  [login] / [password] — данные администратора записанной панели, чтобы отключить `tls:` в её настройках; без них конфигурация
     *  остаётся с путями к удалённым сертификатам и AdGuard Home не сможет запуститься. */
    fun uninstallCommand(login: String = "", password: String = ""): String =
        removeTimerCommand() +
            "if grep -qx '$WEB_DENY' ${ServerOps.FW_LIST} 2>/dev/null; then ufw delete deny ${AdGuardPanel.WEB_PORT}/tcp >/dev/null 2>&1; sed -i '\\|$WEB_DENY\\$|d' ${ServerOps.FW_LIST}; fi; " +
            "rm -rf $ACME_DIR $UNPACK; rm -f $TGZ $LOGIN_TMP $BODY_TMP $COOKIE $BAK $STATE $STATE.tmp $TOKEN_FILE; " +
            (if (login.isBlank() || password.isBlank()) "" else
                // вернуть обычный DNS без шифрования: конфигурация панели остаётся, сама панель не трогается
                "if [ -f ${AdGuardPanel.CONFIG} ]; then cp -f ${AdGuardPanel.CONFIG} $BAK && chmod 600 $BAK; " +
                    "printf '%s' '${Installer.shq(AdGuardPanel.loginBody(login, password))}' > $LOGIN_TMP && chmod 600 $LOGIN_TMP; " +
                    "printf '%s' '{\"enabled\":false}' > $BODY_TMP; " +
                    "curl -fsS -m 10 -c $COOKIE -X POST -H 'Content-Type: application/json' --data-binary @$LOGIN_TMP " +
                    "http://127.0.0.1:${AdGuardPanel.WEB_PORT}/control/login >/dev/null 2>&1 && " +
                    "curl -fsS -m 30 -b $COOKIE -X POST -H 'Content-Type: application/json' --data-binary @$BODY_TMP " +
                    "http://127.0.0.1:${AdGuardPanel.WEB_PORT}/control/tls/configure >/dev/null 2>&1 || " +
                    "{ [ -f $BAK ] && mv -f $BAK ${AdGuardPanel.CONFIG}; }; fi; " +
                    "rm -f $LOGIN_TMP $BODY_TMP $COOKIE $BAK; ") +
            "true"

    /** Закрыть порты шифрованного DNS — если их открывала Hydra (запись в [ServerOps.FW_LIST]). */
    fun closePortsSteps(): List<Step> =
        ALL_PORTS.map { port -> Step("agt-fw-${port.replace('/', '-')}", "Закрыть порт $port, если его открывала Hydra", ServerOps.closePortCommand(port)) }

    /** Удаление как план: сертификаты и таймер убираются, открытые для них порты закрываются (если их открывала Hydra). */
    fun uninstallSteps(login: String = "", password: String = ""): List<Step> = listOf(
        Step("agt-remove", "Удалить сертификат и автопродление AdGuard Home (DNS работает как раньше)",
            "${uninstallCommand(login, password)}; test ! -e $ACME_DIR",
            upload = if (login.isBlank() || password.isBlank()) null
                else Step.Upload(LOGIN_TMP, AdGuardPanel.loginBody(login, password).toByteArray(), 384),
            failHint = "Сертификат удалить не удалось — повторите или очистите сервер"),
    ) + closePortsSteps()

    /** Адреса для карточки сервера по тому, что реально настроено (`ADGUARD_TLS*` в строке статуса, [ServerOps.statusCommand]). */
    data class Endpoints(val host: String, val doh: Boolean, val dot: Boolean, val doq: Boolean) {
        val configured: Boolean get() = host.isNotEmpty()
        val dohUrl: String? get() = if (doh) AdGuardTls.dohUrl(host) else null
        val dotUrl: String? get() = if (dot) AdGuardTls.dotUrl(host) else null
    }

    /** Службы по портам из `tls:` настроек: `port_https port_dns_over_tls port_dns_over_quic` (0 или пусто — служба выключена). */
    fun parseEndpoints(host: String, ports: String): Endpoints? {
        if (!validHost(host)) return null
        val p = ports.trim().split(' ').filter { it.isNotBlank() }.toMutableList()
        while (p.size < 3) p += "0"
        return Endpoints(host, p[0] == "$PORT_DOH", p[1] == "$PORT_DOT", p[2] == "$PORT_DOT")
    }
}
