package ru.gidravpn.hydra.servers

/**
 * Hiddify-Manager v14.2.0 (github.com/hiddify/Hiddify-Manager, 0.8.6): панель и её службы. Ставится официальным выпуском:
 * архив `hiddify-manager.zip` закреплённого тега сверяется по SHA-256 ([ScriptPins]), распаковывается в [HOME], затем
 * `scripts/install.sh --no-gui` (несколько минут).
 *
 * Сверено с репозиторием апстрима на теге v14.2.0 (живой установки не было): установщик работает только на Ubuntu 22+
 * (`apt-get`, `lsb_release`) — на другой системе Hydra отказывает до того, что-либо менять; статус — `systemctl is-active
 * hiddify-panel` и `scripts/status.sh`; перезапуск — `scripts/restart.sh`; удаление — `scripts/uninstall.sh` (без purge:
 * останавливает и выключает службы менеджера), затем снимаются его каталог и системные файлы.
 *
 * Чего здесь нет и почему: публичный REST API для пользователей, подключений, нод, входа на сайт и резервного копирования не
 * проверен, поэтому Hydra его не вызывает — в [OtherPanelUsers], [OtherPanelConnections], [PanelNodes] и [PanelBackups] вид
 * HIDDIFY честно «не поддерживается». Адрес сайта панели содержит секретный путь: его печатает `hiddify admin`, Hydra только
 * читает вывод ([adminUrl]). Автообновление выключается командой панели, чтобы закреплённая версия не менялась сама.
 */
object HiddifyPanel {
    const val TAG = "v14.2.0"
    const val REPO = "hiddify/Hiddify-Manager"
    /** Имя файла выпуска — третий элемент ключа закрепления в [ScriptPins]: `репозиторий@тег/файл`. */
    const val FILE = "hiddify-manager.zip"
    const val HOME = "/opt/hiddify-manager"
    const val SERVICE = "hiddify-panel"
    /** SHA-256 архива выпуска v14.2.0 — то же значение, что в таблице [ScriptPins]. */
    const val ZIP_SHA256 = "31dccba1a6e086d470d1292a85507cdc531672d37b18ac6c756048216a0714fc"
    /** Метка «поставила Hydra» — по ней запись панели узнаёт другое устройство и её снимает очистка сервера. */
    const val MARK = "${ServerOps.STATE_DIR}/hiddify.installed"
    private const val ZIP = "/tmp/.hydra-hiddify-manager.zip"
    private const val LOG = "/tmp/.hydra-hiddify-install.log"
    private const val APT = "DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=120"

    /**
     * Команда панели. Где установщик кладёт `hiddify-panel-cli`, не проверено, — binary ищется в каталоге менеджера,
     * а не по угаданному пути.
     */
    private const val CLI = "p=\$(find $HOME -maxdepth 4 -type f -name hiddify-panel-cli 2>/dev/null | head -n 1); " +
        "[ -n \"\$p\" ] && export PATH=\"\$(dirname \"\$p\"):\$PATH\" && hiddify-panel-cli"

    fun releaseUrl(tag: String = TAG) = "https://github.com/$REPO/releases/download/$tag/$FILE"

    /** Хеш закреплённого выпуска — общая таблица [ScriptPins] (тот же ключ, что у скриптов остальных панелей). */
    fun pinnedSha256(): String? = ScriptPins.sha256(REPO, TAG, FILE)

    /**
     * Адрес сайта панели из вывода `hiddify admin`. Берётся первый `https://`, иначе первый `http://`; null — адреса нет.
     * Никаких запросов к панели Hydra не делает.
     */
    fun adminUrl(output: String): String? {
        val clean = { r: Regex -> r.find(output)?.value?.trimEnd('.', ',', ';', ')', ']') }
        return clean(Regex("""https://[^\s"'<>]+""")) ?: clean(Regex("""http://[^\s"'<>]+"""))
    }

    /** Файлы менеджера вне [HOME] (создаёт установщик); убираются после `uninstall.sh`. */
    private fun cleanupCommand() = "rm -rf $HOME /usr/bin/hiddify /etc/bash_completion.d/hiddify /etc/profile.d/hiddify.sh " +
        "/etc/sudoers.d/hiddify /etc/sysctl.d/hiddify.conf /etc/cron.d/hiddify*; rm -f $MARK; true"

    fun installSteps(): List<Step> = listOf(
        Step("hiddify-os", "Проверить систему: Hiddify-Manager ставится только на Ubuntu 22 или новее, от имени root",
            ". /etc/os-release 2>/dev/null && [ \"\$(id -u)\" = 0 ] && [ \"\$ID\" = ubuntu ] && [ \"\${VERSION_ID%%.*}\" -ge 22 ]",
            failHint = "Hiddify-Manager ставится только на Ubuntu 22 или новее — её установщик не работает на Debian, CentOS и " +
                "других системах. Выберите сервер с Ubuntu 22+ или другую панель"),
        Step("hiddify-exists", "Проверить, что Hiddify-Manager ещё не установлен", "test ! -e $HOME",
            failHint = "На сервере уже стоит Hiddify-Manager — удалите его командой «hiddify uninstall» или выберите другой сервер"),
        Step("hiddify-tools", "Поставить инструменты установщика (curl, unzip, lsb-release)",
            "$APT update -q >/dev/null 2>&1; $APT install -y -q curl unzip lsb-release >/dev/null 2>&1; " +
                "command -v curl >/dev/null && command -v unzip >/dev/null && command -v lsb_release >/dev/null",
            failHint = "Не удалось поставить curl, unzip и lsb-release (apt-get) — проверьте, что сервер выходит в интернет"),
        // ту же сверку делает сам установщик: лучше отказаться здесь, чем оборвать установку на середине
        Step("hiddify-os-lsb", "Ещё раз сверить систему тем способом, что и установщик (lsb_release)",
            "[ \"\$(lsb_release -is 2>/dev/null)\" = Ubuntu ] && [ \"\$(lsb_release -rs 2>/dev/null | cut -d. -f1)\" -ge 22 ]",
            failHint = "Установщик Hiddify-Manager поддерживает только Ubuntu 22 или новее"),
        Step("hiddify-fetch", "Загрузить официальный выпуск Hiddify-Manager $TAG и сверить SHA-256",
            "curl -fL -m 900 --retry 3 -o $ZIP ${Installer.shq(releaseUrl())} && sha256sum $ZIP && ${ScriptPins.verify(REPO, TAG, FILE, ZIP)}",
            rollback = "rm -f $ZIP", failHint = "Не удалось скачать выпуск Hiddify-Manager $TAG с GitHub или его SHA-256 не совпал с проверенным"),
        Step("hiddify-unpack", "Распаковать выпуск в $HOME",
            "mkdir -p $HOME && unzip -o -q $ZIP -d $HOME && rm -f $ZIP && test -f $HOME/scripts/install.sh",
            rollback = cleanupCommand(), failHint = "В архиве выпуска нет scripts/install.sh — распаковка не удалась"),
        Step("hiddify-install", "Установить Hiddify-Manager $TAG (несколько минут: панель и её службы)",
            "cd $HOME && bash scripts/install.sh --no-gui < /dev/null > $LOG 2>&1; rc=\$?; " +
                "if [ \$rc -ne 0 ]; then tail -n 15 $LOG; fi; rm -f $LOG; exit \$rc",
            rollback = uninstallCommand(), failHint = "Установка Hiddify-Manager не удалась"),
        Step("hiddify-active", "Проверить службу панели hiddify-panel", "systemctl is-active $SERVICE",
            rollback = uninstallCommand(), failHint = "Служба панели не запустилась (journalctl -u $SERVICE)"),
        Step("hiddify-no-update", "Выключить автообновление панели — версия $TAG закреплена",
            "cd $HOME && $CLI set-setting --key auto_update --val False",
            rollback = uninstallCommand(), failHint = "Не удалось выключить автообновление панели. Без этого закреплённая версия " +
                "могла бы измениться сама, поэтому панель снята — повторите установку"),
        Step("hiddify-mark", "Отметить, что панель поставила Hydra",
            "mkdir -p ${ServerOps.STATE_DIR} && chmod 700 ${ServerOps.STATE_DIR} && touch $MARK"),
    )

    /** Команда, вывод которой содержит адрес сайта панели ([adminUrl]). */
    fun adminCommand() = "cd $HOME && timeout 180 hiddify admin < /dev/null 2>&1; true"

    fun restartCommand() = "cd $HOME && bash scripts/restart.sh < /dev/null >/dev/null 2>&1; systemctl is-active $SERVICE"

    /**
     * `uninstall.sh` (штатное удаление, без purge), затем [cleanupCommand] снимает каталог и системные файлы менеджера.
     * Сбой `uninstall.sh` не маскируется: файлы остаются, удаление можно повторить.
     */
    fun uninstallCommand(): String = "cd $HOME && bash scripts/uninstall.sh < /dev/null >/dev/null 2>&1 || exit \$?; ${cleanupCommand()}"

    /**
     * Копию настроек Hydra не сохраняет: штатная команда резервного копирования панели не проверена, выдумывать её нельзя.
     * Пользователей и настройки нужно выгрузить в самой панели до удаления.
     */
    fun uninstallSteps(): List<Step> = listOf(
        Step("hiddify-remove", "Удалить Hiddify-Manager с сервера (службы, каталог, системные файлы)",
            "${uninstallCommand()}; test ! -e $HOME", failHint = "Hiddify-Manager удалить не удалось — повторите или очистите сервер"),
    )
}
