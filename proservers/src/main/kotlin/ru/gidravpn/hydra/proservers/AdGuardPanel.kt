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
     */
    fun installSteps(arch: String, firewall: String, user: String, password: String, dnsPort: Int = 53): List<Step> {
        require(dnsPort in 1..65535) { "Неверный порт DNS" }
        val fw = if (dnsPort == 53) firewall else "none"
        require(arch in ARCHS) { "AdGuard Home выпускается для ${ARCHS.joinToString(", ")}, а на сервере $arch" }
        val sha = pinnedSha256(arch) ?: throw IllegalArgumentException("archive not configured: архив AdGuard Home $VERSION ($arch) не закреплён в ScriptPins ($REPO@$VERSION)")
        require(password.length >= 16 && password.none { it == '"' || it == '\\' || it.isWhitespace() }) { "Неверный пароль" }
        require(Regex("[a-z0-9]{4,32}").matches(user)) { "Неверный логин" }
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
        } } + listOf(
            Step("ag-mark", "Отметить, что AdGuard Home поставила Hydra",
                "mkdir -p ${ServerOps.STATE_DIR} && chmod 700 ${ServerOps.STATE_DIR} && touch $MARK"),
        )
        return archive
    }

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

    fun uninstallSteps(): List<Step> = listOf(
        Step("ag-backup", "Сохранить копию настроек AdGuard Home в ${ServerOps.BACKUP_DIR}", backupCommand()),
        Step("ag-remove", "Удалить AdGuard Home (службу, программу, настройки)",
            "${uninstallCommand()}; test ! -e $DIR && [ ! -e /etc/systemd/system/$SERVICE.service ]",
            failHint = "AdGuard Home удалить не удалось — повторите или очистите сервер"),
    ) + DNS_PORTS.mapIndexed { i, port -> Step("ag-fw-$i", "Закрыть порт $port, если его открывала Hydra", ServerOps.closePortCommand(port)) }

    /** Ждать, пока панель ответит после запуска: `401` — работает и требует входа, `200` — отвечает. */
    const val WAIT_UP = "for i in \$(seq 1 20); do c=\$(curl -s -o /dev/null -w '%{http_code}' -m 3 http://127.0.0.1:$WEB_PORT/control/status); case \$c in 200|401) break;; esac; sleep 1; done; "

    /** Копия состояния: `AdGuardHome.yaml` + `data/` архивом `adguard-<дата>-<время>.tgz`; код `tar` и содержимое архива проверяются. */
    fun backupCommand(): String {
        // код tar проверяется явно (0.8.7, аудит): при сбое (нет места, файл исчез при чтении) архив с одним AdGuardHome.yaml
        // мог сойти за копию — восстановление из него потеряло бы data/
        return "mkdir -p ${ServerOps.BACKUP_DIR} && chmod 700 ${ServerOps.BACKUP_DIR}; if [ ! -f $CONFIG ]; then echo 'нет настроек — копии не нужно'; exit 0; fi; " +
            "t=${ServerOps.BACKUP_DIR}/adguard-\$(date +%Y%m%d-%H%M%S).tgz; " +      // имя — один раз: три отдельных $(date) дали бы разные имена на границе секунды
            "tar -czf \$t -C $DIR AdGuardHome.yaml data 2>/dev/null; rc=\$?; chmod 600 \$t; " +
            "if [ \$rc -eq 0 ] && tar -tzf \$t 2>/dev/null | grep -qx AdGuardHome.yaml; then echo \"копия AdGuard Home: \$t\"; else rm -f \$t; echo 'ОШИБКА: копия AdGuard Home не создана'; exit 1; fi"
    }
}
