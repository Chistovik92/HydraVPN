package ru.gidravpn.hydra.proservers

import org.json.JSONObject

/**
 * AdGuard Home v1.0.3 на своём сервере для «Моих серверов» (0.8.7, задача 5.1): блокировка рекламы и трекеров на уровне DNS
 * для всех устройств дома или офиса. Программа с лицензией GPL-3.0 — она работает на сервере пользователя отдельной службой
 * и с приложением Hydra не связывается (см. THIRD_PARTY_NOTICES.md).
 *
 * Что ставится и откуда (всё закреплено, сверяется по SHA-256 до запуска; никакой `curl | sh`):
 *  - архив `AdGuardHome_linux_{amd64,arm64}.tar.gz` фиксированного выпуска [VERSION] с GitHub; хеши — в [ScriptPins]
 *    (из `checksums.txt` выпуска и поля `digest` ассетов, сверено 29.12.2026);
 *  - распаковывается в [DIR] (`/opt/hydra-adguard`, 0700 — этого требует и сама программа), служба — штатной командой
 *    `AdGuardHome -s install`. В команде службы закреплены `--no-check-update` (версия не меняется сама) и
 *    `--web-addr 127.0.0.1:3000`: до первичной настройки AdGuard Home слушает мастер установки на всех адресах (порт 80),
 *    а так мастер виден только с самого сервера. Сайт панели в Hydra открывается через SSH-туннель ([PanelKind.tunnelOnly]).
 *
 * Первичная настройка — без мастера в браузере: `POST /control/install/configure` (веб 127.0.0.1:3000, DNS 0.0.0.0:53, без DHCP),
 * затем `POST /control/login` проверяет вход. Логин и пароль придумывает Hydra; запрос уходит файлом 0600 (`curl --data-binary @`),
 * а не аргументом командной строки. Порт 53 занят слушателем systemd-resolved — тот же приём, что у Slipstream
 * ([RESOLVED_CONF]); занят другой программой (dnsmasq, bind) — установка не начинается.
 *
 * Копии и восстановление. Сверено с исходниками v1.0.3 и вживую на стенде: единой базы `data.db` у AdGuard Home нет.
 * Состояние — `AdGuardHome.yaml` (пользователи, клиенты, DNS-настройки, фильтры, пользовательские правила) и каталог
 * `data/` (`sessions.db`, `stats.db`, `filters/`). Поэтому копия — архив `adguard-<дата>-<время>.tgz` из этих двух частей
 * ([PanelBackups]), а не один файл SQLite. Восстановление: проверка архива, страховка текущего состояния, остановка службы,
 * подмена (файл настроек — через временный файл и один `mv`, каталог — переименованием), запуск; не запустилась — прежнее
 * состояние возвращается.
 */
object AdGuardPanel {
    const val REPO = "AdguardTeam/AdGuardHome"
    /** Закреплённый выпуск апстрима. */
    const val VERSION = "v1.0.3"
    /** Имя службы — какое даёт сам `AdGuardHome -s install`. */
    const val SERVICE = "AdGuardHome"
    const val DIR = "/opt/hydra-adguard"
    const val BIN = "$DIR/AdGuardHome"
    const val CONFIG = "$DIR/AdGuardHome.yaml"
    const val DATA = "$DIR/data"
    /** Метка «поставила Hydra» — по ней запись узнаёт другое устройство и её снимает очистка сервера. */
    const val MARK = "${ServerOps.STATE_DIR}/adguard.installed"
    /** Сайт панели: только петля сервера, порт 3000 (в Hydra — через туннель). */
    const val WEB_PORT = 3000
    /** DNS-порты, которые слушает AdGuard Home на всех адресах сервера. */
    val DNS_PORTS = listOf("53/udp", "53/tcp")
    /** Порты шифрованного DNS (0.8.7, домен из анкеты): DoH и DoT. */
    const val HTTPS_PORT = 443
    const val DOT_PORT = 853
    val TLS_PORTS = listOf("$HTTPS_PORT/tcp", "$DOT_PORT/tcp")
    /** Пароль-заглушка в плане до запуска (настоящий придумывается в момент установки и в план не попадает). */
    const val PREVIEW_PASSWORD = "generated-at-install"
    /** Логин-заглушка в плане до запуска (настоящий придумывается в момент установки и в план не попадает); проходит ту же проверку, что и настоящий логин. */
    const val PREVIEW_USER = "hyxxxxxx"
    /** Отключение DNS-слушателя systemd-resolved (как у Slipstream — [SlipstreamServerPanel.RESOLVED_CONF]). */
    const val RESOLVED_CONF = "/etc/systemd/resolved.conf.d/hydra-adguard.conf"
    /** Ставится, если Hydra перевела `/etc/resolv.conf` с заглушки resolved на настоящий список DNS (снимается удалением). */
    const val RESOLV_MARK = "${ServerOps.STATE_DIR}/adguard.resolv"
    const val RESOLV_STUB = SlipstreamServerPanel.RESOLV_STUB

    private const val TGZ = "/tmp/.hydra-adguard.tar.gz"
    private const val UNPACK = "/tmp/.hydra-adguard-unpack"
    /** Тело запроса настройки (логин и пароль) — файл 0600, удаляется сразу после запроса. */
    private const val BODY_TMP = "/tmp/.hydra-adguard-setup.json"
    /** Тело `POST /control/login` — только логин и пароль; файл 0600, удаляется сразу после запроса. */
    private const val LOGIN_TMP = "/tmp/.hydra-adguard-login.json"
    private const val LOG = "/tmp/.hydra-adguard-install.log"
    /** Файл-памятка настроенного домена ([AdGuardTls.STATE]). */
    private const val TLS_STATE = AdGuardTls.STATE
    /** Архитектуры, под которых у выпуска есть готовые архивы. */
    val ARCHS = setOf("amd64", "arm64")

    fun releaseUrl(arch: String) = "https://github.com/$REPO/releases/download/$VERSION/AdGuardHome_linux_$arch.tar.gz"

    /** Закреплённый SHA-256 архива — общая таблица [ScriptPins]. */
    fun pinnedSha256(arch: String): String? = ScriptPins.sha256(REPO, VERSION, "AdGuardHome_linux_$arch.tar.gz")

    /** Логин администратора: `hy` + 6 символов — как у остальных панелей Hydra. */
    fun newUser(rnd: java.security.SecureRandom = java.security.SecureRandom()): String = "hy" + XuiPanel.random(6, rnd).lowercase()

    /** Пароль администратора: 40 hex-символов, без пробелов и кавычек — безопасен для файла и JSON. */
    fun newPassword(rnd: java.security.SecureRandom = java.security.SecureRandom()): String =
        ByteArray(20).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** Тело `POST /control/install/configure` (controlinstall.go, `applyConfigReq`): веб на петле, DNS на всех адресах, без DHCP. */
    fun setupBody(user: String, password: String, webPort: Int = WEB_PORT, dnsPort: Int = 53): String = JSONObject()
        .put("web", JSONObject().put("ip", "127.0.0.1").put("port", webPort))
        .put("dns", JSONObject().put("ip", "0.0.0.0").put("port", dnsPort))
        .put("username", user).put("password", password).toString()

    /** Тело `POST /control/login`: лишние поля не принимаются (403). */
    fun loginBody(user: String, password: String): String = JSONObject().put("name", user).put("password", password).toString()

    /** Адрес сайта панели в записи сервера: внешний адрес сервера (в Hydra открывается через туннель на 127.0.0.1:3000). */
    fun siteUrl(host: String) = "http://${if (':' in host) "[$host]" else host}:$WEB_PORT/"

    /** Вернуть слушатель systemd-resolved (откат, удаление и — при отказе — сам шаг [FREE_PORT_53]). */
    private const val RESTORE_RESOLVED =
        "if [ -f $RESOLVED_CONF ]; then rm -f $RESOLVED_CONF; if [ -f $RESOLV_MARK ]; then rm -f $RESOLV_MARK; " +
            "ln -sf ../run/systemd/resolve/$RESOLV_STUB /etc/resolv.conf; fi; systemctl try-restart systemd-resolved >/dev/null 2>&1; fi; "

    /** Порт 53 слушает кто-то ещё (dnsmasq, bind, другой DNS-сервер) — по UDP или по TCP. */
    private const val PORT_53_BUSY = "( ss -lunH 2>/dev/null; ss -ltnH 2>/dev/null ) | grep -qE '[:.]53 '"

    /**
     * Освободить порт 53: отключить DNS-слушатель systemd-resolved, если он работает. Без stub-слушателя 127.0.0.53 ссылка
     * `/etc/resolv.conf` → stub-resolv.conf остаётся висящей (сервер перестал бы разрешать имена), поэтому она переводится
     * на настоящий список DNS, а метка [RESOLV_MARK] — чтобы удаление вернуло её назад.
     *
     * Порт, занятый другой программой, проверяется и по UDP, и по TCP. Если занят — шаг сам возвращает слушатель и ссылку
     * на место и завершается с ошибкой (0.8.7, аудит: Installer откатывает только выполненные шаги, а сбойный — нет;
     * сервер оставался с выключенным stub и висящей ссылкой на stub-resolv.conf).
     */
    private const val FREE_PORT_53 =
        "if systemctl is-active systemd-resolved >/dev/null 2>&1; then mkdir -p /etc/systemd/resolved.conf.d && " +
            "printf '[Resolve]\\nDNSStubListener=no\\n' > $RESOLVED_CONF && systemctl try-restart systemd-resolved >/dev/null 2>&1; sleep 1; fi; " +
            "if [ -L /etc/resolv.conf ] && readlink /etc/resolv.conf | grep -q '$RESOLV_STUB'; then " +
            "ln -sf ../run/systemd/resolve/resolv.conf /etc/resolv.conf && touch $RESOLV_MARK; fi; " +
            "if $PORT_53_BUSY; then $RESTORE_RESOLVED" + "false; fi; ! $PORT_53_BUSY"

    /**
     * План установки. Порядок: система → процессор → «ещё не стоит» → инструменты → архив (с проверкой) → распаковка →
     * порт 53 → файл с логином и паролем → служба → настройка без мастера → проверка входа → файрвол → метка.
     * Без закреплённого хеша архива установка не начинается совсем.
     *
     * [dnsPort] — только для стенда: в WSL порт 53 занят слушателем DNS-туннеля Windows, который из дистрибутива не выключить;
     * в приложении всегда 53 (шаг освобождения порта и файрвол — только для 53).
     *
     * [fqdn] (0.8.7) — домен из анкеты ([ServiceForm.fqdn]): после установки — сертификат Let's Encrypt ([tlsSteps]) и шифрование
     * DNS (DoH/DoT). Пусто — план тот же, что до 0.8.7, байт в байт.
     */
    fun installSteps(arch: String, firewall: String, user: String, password: String, dnsPort: Int = 53, fqdn: String = "",
                     httpsPort: Int = HTTPS_PORT, dotPort: Int = DOT_PORT, serverIp: String? = null): List<Step> {
        require(dnsPort in 1..65535) { "Неверный порт DNS" }
        val fw = if (dnsPort == 53) firewall else "none"
        require(arch in ARCHS) { "AdGuard Home выпускается для ${ARCHS.joinToString(", ")}, а на сервере $arch" }
        val sha = pinnedSha256(arch) ?: throw IllegalArgumentException("archive not configured: архив AdGuard Home $VERSION ($arch) не закреплён в ScriptPins ($REPO@$VERSION)")
        require(password.length >= 16 && password.none { it == '"' || it == '\\' || it.isWhitespace() }) { "Неверный пароль" }
        require(Regex("[a-z0-9]{4,32}").matches(user)) { "Неверный логин" }
        val domain = PanelCert.domain(fqdn)
        val archive = listOf(
            Step("ag-os", "Проверить систему: нужен root и systemd",
                "[ \"\$(id -u)\" = 0 ] && command -v systemctl >/dev/null && [ -d /run/systemd/system ]",
                failHint = "AdGuard Home ставится от имени root на сервер с systemd — на другой системе установка не начнётся"),
            Step("ag-arch", "Проверить процессор: выпуск есть для amd64 и arm64", "echo '${Installer.shq(arch)}' | grep -qxE 'amd64|arm64'",
                failHint = "Для процессора $arch выпуска AdGuard Home нет (есть amd64 и arm64)"),
            Step("ag-exists", "Проверить, что AdGuard Home на сервере ещё не установлен",
                "test ! -e $DIR && [ ! -e /etc/systemd/system/$SERVICE.service ] && ! ss -ltnH 2>/dev/null | grep -qE '[:.]$WEB_PORT '",
                failHint = "На сервере уже стоит AdGuard Home (или порт $WEB_PORT занят) — удалите его или выберите другой сервер"),
            Step("ag-tools", "Поставить инструменты установки (curl, tar)",
                ". /etc/os-release; export DEBIAN_FRONTEND=noninteractive; " +
                    "case \"\$ID\" in ubuntu|debian|linuxmint|pop) apt-get update -q >/dev/null 2>&1; apt-get -o DPkg::Lock::Timeout=120 install -y -q curl tar >/dev/null 2>&1;; " +
                    "centos|rhel|rocky|almalinux|oracle|fedora) if command -v dnf >/dev/null; then dnf install -y -q curl tar >/dev/null 2>&1; else yum install -y -q curl tar >/dev/null 2>&1; fi;; " +
                    "arch|manjaro|endeavouros) pacman -Sy --noconfirm --needed curl tar >/dev/null 2>&1;; esac; " +
                    "command -v curl >/dev/null && command -v tar >/dev/null",
                failHint = "Не удалось поставить curl и tar — проверьте, что сервер выходит в интернет"),
            Step("ag-fetch", "Загрузить AdGuard Home $VERSION ($arch) с GitHub и сверить SHA-256",
                "curl -fL -m 600 --retry 3 -o $TGZ ${Installer.shq(releaseUrl(arch))} && echo '$sha  $TGZ' | sha256sum -c - >/dev/null",
                rollback = "rm -f $TGZ", failHint = "Не удалось скачать AdGuard Home $VERSION ($arch) с GitHub или его SHA-256 не совпал с закреплённым"),
            Step("ag-unpack", "Распаковать AdGuard Home в $DIR и проверить, что программа запускается на этом сервере",
                "rm -rf $UNPACK && mkdir -p $UNPACK && tar -xzf $TGZ -C $UNPACK && rm -f $TGZ && " +
                    "test -x $UNPACK/AdGuardHome/AdGuardHome && mv -f $UNPACK/AdGuardHome $DIR && rmdir $UNPACK && chmod 700 $DIR && " +
                    "$BIN --version 2>/dev/null | grep -q '${VERSION.replace("v", "")}'",
                rollback = "rm -rf $DIR $UNPACK $TGZ", failHint = "AdGuard Home не распаковался или не запускается на этом сервере (другая архитектура?)"),
        ) + (if (dnsPort == 53) listOf(
            Step("ag-port53", "Освободить порт 53 для DNS (отключить DNS-слушатель systemd-resolved, если он есть)",
                FREE_PORT_53, rollback = RESTORE_RESOLVED.trim(),
                failHint = "Порт 53 занят другой программой (dnsmasq, bind, другой DNS-сервер) — освободите его и повторите"),
        ) else emptyList()) + listOf(
            Step("ag-password", "Записать логин и пароль администратора (придуманы Hydra; файл 0600)",
                upload = Step.Upload(BODY_TMP, setupBody(user, password, dnsPort = dnsPort).toByteArray(), 384), rollback = "rm -f $BODY_TMP"),
            // отдельный файл для проверки входа: `/control/login` с лишними полями отвечает 403 (сверено на стенде 29.12.2026),
            // принимает только name и password; неверный пароль — тоже 403
            Step("ag-login-file", "Записать файл для проверки входа (логин и пароль, 0600)",
                upload = Step.Upload(LOGIN_TMP, loginBody(user, password).toByteArray(), 384), rollback = "rm -f $LOGIN_TMP"),
            Step("ag-service", "Установить службу AdGuard Home (без проверки обновлений; сайт — только на сервере, порт $WEB_PORT)",
                "cd $DIR && ./$SERVICE -s install ${serviceArgs()} < /dev/null > $LOG 2>&1; rc=\$?; cat $LOG; rm -f $LOG; [ \$rc -eq 0 ] && " +
                    "grep -q -- '--no-check-update' /etc/systemd/system/$SERVICE.service && systemctl enable --now $SERVICE >/dev/null 2>&1; sleep 2; systemctl is-active $SERVICE",
                rollback = uninstallCommand(), failHint = "Служба AdGuard Home не установилась или не запускается (journalctl -u $SERVICE)"),
            // файл с настройкой снимается после запроса; оба файла снимаются откатом своих шагов и удалением
            Step("ag-configure", "Первоначальная настройка без мастера: DNS 0.0.0.0:$dnsPort (без DHCP), веб 127.0.0.1:$WEB_PORT, администратор $user",
                "for i in \$(seq 1 20); do c=\$(curl -s -o /dev/null -w '%{http_code}' -m 3 http://127.0.0.1:$WEB_PORT/control/install/get_addresses); " +
                    "[ \"\$c\" = 200 ] && break; sleep 1; done; " +
                    "out=\$(curl -fsS -m 30 -X POST -H 'Content-Type: application/json' --data-binary @$BODY_TMP http://127.0.0.1:$WEB_PORT/control/install/configure 2>&1); rc=\$?; rm -f $BODY_TMP; " +
                    "[ \$rc -eq 0 ] && [ \"\$out\" = OK ]",
                rollback = uninstallCommand(), failHint = "AdGuard Home не приняла первичную настройку (порт $dnsPort свободен?)"),
            // тот же файл: `POST /control/login` — только name и password
            Step("ag-login", "Проверить: служба работает, вход администратора принят, DNS слушает порт $dnsPort",
                "sleep 2; systemctl is-active $SERVICE && ss -lunH 2>/dev/null | grep -qE '[:.]$dnsPort ' && " +
                    "out=\$(curl -fsS -m 10 -c /dev/null -X POST -H 'Content-Type: application/json' --data-binary @$LOGIN_TMP http://127.0.0.1:$WEB_PORT/control/login 2>&1); rc=\$?; rm -f $LOGIN_TMP $BODY_TMP; " +
                    "[ \$rc -eq 0 ] && [ \"\$out\" = OK ]",
                rollback = uninstallCommand(), failHint = "Вход администратора не работает — панель будет удалена, повторите установку"),
        ) + DNS_PORTS.mapIndexedNotNull { i, port -> ServerOps.openPortStep(fw, port)?.let { s ->
            Step("ag-fw-$i", s.title, s.command, rollback = s.rollback)
        } } + (if (domain == null) emptyList() else tlsSteps(domain, user, password, fw, httpsPort, dotPort, serverIp)) + listOf(
            Step("ag-mark", "Отметить, что AdGuard Home поставила Hydra",
                "mkdir -p ${ServerOps.STATE_DIR} && chmod 700 ${ServerOps.STATE_DIR} && touch $MARK"),
        )
        return archive
    }

    /**
     * Шифрование DNS на домене из анкеты (0.8.7): сертификат Let's Encrypt — acme.sh в standalone на 80/tcp (общий движок
     * [XuiPanel.certIssueSteps]), продление — по cron acme.sh, после каждого продления AdGuard Home перезапускается
     * (`--reloadcmd systemctl restart AdGuardHome`), иначе она служит старым сертификатом до следующего рестарта.
     * Конфигурация — штатным `POST /control/tls/configure` (сверено с исходниками v1.0.3: панель сама проверяет порты и пару
     * ключей, пишет `tls:` в `AdGuardHome.yaml` и поднимает HTTPS-сервер); ответ проверяется по `valid_cert`/`valid_pair`:
     * при ошибке загрузки панель отвечает 200 с `false` в теле. Сайт панели (127.0.0.1:3000) остаётся по HTTP — через туннель
     * Hydra, как раньше; `force_https` выключен, чтобы HTTP-админку не редиректило.
     *
     * Что открывается наружу — только по галочке «открыть порты» ([firewall] не `none`): [HTTPS_PORT]/tcp (DoH) и [DOT_PORT]/tcp (DoT).
     * HTTPS-сервер AdGuard Home слушает на адресе веб-панели (`--web-addr`, 127.0.0.1), поэтому сам сайт наружу не виден;
     * DoH и DoT слушаются на всех адресах — это и есть назначение шифрованного DNS.
     *
     * Откат: шаг настройки при неудаче сам возвращает «без шифрования» (та же авторизованная команда с `enabled=false`) —
     * панель остаётся работать по прежней схеме; откат более ранних шагов и удаление снимают файлы сертификата.
     */
    fun tlsSteps(domain: String, user: String, password: String, firewall: String, httpsPort: Int = HTTPS_PORT, dotPort: Int = DOT_PORT,
                 serverIp: String? = null): List<Step> {
        Fqdn.requireSafe(domain)
        require(httpsPort in 1..65535 && dotPort in 1..65535 && httpsPort != dotPort && httpsPort != WEB_PORT && dotPort != WEB_PORT) { "Неверный порт DoH/DoT" }
        val d = PanelCert.dir(PanelKind.ADGUARD)
        val body = "/tmp/.hydra-adguard-tls.json"
        val cookies = "/tmp/.hydra-adguard-cookie"
        val login = "/tmp/.hydra-adguard-login.json"
        // 80/tcp (выпуск и продление) и 443/853 — только по галочке «открыть порты»: пустая строка = галочка снята
        val open = firewall.isNotBlank() && firewall != "none"
        // неудачная настройка: вернуть «без шифрования» тем же авторизованным запросом — панель не остаётся с наполовину включённым шифрованием
        val off = "{ printf '%s' '{\"enabled\":false}' > $body; ${tlsApplyCommand(body, login, cookies)}; } >/dev/null 2>&1; rm -f $body $cookies $login; true"
        return PanelCert.issueSteps(PanelKind.ADGUARD, domain, open, firewall, "systemctl restart $SERVICE", serverIp) +
            listOf(
                Step("ag-tls-login-file", "Записать файл входа для настройки шифрования (логин и пароль, 0600)",
                    upload = Step.Upload(login, loginBody(user, password).toByteArray(), 384), rollback = "rm -f $login"),
                Step("ag-tls-body", "Записать параметры шифрования DNS (DoH на $httpsPort, DoT на $dotPort, домен $domain; файл 0600)",
                    upload = Step.Upload(body, tlsBody(domain, d, httpsPort, dotPort).toByteArray(), 384), rollback = "rm -f $body"),
                Step("ag-tls-configure", "Включить шифрование DNS: DoH https://$domain:$httpsPort/dns-query, DoT $domain:$dotPort",
                    // не подтвердилось — тут же вернуть «без шифрования» и завершить шаг ошибкой (откат более ранних шагов — установщиком)
                    "${tlsApplyCommand(body, login, cookies)} || { $off; exit 1; }",
                    failHint = "AdGuard Home не приняла сертификат (порт $httpsPort/$dotPort занят?) — шифрование DNS выключено, панель работает по прежней схеме"),
            ) + listOfNotNull(ServerOps.openPortStep(firewall, "$httpsPort/tcp"), ServerOps.openPortStep(firewall, "$dotPort/tcp")).mapIndexed { i, s ->
                Step("ag-fw-tls-$i", s.title, s.command, rollback = s.rollback)
            }
    }

    /**
     * Вход (`/control/login`, cookie-файл 0600) и `POST /control/tls/configure` с телом из файла; оба файла снимаются.
     * Код возврата — 0 только когда панель подтвердила (`valid_cert`, `valid_pair` и `enabled` в теле: при ошибке загрузки
     * она отвечает 200 с `false`).
     */
    private fun tlsApplyCommand(body: String, login: String, cookies: String): String =
        "${WAIT_UP}curl -fsS -m 10 -c $cookies -X POST -H 'Content-Type: application/json' --data-binary @$login http://127.0.0.1:$WEB_PORT/control/login >/dev/null; rm -f $login; " +
            "out=\$(curl -sS -m 30 -b $cookies -X POST -H 'Content-Type: application/json' --data-binary @$body http://127.0.0.1:$WEB_PORT/control/tls/configure 2>&1); rm -f $body $cookies; " +
            "echo \"\$out\" | grep -Eq '\"valid_cert\"\\s*:\\s*true' && echo \"\$out\" | grep -Eq '\"valid_pair\"\\s*:\\s*true' && echo \"\$out\" | grep -Eq '\"enabled\"\\s*:\\s*true'"

    /** Тело `POST /control/tls/configure` (web.go, `tlsConfigSettingsExt`): пути к файлам, домен, порты; без редиректа HTTP→HTTPS. */
    fun tlsBody(domain: String, certDir: String, httpsPort: Int = HTTPS_PORT, dotPort: Int = DOT_PORT): String = JSONObject()
        .put("enabled", true).put("certificate_path", "$certDir/fullchain.pem").put("private_key_path", "$certDir/privkey.pem")
        .put("server_name", domain).put("port_https", httpsPort).put("port_dns_over_tls", dotPort).put("port_dns_over_quic", 0)
        .put("port_dnscrypt", 0).put("force_https", false).put("certificate_chain", "").put("private_key", "").toString()

    /** Аргументы, которые `-s install` записывает в службу: версия не меняется сама, сайт — только петля сервера, данные — в [DIR]. */
    fun serviceArgs() = "--no-check-update --web-addr 127.0.0.1:$WEB_PORT -w $DIR"

    fun restartCommand() = "systemctl restart $SERVICE && sleep 2 && systemctl is-active $SERVICE"

    /**
     * Удаление и откат: служба снимается штатной командой, каталог программы (настройки и база — копия делается отдельным
     * шагом до удаления), метка; слушатель systemd-resolved возвращается.
     */
    fun uninstallCommand(): String = "systemctl disable --now $SERVICE >/dev/null 2>&1; " +
        "if [ -x $BIN ]; then cd $DIR && ./$SERVICE -s uninstall >/dev/null 2>&1; fi; " +
        "rm -f /etc/systemd/system/$SERVICE.service /etc/init.d/$SERVICE; systemctl daemon-reload; " +
        RESTORE_RESOLVED + "rm -rf $DIR $UNPACK; rm -f $TGZ $BODY_TMP $LOGIN_TMP $LOG $MARK; true"

    /**
     * Удаление и откат (0.8.7): сертификат на домен, выпущенный Hydra, снимается вместе с панелью — запись acme.sh и файлы
     * ([PanelCert.revokeCommand]); чужие сертификаты и другие записи acme.sh (например, 3x-ui) не трогаются.
     * «Свой домен» ([AdGuardTls]) убирает таймер продления и памятку $TLS_STATE; ключи лежат в [AdGuardTls.ACME_DIR] внутри [DIR].
     */
    fun uninstallCommand(fqdn: String): String = uninstallCommand() +
        (PanelCert.revokeCommand(PanelKind.ADGUARD, fqdn)?.let { "; $it" } ?: "") +
        "; systemctl disable --now ${AdGuardTls.TIMER}.timer >/dev/null 2>&1; " +
        "rm -f /etc/systemd/system/${AdGuardTls.TIMER}.service /etc/systemd/system/${AdGuardTls.TIMER}.timer $TLS_STATE; true"

    fun uninstallSteps(fqdn: String = ""): List<Step> = listOf(
        Step("ag-backup", "Сохранить копию настроек AdGuard Home в ${ServerOps.BACKUP_DIR}", backupCommand()),
        Step("ag-remove", "Удалить AdGuard Home (службу, программу, настройки" + (if (fqdn.isNotBlank()) ", сертификат $fqdn" else "") + ")",
            "${uninstallCommand(fqdn)}; test ! -e $DIR && [ ! -e /etc/systemd/system/$SERVICE.service ]",
            failHint = "AdGuard Home удалить не удалось — повторите или очистите сервер"),
    ) + (if (fqdn.isBlank()) DNS_PORTS else DNS_PORTS + TLS_PORTS)  // 443/853 открывались только с доменом — без него план удаления прежний
        .mapIndexed { i, port -> Step("ag-fw-$i", "Закрыть порт $port, если его открывала Hydra", ServerOps.closePortCommand(port)) }

    /** Ждать, пока панель ответит после запуска: `401` — работает и требует входа, `200` — отвечает. */
    const val WAIT_UP = "for i in \$(seq 1 20); do c=\$(curl -s -o /dev/null -w '%{http_code}' -m 3 http://127.0.0.1:$WEB_PORT/control/status); case \$c in 200|401) break;; esac; sleep 1; done; "

    /** Копия состояния: `AdGuardHome.yaml` + `data/` архивом `adguard-<дата>-<время>.tgz`; код `tar` и содержимое архива проверяются.
     *  Настроен «Свой домен» ([AdGuardTls]) — в архив попадает и каталог `acme/` (сертификат, ключи ACME, сценарий продления). */
    fun backupCommand(): String {
        // код tar проверяется явно (0.8.7, аудит): при сбое (нет места, файл исчез при чтении) архив с одним AdGuardHome.yaml
        // мог сойти за копию — восстановление из него потеряло бы data/
        return "mkdir -p ${ServerOps.BACKUP_DIR} && chmod 700 ${ServerOps.BACKUP_DIR}; if [ ! -f $CONFIG ]; then echo 'нет настроек — копии не нужно'; exit 0; fi; " +
            "t=${ServerOps.BACKUP_DIR}/adguard-\$(date +%Y%m%d-%H%M%S).tgz; " +      // имя — один раз: три отдельных $(date) дали бы разные имена на границе секунды
            "tls=; [ -d ${AdGuardTls.ACME_DIR} ] && tls=acme; " +
            "tar -czf \$t -C $DIR AdGuardHome.yaml data \$tls 2>/dev/null; rc=\$?; chmod 600 \$t; " +
            "if [ \$rc -eq 0 ] && tar -tzf \$t 2>/dev/null | grep -qx AdGuardHome.yaml; then echo \"копия AdGuard Home: \$t\"; else rm -f \$t; echo 'ОШИБКА: копия AdGuard Home не создана'; exit 1; fi"
    }
}
