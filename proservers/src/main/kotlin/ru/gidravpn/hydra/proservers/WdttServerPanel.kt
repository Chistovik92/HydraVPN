package ru.gidravpn.hydra.proservers

import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.WdttLink

/**
 * Сервер WDTT (`wdtt-server`) на своём VPS для «Моих серверов» (0.8.6-b) — своя звезда для клиента WDTT/qWDTT (VK Teams).
 *
 * Что ставится и откуда (всё закреплено, сверяется по SHA-256 до запуска):
 *  - бинарник — `Hydra-wdtt-server-<версия>-<arch>.zip` из релиза Hydra (v[ASSET_VERSION]): CI собирает его из того же
 *    коммита апстрима, что и встроенный клиент ([UPSTREAM_REF], `scripts/build-wdtt-server.sh`); у апстрима готовых
 *    серверных сборок нет. Контрольная сумма — в соседнем файле `.sha256` (как у AmneziaWG);
 *  - установщик — `deploy.sh` апстрима с того же коммита, закреплён в [ScriptPins] (сырой файл с raw.githubusercontent.com).
 *
 * Установщику нужны три файла в /tmp: бинарник, пароль владельца и токен админа. Пароль владельца придумывает Hydra
 * (он же — пароль подключения в ссылке `qwdtt://config`), токен админа генерируется на сервере (`openssl rand`) и
 * остаётся только там — `/etc/wdtt/admin.token`, 0600. Порты: 56000/udp (DTLS), 56000/tcp (API), 56002/tcp (админ).
 * Вывод `WDTT_ADMIN_PIN|sha256/<отпечаток>` и токен Hydra читает после установки и один раз показывает — администрирование
 * (дополнительные доступы, Telegram-бот) идёт в самой панели qWDTT, её admin-API Hydra не вызывает: для `POST
 * /admin/passwords` нужны хэши звонков VK, которых у Hydra нет.
 *
 * Сверено с `deploy.sh` и `server/main.go` на коммите [UPSTREAM_REF] (живой установки не было). Удаление — та же
 * `deploy.sh uninstall` (скрипт остаётся на сервере в /root/.hydra-wdtt-deploy.sh), затем снимаются каталог `/etc/wdtt`
 * и метка; если скрипта нет — встроенная команда без чистки правил iptables.
 */
object WdttServerPanel {
    /** Коммит апстрима SpaceNeuroX/proxy-turn-vk-android (v1.5.1): тот же, что у клиента и у сборки `wdtt-server`. */
    const val UPSTREAM_REF = "81179e5476d5a761872479383e82a7404f64beb0"
    const val REPO = "SpaceNeuroX/proxy-turn-vk-android"
    /** Путь установщика в репозитории апстрима — третий элемент ключа закрепления в [ScriptPins]. */
    const val SCRIPT = "app/src/main/assets/deploy.sh"
    const val SCRIPT_URL = "https://raw.githubusercontent.com/$REPO/$UPSTREAM_REF/$SCRIPT"
    /**
     * Релиз Hydra, из которого сервер качает бинарник: там впервые лежат `Hydra-wdtt-server-…`. Перенимается вместе
     * с версией приложения при следующем крупном выпуске; проверка целостности — по `.sha256` рядом с архивом.
     */
    const val ASSET_VERSION = "0.8.6-b"
    const val SERVICE = "wdtt"
    const val BIN = "/usr/local/bin/wdtt-server"
    const val CONFIG_DIR = "/etc/wdtt"
    /** DTLS (клиенты), API и админ-панель. WG-порт 56001/udp слушает только петлю — наружу его не открываем. */
    val PORTS = listOf("56000/udp", "56000/tcp", "56002/tcp")
    const val ADMIN_PORT = 56002
    /** Пароль-заглушка в плане до запуска (настоящий придумывается в момент установки и в план не попадает). */
    const val PREVIEW_PASSWORD = "generated-at-install"
    /** Метка «поставила Hydra» — по ней запись узнаёт другое устройство и её снимает очистка сервера. */
    const val MARK = "${ServerOps.STATE_DIR}/wdtt.installed"
    /** Проверенный установщик остаётся здесь для `uninstall` (0700; убирается очисткой сервера вместе с `/root/.hydra-*`). */
    const val DEPLOY = "/root/.hydra-wdtt-deploy.sh"
    private const val ZIP = "/tmp/.hydra-wdtt-server.zip"
    private const val UNPACK = "/tmp/.hydra-wdtt-unpack"
    private const val BIN_TMP = "/tmp/wdtt-server"
    private const val PASSWORD_TMP = "/tmp/wdtt-main.password"
    private const val TOKEN_TMP = "/tmp/wdtt-admin.token"
    private const val LOG = "/tmp/.hydra-wdtt-install.log"

    /** Архитектуры, под которые CI собирает `wdtt-server`. */
    val ARCHS = setOf("amd64", "arm64")

    fun releaseUrl(arch: String) = "https://github.com/${AwgBundleLoader.REPO}/releases/download/v$ASSET_VERSION/Hydra-wdtt-server-$ASSET_VERSION-$arch.zip"

    /** Хеш закреплённого установщика — общая таблица [ScriptPins]. */
    fun pinnedSha256(): String? = ScriptPins.sha256(REPO, UPSTREAM_REF, SCRIPT)

    /** Пароль владельца (он же пароль подключения): 40 hex-символов, без пробелов и кавычек — безопасен для файла и ссылки. */
    fun newPassword(rnd: java.security.SecureRandom = java.security.SecureRandom()): String =
        ByteArray(20).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** Отпечаток сертификата админ-панели из вывода установщика (`WDTT_ADMIN_PIN|sha256/<pin>`); null — строки нет. */
    fun adminPin(output: String): String? = output.lineSequence().map { it.trim() }
        .firstOrNull { it.startsWith("WDTT_ADMIN_PIN|") }?.substringAfter('|')?.takeIf { it.startsWith("sha256/") && it.length > 7 }

    /** Ссылка подключения для «Серверов» — `qwdtt://config` без `hashes` (клиент Hydra авторизуется через VK Teams). */
    fun clientLink(name: String, host: String, password: String): String? = WdttLink.build(ServerProfile(
        name = name, protocolId = Protocol.WDTT.id, address = host, port = WdttLink.DEFAULT_PORT, uuidOrPassword = password, transport = WdttLink.AUTH_MODE,
    ))

    /** Команда после установки: токен админа и отпечаток сертификата (два поля через перевод строки; в журнал не пишутся). */
    fun adminCommand() = "cat $CONFIG_DIR/admin.token 2>/dev/null; echo; " +
        "openssl x509 -in $CONFIG_DIR/admin.crt -outform DER 2>/dev/null | openssl dgst -sha256 -binary | openssl base64 -A; echo"

    /** `токен` и `sha256/<отпечаток>` из вывода [adminCommand]; чего-то нет — null. */
    fun parseAdmin(output: String): Pair<String, String>? {
        val l = output.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val token = l.getOrNull(0)?.takeIf { it.length >= 32 && it.none(Char::isWhitespace) } ?: return null
        val pin = l.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return null
        return token to "sha256/$pin"
    }

    /** Адрес админ-панели qWDTT (самоподписанный сертификат — браузер спросит подтверждение). */
    fun adminUrl(host: String) = "https://${if (':' in host) "[$host]" else host}:$ADMIN_PORT/"

    /** Токен админ-панели и отпечаток сертификата из записи панели (`токен|sha256/<отпечаток>`); чего-то нет — пустая строка. */
    fun adminAccess(p: PanelInstance): Pair<String, String> {
        if ('|' !in p.token) return "" to ""
        return p.token.substringBefore('|') to p.token.substringAfter('|')
    }

    /**
     * Установщик запускается только после проверки всех трёх файлов — иначе он успевает снести прежнюю установку
     * и умереть (`setup_admin_tls`). Поэтому порядок: система → инструменты → бинарник → секреты → скрипт → установка.
     * Без закреплённого хеша `deploy.sh` установка не начинается совсем («installer URL not configured»), а не идёт
     * с непроверенным скриптом.
     */
    fun installSteps(arch: String, sshPort: Int, firewall: String, password: String): List<Step> {
        require(arch in ARCHS) { "WDTT-сервер собирается только для ${ARCHS.joinToString(", ")}, а на сервере $arch" }
        require(sshPort in 1..65535) { "Неверный порт SSH" }
        require(pinnedSha256() != null) { "installer URL not configured: deploy.sh апстрима не закреплён в ScriptPins ($REPO@$UPSTREAM_REF)" }
        return listOf(
            Step("wdtt-os", "Проверить систему: нужен root, systemd и Debian, Ubuntu, RHEL-семейство или Arch",
                ". /etc/os-release 2>/dev/null && [ \"\$(id -u)\" = 0 ] && command -v systemctl >/dev/null && " +
                    "case \"\$ID\" in ubuntu|debian|linuxmint|pop|centos|rhel|rocky|almalinux|oracle|fedora|arch|manjaro|endeavouros) exit 0;; *) exit 1;; esac",
                failHint = "Сервер WDTT ставится от имени root на Debian, Ubuntu, CentOS/RHEL (Rocky, Alma), Fedora или Arch " +
                    "с systemd — на другой системе установка не начнётся"),
            Step("wdtt-arch", "Проверить процессор: сборка есть для amd64 и arm64", "echo '${Installer.shq(arch)}' | grep -qxE 'amd64|arm64'",
                failHint = "Для процессора $arch сборки сервера WDTT нет (есть amd64 и arm64)"),
            Step("wdtt-exists", "Проверить, что WDTT на сервере ещё не установлен", "test ! -e $BIN",
                failHint = "На сервере уже стоит wdtt-server — удалите его его же установщиком (`deploy.sh uninstall`) или выберите другой сервер"),
            Step("wdtt-tools", "Поставить инструменты установки (curl, unzip, openssl)",
                ". /etc/os-release; export DEBIAN_FRONTEND=noninteractive; " +
                    "case \"\$ID\" in ubuntu|debian|linuxmint|pop) apt-get update -q >/dev/null 2>&1; " +
                    "apt-get -o DPkg::Lock::Timeout=120 install -y -q curl unzip openssl >/dev/null 2>&1;; " +
                    "centos|rhel|rocky|almalinux|oracle|fedora) if command -v dnf >/dev/null; then dnf install -y -q curl unzip openssl >/dev/null 2>&1; " +
                    "else yum install -y -q curl unzip openssl >/dev/null 2>&1; fi;; " +
                    "arch|manjaro|endeavouros) pacman -Sy --noconfirm --needed curl unzip openssl >/dev/null 2>&1;; esac; " +
                    "command -v curl >/dev/null && command -v unzip >/dev/null && command -v openssl >/dev/null",
                failHint = "Не удалось поставить curl, unzip и openssl — проверьте, что сервер выходит в интернет"),
            Step("wdtt-fetch", "Загрузить сервер WDTT $ASSET_VERSION ($arch) из релиза Hydra и сверить SHA-256",
                "curl -fL -m 600 --retry 3 -o $ZIP ${Installer.shq(releaseUrl(arch))} && " +
                    "curl -fL -m 60 --retry 3 -o $ZIP.sha256 ${Installer.shq(releaseUrl(arch) + ".sha256")} && " +
                    "expected=\$(cut -d' ' -f1 $ZIP.sha256 | tr -d '*') && got=\$(sha256sum $ZIP | cut -d' ' -f1) && " +
                    "[ \${#expected} -eq 64 ] && [ \"\$expected\" = \"\$got\" ]",
                rollback = "rm -f $ZIP $ZIP.sha256", failHint = "Не удалось скачать сервер WDTT $ASSET_VERSION ($arch) с GitHub или его SHA-256 не совпал"),
            Step("wdtt-unpack", "Распаковать бинарник и проверить, что он запускается на этом сервере",
                "rm -rf $UNPACK && mkdir -p $UNPACK && unzip -o -q $ZIP -d $UNPACK && rm -f $ZIP && " +
                    "test -x $UNPACK/wdtt-server && mv -f $UNPACK/wdtt-server $BIN_TMP && rm -rf $UNPACK && chmod 755 $BIN_TMP && " +
                    "$BIN_TMP -h >/dev/null 2>&1; [ \$? -lt 126 ]",
                rollback = "rm -f $BIN_TMP", failHint = "Бинарник wdtt-server не распаковался или не запускается на этом сервере (другая архитектура?)"),
            Step("wdtt-password", "Записать пароль владельца (придуман Hydra; файл 0600)",
                upload = Step.Upload(PASSWORD_TMP, password.toByteArray(), 384), rollback = "rm -f $PASSWORD_TMP"),
            Step("wdtt-token", "Создать токен админ-панели на сервере (остаётся только на нём)",
                "umask 077; openssl rand -hex 32 > $TOKEN_TMP && chmod 600 $TOKEN_TMP && test -s $TOKEN_TMP",
                rollback = "rm -f $PASSWORD_TMP $TOKEN_TMP"),
            Step("wdtt-script", "Загрузить установщик WDTT с закреплённого коммита апстрима и сверить SHA-256",
                "curl -fsSL -m 120 --retry 3 -o $DEPLOY ${Installer.shq(SCRIPT_URL)} && ${ScriptPins.verify(REPO, UPSTREAM_REF, SCRIPT, DEPLOY)} && chmod 700 $DEPLOY",
                rollback = "rm -f $DEPLOY", failHint = "Не удалось скачать установщик WDTT с GitHub или его SHA-256 не совпал с проверенным"),
            Step("wdtt-deploy", "Установить сервер WDTT: служба wdtt, NAT, порты ${PORTS.joinToString(", ")}",
                "WDTT_SSH_PORT=$sshPort bash $DEPLOY install < /dev/null > $LOG 2>&1; rc=\$?; " +
                    "ok=\$(grep -c '^WDTT_DEPLOY_OK' $LOG); tail -n 25 $LOG; rm -f $LOG; [ \$rc -eq 0 ] && [ \"\$ok\" -ge 1 ]",
                rollback = uninstallCommand(), failHint = "Установка сервера WDTT не удалась (журнал: /var/log/wdtt-install.log)"),
            Step("wdtt-active", "Проверить службу wdtt", "systemctl is-active $SERVICE",
                rollback = uninstallCommand(), failHint = "Служба wdtt не запускается (journalctl -u $SERVICE)"),
        ) + PORTS.mapIndexedNotNull { i, port -> ServerOps.openPortStep(firewall, port)?.let { s ->
            Step("wdtt-fw-$i", s.title, s.command, rollback = s.rollback)
        } } + listOf(
            Step("wdtt-mark", "Отметить, что сервер WDTT поставила Hydra",
                "mkdir -p ${ServerOps.STATE_DIR} && chmod 700 ${ServerOps.STATE_DIR} && touch $MARK"),
        )
    }

    fun restartCommand() = "systemctl restart $SERVICE && systemctl is-active $SERVICE"

    /** Встроенное удаление на случай, если установщик на сервере не сохранился: без чистки правил iptables установщика. */
    private const val BUILTIN_REMOVE = "systemctl stop $SERVICE >/dev/null 2>&1; systemctl disable $SERVICE >/dev/null 2>&1; " +
        "rm -f /etc/systemd/system/$SERVICE.service; systemctl daemon-reload; " +
        "ip link show wdtt0 >/dev/null 2>&1 && ip link del wdtt0 2>/dev/null; pkill -x wdtt-server 2>/dev/null; " +
        "rm -f $BIN /etc/sysctl.d/99-wdtt.conf; true"

    /**
     * `deploy.sh uninstall` тем же проверенным скриптом (снимает и его правила iptables), затем — каталог `/etc/wdtt`
     * (пароль владельца, токен, сертификат, база доступов) и сам скрипт. Без скрипта — [BUILTIN_REMOVE].
     */
    fun uninstallCommand(): String = "if [ -f $DEPLOY ]; then bash $DEPLOY uninstall < /dev/null >/dev/null 2>&1 || exit \$?; " +
        "rm -f $DEPLOY; else $BUILTIN_REMOVE; fi; rm -rf $CONFIG_DIR; rm -f $MARK; true"

    fun uninstallSteps(): List<Step> = listOf(
        Step("wdtt-remove", "Удалить сервер WDTT (служба, бинарник, правила NAT, настройки и токены)",
            "${uninstallCommand()}; test ! -e $BIN && [ ! -e /etc/systemd/system/$SERVICE.service ]",
            failHint = "Сервер WDTT удалить не удалось — повторите или очистите сервер"),
    ) + PORTS.mapIndexed { i, port -> Step("wdtt-fw-$i", "Закрыть порт $port, если его открывала Hydra", ServerOps.closePortCommand(port)) }
}
