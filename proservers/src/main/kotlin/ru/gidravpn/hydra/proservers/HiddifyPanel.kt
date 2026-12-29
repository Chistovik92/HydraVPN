package ru.gidravpn.hydra.proservers

import org.json.JSONObject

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
 * Чего здесь нет и почему: публичный REST API для пользователей и подключений не проверен, поэтому Hydra его не вызывает —
 * в [OtherPanelUsers] и [OtherPanelConnections] вид HIDDIFY честно «не поддерживается». Ноды и копии (0.8.6) работают
 * через локальный REST панели ([HAPI]) и её команду `hiddify-panel-cli backup` — [PanelNodes] и [PanelBackups]. Адрес сайта
 * панели содержит секретный путь: его печатает `hiddify admin`, Hydra только читает вывод ([adminUrl]). Автообновление
 * выключается командой панели, чтобы закреплённая версия не менялась сама.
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
    /** Метка «сервер работает нодой Hiddify, её поставила Hydra». */
    const val NODE_MARK = "${ServerOps.STATE_DIR}/hiddify-node.installed"
    private const val ZIP = "/tmp/.hydra-hiddify-manager.zip"
    private const val LOG = "/tmp/.hydra-hiddify-install.log"
    private const val APT = "DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=120"

    /**
     * Команда панели. В выпуске $TAG `hiddify-panel-cli` — не бинарник, а функция оболочки в `scripts/common/utils.sh`
     * (`python3 -m hiddifypanel …` от пользователя `hiddify-panel`); проверено вживую на Ubuntu 26.04.
     * Аргументы передаются после слова `hiddify` (`"$@"` внутри `bash -c`).
     */
    private const val CLI = "cd $HOME && bash -c 'source scripts/common/utils.sh >/dev/null 2>&1; hiddify-panel-cli \"\$@\"' hiddify"

    /** Пакет панели на PyPI: установщик из архива выпуска его не ставит (это делает `hiddify_installer.sh` с GitHub), поэтому Hydra ставит его сама. */
    internal const val PANEL_VERSION = "14.2.0"
    internal const val PANEL_WHEEL = "hiddifypanel-$PANEL_VERSION-py3-none-any.whl"
    internal const val PANEL_WHEEL_URL =
        "https://files.pythonhosted.org/packages/99/97/cbe59d73bcd252da55f8f502562eda317808b3d7b12b7f7a69e70f170630/$PANEL_WHEEL"
    internal const val PANEL_WHEEL_SHA256 = "d7a2965d10b01b089776a1b38f781ec3d197cf5ae745482741bbc2202c5eb05b"
    private const val WHEEL_DIR = "/tmp/.hydra-hiddify"

    /** Имя файла должно быть настоящим именем wheel: `uv` отвергает файл с другим именем. */
    private const val WHEEL = "$WHEEL_DIR/$PANEL_WHEEL"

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

    /**
     * Shell-функция `hapi METHOD ENDPOINT [аргументы curl]`: локальный REST-запрос к панели на `localhost:9000` от имени
     * root — то же, что `hiddify-http-api` в `scripts/common/utils.sh` (тот же адрес, тот же заголовок `Hiddify-API-Key`).
     * `api_path` и `api_key` читаются из `data/current.json` (`all_configs_for_cli`, panel/hiddify.py) и попадают только
     * в конфиг curl во временном файле (0600, удаляется): ни в аргументы команды, ни в вывод они не попадают.
     */
    internal const val HAPI = "hapi(){ local c=$HOME/data/current.json p k cfg m e rc; m=\$1; e=\$2; " +
        "p=\$(jq -r '.api_path // empty' \"\$c\" 2>/dev/null | tr -d '/'); k=\$(jq -r '.api_key // empty' \"\$c\" 2>/dev/null); " +
        "[ -n \"\$p\" ] && [ -n \"\$k\" ] || { echo 'hiddify: в data/current.json нет api_path/api_key' >&2; return 3; }; " +
        "cfg=\$(mktemp /run/.hydra-hapi.XXXXXX) || return 3; chmod 600 \"\$cfg\"; printf 'header = \"Hiddify-API-Key: %s\"\\n' \"\$k\" > \"\$cfg\"; " +
        "shift 2; curl -sS -m 60 -K \"\$cfg\" -H 'Content-Type: application/json' -X \"\$m\" \"http://localhost:9000/\$p/api/v2/\$e\" \"\$@\"; " +
        "rc=\$?; rm -f \"\$cfg\"; return \$rc; }; "

    /** Локальный запрос к REST панели ([HAPI]); [extra] — уже закавыченные аргументы curl (напр. `--data-binary @файл`). */
    fun localApi(method: String, endpoint: String, vararg extra: String): String =
        HAPI + "hapi ${Installer.shq(method)} ${Installer.shq(endpoint)}" + (if (extra.isEmpty()) "" else " " + extra.joinToString(" "))

    /** Вывод [parentInfoCommand]: адрес главной панели для ноды и её ключ API — по одному в строке. */
    fun parseParentInfo(out: String): Pair<String, String>? {
        val l = out.trim().lines().map { it.trim() }
        if (l.size < 2 || !PARENT_LINK.matches(l[0]) || !API_KEY.matches(l[1])) return null
        return l[0] to l[1]
    }

    /**
     * Адрес главной панели `https://<домен>/<api_path>/` и её ключ API (uuid супер-администратора) из `data/current.json`
     * сервера главной панели. Берётся первая ссылка с доменом (`panel_links[2:]`: первые две — по IP, их сертификат
     * недоверенный, а нода регистрируется только по HTTPS — `extract_parent_info_from_url`, hutils/flask.py).
     */
    fun parentInfoCommand() = "${ensureJq()}jq -r '\"\\((.panel_links[2:] | map(select(test(\"^https://\"))) | .[0] // \"\") | split(\"/\")[0:3] | join(\"/\"))/" +
        "/\\(.api_path // \"\" | ltrimstr(\"/\") | rtrimstr(\"/\"))/\"), .api_key // \"\"' $HOME/data/current.json 2>/dev/null"

    /** `jq` ставит свой установщик панели; если его нет — ставим (Ubuntu), иначе команды с `current.json` не работают. */
    internal fun ensureJq() = "(command -v jq >/dev/null || DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=120 install -y -q jq >/dev/null 2>&1); command -v jq >/dev/null && "

    private val PARENT_LINK = Regex("""^https://[A-Za-z0-9.\-]+(?::\d+)?/[A-Za-z0-9_\-]+/$""")
    private val API_KEY = Regex("""^[A-Za-z0-9\-]{8,64}$""")
    private val JOB_ID = Regex("""^[A-Za-z0-9_\-]{1,64}$""")

    /** Итог асинхронного задания панели (`{"state": "running" | "done" | "failed", "result" | "error"}`); [id] — номер задания. */
    data class ApiJob(val state: String, val message: String = "", val id: String = "") {
        val done get() = state == "done"
        val failed get() = state == "failed"
    }

    /** Тело `POST api/v2/child/register-parent/` на ноде: адрес главной панели, имя ноды и ключ API главной панели. */
    fun registerBody(parentLink: String, name: String, apiKey: String): ByteArray {
        require(PARENT_LINK.matches(parentLink) && API_KEY.matches(apiKey))
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "-").take(64)
        return JSONObject().put("parent_panel", parentLink).put("name", safe).put("apikey", apiKey).toString().toByteArray(Charsets.UTF_8)
    }

    /** Путь на ноде к файлу с телом регистрации (0600) и сама регистрация ноды в главной панели. */
    const val NODE_BODY = "/run/.hydra-hnode.json"

    /** Команда регистрации ноды (`X-Async-Job: 1`: регистрация у главной панели идёт до минуты и дольше — панель отвечает номером задания). */
    fun nodeRegisterCommand() = localApi("POST", "child/register-parent/", "--data-binary @$NODE_BODY", "-H 'X-Async-Job: 1'") +
        "; rc=\$?; rm -f $NODE_BODY; exit \$rc"

    fun nodeJobCommand(jobId: String): String {
        require(JOB_ID.matches(jobId)) { "Некорректный номер задания" }
        return localApi("GET", "child/register-parent-job/$jobId/")
    }

    /** Ответ `POST register-parent`: сразу `{"job": …}` (202), либо готовый результат, либо отказ с `message`. */
    fun parseJobStart(out: String): ApiJob? = parseJob(out, start = true)

    /** Состояние задания: `state` + текст ошибки (`error.message`, при отказе — ещё `detail.kind`). */
    fun parseJobState(out: String): ApiJob? = parseJob(out, start = false)

    private fun parseJob(out: String, start: Boolean): ApiJob? {
        val j = runCatching { JSONObject(out.trim().let { it.substring(it.indexOf('{')) }) }.getOrNull() ?: return null
        when (j.optString("state")) {
            "running", "done" -> return ApiJob(j.getString("state"))
            "failed" -> return ApiJob("failed", failureText(j.optJSONObject("error")))
        }
        if (start) {
            val id = j.optString("job")
            if (JOB_ID.matches(id)) return ApiJob("running", id = id)
            if (j.optString("status") == "200") return ApiJob("done")
        }
        return if (j.has("message")) ApiJob("failed", j.optString("message")) else null
    }

    private fun failureText(e: JSONObject?): String {
        if (e == null) return "панель не сообщила причину"
        val kind = e.optJSONObject("detail")?.optString("kind").orEmpty()
        return e.optString("message").ifBlank { "неизвестная ошибка" } + (if (kind.isBlank()) "" else " [$kind]")
    }

    /** Список нод главной панели: `GET api/v2/admin/nodes/` (`{"nodes":[{id,name,host,…}]}`). */
    fun nodeIdCommand() = localApi("GET", "admin/nodes/")

    /** Номер ноды с именем [name] в ответе [nodeIdCommand]; 0 — такой ноды в списке нет. */
    fun nodeId(out: String, name: String): Int {
        val a = runCatching { JSONObject(out.trim().let { it.substring(it.indexOf('{')) }).optJSONArray("nodes") }.getOrNull() ?: return 0
        return (0 until a.length()).map { a.optJSONObject(it) }.firstOrNull { it?.optString("name") == name }?.optInt("id")?.takeIf { it > 0 } ?: 0
    }

    /** Убрать ноду из главной панели: `DELETE api/v2/admin/nodes/<id>/` (панель сама велит ноде забыть её). */
    fun nodeRemoveCommand(id: Int): String {
        require(id > 0)
        return localApi("DELETE", "admin/nodes/$id/")
    }

    /** Сервер ноды: [uninstallCommand] и метка ноды. */
    fun nodeUninstallCommand() = "${uninstallCommand()}; rm -f $NODE_MARK"

    /** Файлы менеджера вне [HOME] (создаёт установщик); убираются после `uninstall.sh`. */
    private fun cleanupCommand() = "rm -rf $HOME /usr/bin/hiddify /etc/bash_completion.d/hiddify /etc/profile.d/hiddify.sh " +
        "/etc/sudoers.d/hiddify /etc/sysctl.d/hiddify.conf /etc/cron.d/hiddify*; " +
        // служебный пользователь панели убирается после его процессов (иначе userdel отказывает: «currently used by process»)
        "pkill -KILL -u hiddify-panel 2>/dev/null; sleep 1; userdel -r hiddify-panel 2>/dev/null; rm -rf /home/hiddify-panel; rm -f $MARK; true"

    /**
     * Установка панели; [fqdn] (0.8.7) — домен из анкеты: в план добавляются его шаги ([domainSteps]) до метки.
     * При запуске установка и домен идут разными вызовами установщика (см. [MyServerService.deployHiddify]), чтобы неудача
     * выпуска сертификата не откатывала поставленную панель.
     */
    fun installSteps(fqdn: String = ""): List<Step> = baseSteps() + domainStepsOf(fqdn) + listOf(markStep())

    /** Шаги самой установки (без домена) — как до 0.8.7, байт в байт. */
    private fun baseSteps(): List<Step> = listOf(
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
        // Установщик архива рассчитывает, что пакет панели уже стоит в окружении менеджера (его ставит hiddify_installer.sh
        // из официальной цепочки `bash <(curl https://i.hiddify.com/release)`). Без этого шага установка падает с
        // «No module named hiddifypanel» — найдено вживую на Ubuntu 26.04.
        Step("hiddify-wheel", "Загрузить пакет панели hiddifypanel $PANEL_VERSION и сверить SHA-256",
            "mkdir -p $WHEEL_DIR && curl -fL -m 900 --retry 3 -o $WHEEL $PANEL_WHEEL_URL && " +
                "[ \"\$(sha256sum $WHEEL | cut -d' ' -f1)\" = $PANEL_WHEEL_SHA256 ]",
            rollback = "rm -rf $WHEEL_DIR", failHint = "Не удалось скачать пакет панели hiddifypanel $PANEL_VERSION с PyPI или его SHA-256 не совпал"),
        Step("hiddify-venv", "Поставить пакет панели в окружение менеджера (uv, Python 3.13)",
            "cd $HOME && bash -c 'source scripts/common/utils.sh && activate_python_venv && uv pip install $WHEEL && " +
                "rm -rf $WHEEL_DIR && .venv313/bin/python3 -c \"import hiddifypanel\"'",
            rollback = cleanupCommand(), failHint = "Не удалось поставить пакет панели в виртуальное окружение Hiddify-Manager"),
        // Код возврата установщика не равен успеху: на сервере без Wireguard или домена он отвечает 1 при работающей панели,
        // поэтому успех определяет следующий шаг по службе. Код 12 — «Another installation is running» — панель не ставит.
        Step("hiddify-install", "Установить Hiddify-Manager $TAG (несколько минут: панель и её службы)",
            "cd $HOME && bash scripts/install.sh --no-gui < /dev/null > $LOG 2>&1; rc=\$?; " +
                "if [ \$rc -ne 0 ]; then tail -n 15 $LOG; fi; rm -f $LOG; true",
            rollback = uninstallCommand(), failHint = "Установка Hiddify-Manager не удалась"),
        Step("hiddify-active", "Проверить службу панели hiddify-panel", "systemctl is-active $SERVICE",
            rollback = uninstallCommand(), failHint = "Служба панели не запустилась (journalctl -u $SERVICE)"),
        Step("hiddify-no-update", "Выключить автообновление панели — версия $TAG закреплена",
            "cd $HOME && $CLI set-setting --key auto_update --val False",
            rollback = uninstallCommand(), failHint = "Не удалось выключить автообновление панели. Без этого закреплённая версия " +
                "могла бы измениться сама, поэтому панель снята — повторите установку"),
    )

    fun markStep() = Step("hiddify-mark", "Отметить, что панель поставила Hydra",
        "mkdir -p ${ServerOps.STATE_DIR} && chmod 700 ${ServerOps.STATE_DIR} && touch $MARK")

    private fun domainStepsOf(fqdn: String): List<Step> = PanelCert.domain(fqdn)?.let { domainSteps(it, null) } ?: emptyList()

    /**
     * Домен из анкеты (0.8.7, [ServiceForm.fqdn]) — сертификат Let's Encrypt на него силами самой панели. Сверено с
     * выпуском $TAG (`panel/cli.py`, `acme/renew.py`, `scheduler.py`):
     * - `add-domain -d <домен> -m direct` — запись в базе панели; повторно отвечает «Domain already exist.» (идемпотентно);
     * - `issue-certificates --timeout N` — выпуск сейчас (HAProxy панели сам отвечает на HTTP-01: порты 80/443 должны быть
     *   доступны снаружи, иначе домен остаётся с самоподписанным сертификатом); **код 3 — успех: сертификат получен**, 0 —
     *   выпускать нечего, иначе — ошибка;
     * - продление — без участия Hydra: планировщик панели (`acme_renew`, каждые 12 часов и через 90 секунд после старта)
     *   перевыпускает за 14 дней до истечения и сам перестраивает конфиги ядер (`apply-users`), панель перезапускать не нужно.
     * [serverIp] — IPv4 сервера: перед выпуском проверяется A-запись домена ([PanelCert.aRecordStep]); null — без проверки.
     * Неудача выпуска — не причина снимать панель: она продолжает попытки сама (страница «Домены»), сайт остаётся
     * доступным по прежнему адресу. Пустой домен — шагов нет, план как до 0.8.7.
     */
    fun domainSteps(d: String, serverIp: String?): List<Step> {
        Fqdn.requireSafe(d)
        return listOfNotNull(
            serverIp?.let { PanelCert.aRecordStep(d, it) },
            Step("hiddify-domain", "Добавить домен $d в панель (hiddify-panel-cli add-domain)",
                "cd $HOME && $CLI add-domain -d ${Installer.shq(d)} -m direct < /dev/null 2>&1; true",
                failHint = "Панель не приняла домен $d — добавьте его на странице «Домены»"),
            Step("hiddify-cert", "Выпустить сертификат Let's Encrypt на $d силами панели (продление — само, каждые 12 часов)",
                "cd $HOME && out=\$($CLI issue-certificates --timeout 300 < /dev/null 2>/tmp/.hydra-hiddify-acme.log); rc=\$?; " +
                    "echo \"\$out\"; rm -f /tmp/.hydra-hiddify-acme.log; [ \$rc -eq 0 ] || [ \$rc -eq 3 ]",
                failHint = "Сертификат на $d пока не выдан (домен не указывает на сервер? порты 80/443 закрыты?) — панель " +
                    "продолжит попытки сама; сайт панели доступен по прежнему адресу"),
        )
    }

    /** Команда, вывод которой содержит адрес сайта панели ([adminUrl]). */
    fun adminCommand() = "cd $HOME && timeout 180 hiddify admin < /dev/null 2>&1; true"

    fun restartCommand() = "cd $HOME && bash scripts/restart.sh < /dev/null >/dev/null 2>&1; systemctl is-active $SERVICE"

    /**
     * `uninstall.sh` (штатное удаление, без purge), затем [cleanupCommand] снимает каталог и системные файлы менеджера.
     * Сбой `uninstall.sh` не маскируется: файлы остаются, удаление можно повторить.
     */
    fun uninstallCommand(): String = "if [ -d $HOME ]; then cd $HOME && bash scripts/uninstall.sh < /dev/null >/dev/null 2>&1 || exit \$?; fi; ${cleanupCommand()}"

    /**
     * Копию на случай отката ([ServerOps.backupPanelsStep]) Hydra делает только для панелей с файлом базы (SQLite, PostgreSQL);
     * у Hiddify база по умолчанию MySQL/MariaDB, её копии — JSON, их создаёт и восстанавливает сама панель
     * (`hiddify-panel-cli backup`, [PanelBackups]).
     */
    fun uninstallSteps(): List<Step> = listOf(
        Step("hiddify-remove", "Удалить Hiddify-Manager с сервера (службы, каталог, системные файлы)",
            "${uninstallCommand()}; test ! -e $HOME", failHint = "Hiddify-Manager удалить не удалось — повторите или очистите сервер"),
    )
}
