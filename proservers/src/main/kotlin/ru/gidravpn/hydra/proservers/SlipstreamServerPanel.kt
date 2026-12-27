package ru.gidravpn.hydra.proservers

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.SlipstreamArgs
import ru.gidravpn.hydra.data.subscription.SlipstreamLink

/**
 * Сервер Slipstream на своём VPS для «Моих серверов» (0.8.6). Туннель переносит каждое TCP-соединение клиента в один
 * адрес на сервере — поэтому рядом ставится SOCKS5-сервер (microsocks, только `127.0.0.1`), через который клиент
 * выходит в интернет куда угодно.
 *
 * Что ставится и откуда (всё закреплено, SHA-256 сверяется до первого запуска — [ScriptPins]):
 *  - `slipstream-server` v0.1.1 — готовый бинарник из релиза апстрима (amd64, arm64), клиент его не проверяет;
 *  - microsocks — собирается на сервере из архива исходников закреплённого коммита (нужны gcc и make);
 *  - сертификат — самоподписанный, выпускается на сервере (`/etc/hydra/slipstream`, ключ 0600).
 *
 * Службы: `microsocks` (от `nobody`) и `slipstream` (DNS-слушатель `0.0.0.0:53/udp`). Порт 53/udp открывается в
 * файрволе только по желанию пользователя; на Ubuntu слушатель systemd-resolved (`127.0.0.53:53`) отключается,
 * иначе сервер не может занять порт.
 *
 * Домен пользователь указывает сам: у регистратора или в DNS-зоне нужно назначить этот сервер авторитетным NS
 * для домена (`@ IN NS ns.<домен>.`, `ns IN A <ip сервера>`); Hydra проверяет DNS-зону только формально.
 *
 * Клиент сертификат не проверяет и авторизации не знает: туннелем пользуется любой, кому известны домен и адрес.
 */
data class SlipstreamServerSpec(
    /** Домен туннеля (нижний регистр, ≥ 2 меток, без завершающей точки): авторитетный NS указывает на этот сервер. */
    val domain: String,
    /** Порт SOCKS5 (microsocks) на петле сервера: 1024..65535, не 53. */
    val socksPort: Int = DEFAULT_SOCKS_PORT,
) {
    fun toJson(): JSONObject = JSONObject().put("v", 1).put("domain", domain).put("socksPort", socksPort)

    companion object {
        const val DEFAULT_SOCKS_PORT = 5201
        const val DNS_PORT = SlipstreamArgs.DNS_PORT

        /** Проверенная запись; [IllegalArgumentException] — домен или порт не годятся (текст показывается пользователю). */
        fun create(domain: String, socksPort: Int = DEFAULT_SOCKS_PORT): SlipstreamServerSpec {
            val d = domain.trim().lowercase().removeSuffix(".")
            require(SlipstreamLink.validDomain(d)) { "Укажите домен, для которого сервер станет авторитетным NS: например, tunnel.example.com (маленькие латинские буквы, цифры и дефисы)" }
            require(socksPort in 1024..65535 && socksPort != DNS_PORT) { "Порт SOCKS5 на сервере — число от 1024 до 65535, кроме 53" }
            return SlipstreamServerSpec(d, socksPort)
        }

        /** null — домен или порт испорчены (запись старой версии или чужая). */
        fun fromJson(o: JSONObject): SlipstreamServerSpec? = runCatching { create(o.optString("domain"), o.optInt("socksPort", DEFAULT_SOCKS_PORT)) }.getOrNull()
    }
}

object SlipstreamServerPanel {
    const val REPO = "EndPositive/slipstream"
    /** Выпуск апстрима: тот же, что у встроенного клиента (`desktop/build.gradle.kts`). */
    const val VERSION = "v0.1.1"
    /** Репозиторий и коммит microsocks (rofl0r/microsocks v1.0.5): исходники собираются на сервере. */
    const val MICROSOCKS_REPO = "rofl0r/microsocks"
    const val MICROSOCKS_REF = "98421a21c4adc4c77c0cf3a5d650cc28ad3e0107"
    const val MICROSOCKS_ARCHIVE = "microsocks-$MICROSOCKS_REF.tar.gz"

    const val SERVICE = "slipstream"
    const val SOCKS_SERVICE = "microsocks"
    const val BIN = "/usr/local/bin/slipstream-server"
    const val SOCKS_BIN = "/usr/local/bin/microsocks"
    const val CONFIG_DIR = "${ServerOps.STATE_DIR}/slipstream"
    const val CERT = "$CONFIG_DIR/cert.pem"
    const val KEY = "$CONFIG_DIR/key.pem"
    /** Копия записи на сервере: по ней другое устройство берёт сервер под управление. */
    const val STATE = "${ServerOps.STATE_DIR}/slipstream.json"
    /** Метка «поставила Hydra» — по ней запись узнаёт другое устройство и её снимает очистка сервера. */
    const val MARK = "${ServerOps.STATE_DIR}/slipstream.installed"
    /** Порт, который открывается в файрволе по желанию пользователя. */
    const val DNS_PORT = "53/udp"
    /** Отключение слушателя systemd-resolved (`127.0.0.53:53`), мешающего занять 53/udp на Ubuntu. */
    const val RESOLVED_CONF = "/etc/systemd/resolved.conf.d/hydra-slipstream.conf"
    /** Метка: Hydra перевела `/etc/resolv.conf` с отключённого stub-слушателя на настоящий список DNS — удаление вернёт как было. */
    const val RESOLV_MARK = "$CONFIG_DIR/resolv.conf.relinked"
    /** Куда показывает `/etc/resolv.conf` на Ubuntu по умолчанию (перестаёт работать без stub-слушателя). */
    const val RESOLV_STUB = "stub-resolv.conf"

    private const val SERVER_TMP = "/tmp/.hydra-slipstream-server"
    private const val MICROSOCKS_TGZ = "/tmp/.hydra-microsocks.tar.gz"
    private const val BUILD_DIR = "/tmp/.hydra-microsocks-src"

    /** Архитектуры, под которые апстрим публикует сервер. */
    val ARCHS = setOf("amd64", "arm64")

    /** Имя файла релиза: `arch` — так, как её печатает `uname -m` на сервере (amd64 → актив `x86_64`, arm64 → `arm64`). */
    fun binaryName(arch: String) = "slipstream-server-$VERSION-linux-${if (arch == "amd64") "x86_64" else arch}"

    fun releaseUrl(arch: String) = "https://github.com/$REPO/releases/download/$VERSION/${binaryName(arch)}"

    /** Хеш сервера апстрима — общая таблица [ScriptPins]. */
    fun pinnedSha256(arch: String): String? = ScriptPins.sha256(REPO, VERSION, binaryName(arch))

    fun microsocksUrl() = "https://github.com/$MICROSOCKS_REPO/archive/$MICROSOCKS_REF.tar.gz"

    /** Хеш архива исходников microsocks — общая таблица [ScriptPins]. */
    fun microsocksSha256(): String? = ScriptPins.sha256(MICROSOCKS_REPO, MICROSOCKS_REF, MICROSOCKS_ARCHIVE)

    /** Адрес сервера Slipstream в записи и в ссылке: сам сервер (клиент может идти и через публичный резолвер). */
    fun serverResolver(host: String) = linkHostFor(host.removeSurrounding("[", "]")) + ":${SlipstreamServerSpec.DNS_PORT}"

    private fun linkHostFor(h: String) = if (':' in h) "[$h]" else h

    /** Ссылка подключения для «Серверов»: прямое соединение с сервером (`bbr` — быстрее прямого соединения у апстрима). */
    fun clientLink(name: String, host: String, spec: SlipstreamServerSpec): String? = SlipstreamLink.build(ServerProfile(
        name = name, protocolId = Protocol.SLIPSTREAM.id, address = host, port = SlipstreamServerSpec.DNS_PORT,
        uuidOrPassword = spec.domain, transport = SlipstreamLink.TRANSPORT,
        extra = org.json.JSONObject().put("cc", "bbr").put("socks", spec.socksPort).toString(),
    ))

    /** Проверка перед запуском: без закреплённых хешей установка не начинается. */
    fun requirePins(arch: String) {
        require(arch in ARCHS) { "Сервер Slipstream собирается только для ${ARCHS.joinToString(", ")}, а на сервере $arch" }
        require(pinnedSha256(arch) != null) { "binary SHA-256 not configured: ${binaryName(arch)} не закреплён в ScriptPins ($REPO@$VERSION)" }
        require(microsocksSha256() != null) { "source SHA-256 not configured: $MICROSOCKS_ARCHIVE не закреплён в ScriptPins ($MICROSOCKS_REPO@$MICROSOCKS_REF)" }
    }

    /** unit-файл SOCKS5-сервера: только петля, без авторизации, от непривилегированного пользователя. */
    fun socksUnit(port: Int) = "[Unit]\nDescription=SOCKS5 for Slipstream (Hydra)\nAfter=network.target\n\n" +
        "[Service]\nExecStart=$SOCKS_BIN -i 127.0.0.1 -p $port\nUser=nobody\nRestart=on-failure\n" +
        "NoNewPrivileges=yes\nProtectSystem=strict\nProtectHome=yes\n\n[Install]\nWantedBy=multi-user.target\n"

    /** unit-файл сервера: DNS 0.0.0.0:53 → SOCKS5 на петле. */
    fun serverUnit(spec: SlipstreamServerSpec) = "[Unit]\nDescription=Slipstream server (Hydra)\nAfter=network.target $SOCKS_SERVICE.service\n" +
        "Requires=$SOCKS_SERVICE.service\n\n[Service]\nExecStart=$BIN ${SlipstreamArgs.serverArgs(spec.domain, spec.socksPort, CERT, KEY).joinToString(" ")}\n" +
        "Restart=on-failure\nNoNewPrivileges=yes\nProtectSystem=strict\nProtectHome=yes\nPrivateTmp=yes\n\n[Install]\nWantedBy=multi-user.target\n"

    /**
     * Порядок (0.8.6): система → процессор → инструменты → бинарник (скачать, сверить SHA-256, и только потом первый
     * запуск) → исходники microsocks (скачать, сверить SHA-256, собрать) → сертификат → службы → файрвол → копия записи → метка.
     */
    fun installSteps(arch: String, sshPort: Int, firewall: String, spec: SlipstreamServerSpec): List<Step> {
        requirePins(arch)
        require(sshPort in 1..65535) { "Неверный порт SSH" }
        require(spec.socksPort != sshPort) { "Порт SOCKS5 (${spec.socksPort}) совпадает с портом SSH — выберите другой" }
        val serverSha = pinnedSha256(arch)!!
        val microsocksSha = microsocksSha256()!!
        return listOf(
            Step("slip-os", "Проверить систему: нужен root, systemd и Debian, Ubuntu, RHEL-семейство или Arch",
                ". /etc/os-release 2>/dev/null && [ \"\$(id -u)\" = 0 ] && command -v systemctl >/dev/null && " +
                    "case \"\$ID\" in ubuntu|debian|linuxmint|pop|centos|rhel|rocky|almalinux|oracle|ol|fedora|arch|manjaro|endeavouros) exit 0;; *) exit 1;; esac",
                failHint = "Сервер Slipstream ставится от имени root на Debian, Ubuntu, CentOS/RHEL (Rocky, Alma), Fedora или Arch " +
                    "с systemd — на другой системе установка не начнётся"),
            Step("slip-arch", "Проверить процессор: сборка есть для amd64 и arm64", "echo '${Installer.shq(arch)}' | grep -qxE 'amd64|arm64'",
                failHint = "Для процессора $arch сборки сервера Slipstream нет (есть amd64 и arm64)"),
            Step("slip-exists", "Проверить, что Slipstream на сервере ещё не установлен", "test ! -e $BIN && test ! -e /etc/systemd/system/$SERVICE.service",
                failHint = "На сервере уже стоит Slipstream — удалите его из «Моих серверов» или выберите другой сервер"),
            Step("slip-tools", "Поставить инструменты установки (curl, gcc, make, openssl)",
                ". /etc/os-release; export DEBIAN_FRONTEND=noninteractive; " +
                    "case \"\$ID\" in ubuntu|debian|linuxmint|pop) apt-get update -q >/dev/null 2>&1; " +
                    "apt-get -o DPkg::Lock::Timeout=120 install -y -q curl gcc make openssl >/dev/null 2>&1;; " +
                    "centos|rhel|rocky|almalinux|oracle|fedora) if command -v dnf >/dev/null; then dnf install -y -q curl gcc make openssl >/dev/null 2>&1; " +
                    "else yum install -y -q curl gcc make openssl >/dev/null 2>&1; fi;; " +
                    "arch|manjaro|endeavouros) pacman -Sy --noconfirm --needed curl gcc make openssl >/dev/null 2>&1;; esac; " +
                    "command -v curl >/dev/null && command -v gcc >/dev/null && command -v make >/dev/null && command -v openssl >/dev/null",
                failHint = "Не удалось поставить curl, gcc, make и openssl — проверьте, что сервер выходит в интернет"),
            Step("slip-fetch-server", "Загрузить сервер Slipstream $VERSION ($arch) из релиза апстрима и сверить SHA-256",
                "curl -fL -m 600 --retry 3 -o $SERVER_TMP ${Installer.shq(releaseUrl(arch))} && " +
                    "[ \"\$(sha256sum $SERVER_TMP | cut -d' ' -f1)\" = '$serverSha' ]",
                rollback = "rm -f $SERVER_TMP", failHint = "Не удалось скачать сервер Slipstream $VERSION ($arch) с GitHub или его SHA-256 не совпал с проверенным"),
            // Первый запуск бинарника — только после сверки хеша (предыдущий шаг).
            Step("slip-install-server", "Установить сервер Slipstream и проверить, что он запускается на этом сервере",
                "chmod 755 $SERVER_TMP && mv -f $SERVER_TMP $BIN || exit 1; $BIN --help >/dev/null 2>&1; rc=\$?; [ \$rc -lt 126 ]",
                rollback = "rm -f $SERVER_TMP $BIN", failHint = "Бинарник slipstream-server не запускается на этом сервере (нужны libcrypto.so.3 и glibc; другая архитектура?)"),
            Step("slip-fetch-microsocks", "Загрузить исходники microsocks с закреплённого коммита и сверить SHA-256",
                "curl -fsSL -m 120 --retry 3 -o $MICROSOCKS_TGZ ${Installer.shq(microsocksUrl())} && " +
                    "[ \"\$(sha256sum $MICROSOCKS_TGZ | cut -d' ' -f1)\" = '$microsocksSha' ]",
                rollback = "rm -f $MICROSOCKS_TGZ", failHint = "Не удалось скачать исходники microsocks с GitHub или их SHA-256 не совпал с проверенным"),
            Step("slip-build-microsocks", "Собрать microsocks (SOCKS5-сервер только для петли)",
                "rm -rf $BUILD_DIR && mkdir -p $BUILD_DIR && tar -xzf $MICROSOCKS_TGZ -C $BUILD_DIR --strip-components=1 && rm -f $MICROSOCKS_TGZ && " +
                    "(cd $BUILD_DIR && make >/dev/null 2>&1) && test -x $BUILD_DIR/microsocks && install -m 755 $BUILD_DIR/microsocks $SOCKS_BIN && rm -rf $BUILD_DIR",
                rollback = "rm -rf $BUILD_DIR $MICROSOCKS_TGZ $SOCKS_BIN", failHint = "Не удалось собрать microsocks (нужны gcc и make)"),
            Step("slip-cert", "Выпустить самоподписанный сертификат сервера (ключ 0600; клиент его не проверяет)",
                "umask 077; mkdir -p $CONFIG_DIR && chmod 700 $CONFIG_DIR && " +
                    "openssl req -x509 -newkey rsa:2048 -sha256 -days 3650 -nodes -subj /CN=${spec.domain} -out $CERT -keyout $KEY && chmod 600 $KEY",
                rollback = "rm -rf $CONFIG_DIR", failHint = "Не удалось выпустить сертификат (openssl)"),
            Step("slip-units", "Записать службы microsocks и slipstream",
                "printf '%s' ${Installer.shq(socksUnit(spec.socksPort))} > /etc/systemd/system/$SOCKS_SERVICE.service && " +
                    "printf '%s' ${Installer.shq(serverUnit(spec))} > /etc/systemd/system/$SERVICE.service && chmod 644 /etc/systemd/system/$SOCKS_SERVICE.service /etc/systemd/system/$SERVICE.service",
                rollback = "rm -f /etc/systemd/system/$SOCKS_SERVICE.service /etc/systemd/system/$SERVICE.service; systemctl daemon-reload",
                failHint = "Не удалось записать файлы служб"),
            Step("slip-socks", "Запустить SOCKS5-сервер на 127.0.0.1:${spec.socksPort}",
                "systemctl daemon-reload && systemctl enable --now $SOCKS_SERVICE >/dev/null 2>&1; sleep 1; systemctl is-active $SOCKS_SERVICE && " +
                    "ss -ltnH 2>/dev/null | grep -q '127.0.0.1:${spec.socksPort} '",
                rollback = uninstallCommand(), failHint = "Служба microsocks не запускается (journalctl -u $SOCKS_SERVICE)"),
            Step("slip-resolved", "Освободить порт 53/udp (отключить DNS-слушатель systemd-resolved, если он есть)",
                // Без stub-слушателя 127.0.0.53 ссылка /etc/resolv.conf → stub-resolv.conf остаётся висящей: сервер перестал бы
                // разрешать имена. Поэтому /etc/resolv.conf переводится на настоящий список DNS (метка — для удаления).
                "if systemctl is-active systemd-resolved >/dev/null 2>&1; then mkdir -p ${RESOLVED_CONF.substringBeforeLast('/')} && " +
                    "printf '[Resolve]\\nDNSStubListener=no\\n' > $RESOLVED_CONF && systemctl try-restart systemd-resolved >/dev/null 2>&1; sleep 1; fi; " +
                    "if [ -L /etc/resolv.conf ] && readlink /etc/resolv.conf | grep -q '$RESOLV_STUB'; then " +
                    "ln -sf ../run/systemd/resolve/resolv.conf /etc/resolv.conf && touch $RESOLV_MARK; fi; " +
                    "! ss -lunH 2>/dev/null | grep -qE '[:.]53 '",
                failHint = "Порт 53/udp занят другой программой (dnsmasq, bind, другой DNS-сервер) — освободите его и повторите"),
            Step("slip-service", "Запустить сервер Slipstream: DNS 0.0.0.0:53/udp, домен ${spec.domain}",
                "systemctl enable --now $SERVICE >/dev/null 2>&1; sleep 2; systemctl is-active $SERVICE && ss -lunH 2>/dev/null | grep -qE '[:.]53 '",
                rollback = uninstallCommand(), failHint = "Служба slipstream не запускается (journalctl -u $SERVICE)"),
        ) + listOfNotNull(ServerOps.openPortStep(firewall, DNS_PORT)?.let { s ->
            Step("slip-fw", s.title, s.command, rollback = s.rollback)
        }) + listOf(
            Step("slip-dir", "Каталог настроек Hydra на сервере", "mkdir -p ${ServerOps.STATE_DIR} && chmod 700 ${ServerOps.STATE_DIR}"),
            Step("slip-state", "Сохранить копию настроек на сервере (только для root)",
                upload = Step.Upload(STATE, spec.toJson().toString(2).toByteArray(), 384)),
            Step("slip-mark", "Отметить, что сервер Slipstream поставила Hydra",
                "touch $MARK"),
        )
    }

    fun restartCommand() = "systemctl restart $SOCKS_SERVICE; systemctl restart $SERVICE && systemctl is-active $SERVICE"

    /** Откат и удаление: службы, бинарники, сертификат, копия записи, метка; слушатель systemd-resolved возвращается. */
    fun uninstallCommand(): String = "systemctl disable --now $SERVICE >/dev/null 2>&1; systemctl disable --now $SOCKS_SERVICE >/dev/null 2>&1; " +
        "rm -f /etc/systemd/system/$SERVICE.service /etc/systemd/system/$SOCKS_SERVICE.service; systemctl daemon-reload; " +
        "pkill -x slipstream-server 2>/dev/null; pkill -x microsocks 2>/dev/null; rm -f $BIN $SOCKS_BIN; " +
        // Слушатель systemd-resolved возвращается; /etc/resolv.conf — назад на stub-ссылку, если её меняла Hydra (по метке).
        "if [ -f $RESOLVED_CONF ]; then rm -f $RESOLVED_CONF; if [ -f $RESOLV_MARK ]; then rm -f $RESOLV_MARK; " +
        "ln -sf ../run/systemd/resolve/$RESOLV_STUB /etc/resolv.conf; fi; systemctl try-restart systemd-resolved >/dev/null 2>&1; fi; " +
        "rm -f $MARK $STATE; rm -rf $CONFIG_DIR $BUILD_DIR; rm -f $SERVER_TMP $MICROSOCKS_TGZ; true"

    fun uninstallSteps(): List<Step> = listOf(
        Step("slip-remove", "Удалить сервер Slipstream (службы, бинарники, сертификат и настройки)",
            "${uninstallCommand()}; test ! -e $BIN && test ! -e $SOCKS_BIN",
            failHint = "Сервер Slipstream удалить не удалось — повторите или очистите сервер"),
        Step("slip-fw-close", "Закрыть порт $DNS_PORT, если его открывала Hydra", ServerOps.closePortCommand(DNS_PORT)),
    )
}
