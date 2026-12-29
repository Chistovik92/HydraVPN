package ru.gidravpn.hydra.proservers

/**
 * Восстановление базы панели из копий `/root/hydra-backups` (0.8.2-rc2, A3). Копии делает Hydra перед удалением и очисткой сервера
 * ([ServerOps.backupPanelsStep]): `<панель>-<дата>-<время>.db`, где панель — `x-ui` (так называется база и у 3x-ui, и у x-ui), `s-ui`
 * или `pasarguard`; Remnawave — `<панель>-<дата>-<время>.sql`. Здесь — разбор списка копий и шаги восстановления; вызовы — в [MyServersManager].
 *
 * Порядок безопасный: SQLite-копия проверяется (`PRAGMA integrity_check`) до остановки панели, SQL-копия Remnawave —
 * заголовком `pg_dump`. Текущая база сохраняется рядом (`<панель>-before-restore.db/.sql`), а если панель после подмены
 * не запустилась — прежняя база возвращается на место.
 *
 * Hiddify-Manager (0.8.6): файл базы (MariaDB) для подмены недоступен, поэтому копии — те, что делает сама панель
 * (`hiddify-panel-cli backup`, JSON), а восстановит их её же REST ([hiddifySteps]).
 */
object PanelBackups {
    /** Копия базы на сервере. [stamp] — `ГГГГММДД-ЧЧММСС`, по нему сортируются (новые — первыми). */
    data class Backup(val file: String, val stamp: String) {
        /** «23.10.2026 18:30:05» — для списка. */
        val title: String get() = "${stamp.substring(6, 8)}.${stamp.substring(4, 6)}.${stamp.substring(0, 4)} ${stamp.substring(9, 11)}:${stamp.substring(11, 13)}:${stamp.substring(13, 15)}"
    }

    /** Файл копии: `<панель>-<ГГГГММДД-ЧЧММСС>.<db|sql>`; у Hiddify — `.json` (имя, под которым копия лежит у панели, — [hiddifyRawName]). */
    private val NAME = Regex("^(x-ui|s-ui|pasarguard|remnawave|hiddify|adguard)-(\\d{8}-\\d{6})\\.(db|sql|json|tgz)$")

    /** Восстановление из Hydra умеет SQLite-панели, PasarGuard (SQLite на общем томе Docker), Remnawave (PostgreSQL) и Hiddify-Manager (JSON-копии панели). */
    fun supports(kind: PanelKind) = kind == PanelKind.XUI3 || kind == PanelKind.XUI || kind == PanelKind.SUI ||
        kind == PanelKind.PASARGUARD || kind == PanelKind.REMNAWAVE || kind == PanelKind.HIDDIFY || kind == PanelKind.ADGUARD

    /** Имя базы в копиях. */
    fun key(kind: PanelKind) = when (kind) {
        PanelKind.SUI -> "s-ui"
        PanelKind.PASARGUARD -> "pasarguard"
        PanelKind.REMNAWAVE -> "remnawave"
        PanelKind.NEXORA -> "nexora"
        PanelKind.HIDDIFY -> "hiddify"
        PanelKind.WDTT -> "wdtt"
        PanelKind.ADGUARD -> "adguard"
        else -> "x-ui"
    }

    private fun ext(kind: PanelKind) = when (kind) { PanelKind.REMNAWAVE -> "sql"; PanelKind.HIDDIFY -> "json"; PanelKind.ADGUARD -> "tgz"; else -> "db" }

    fun listCommand() = "ls -1 ${ServerOps.BACKUP_DIR} 2>/dev/null; true"

    /** Каталог копий Hiddify (`backup_dir()`, admin/backup_api.py; режим 750, владелец hiddify-panel). */
    const val HIDDIFY_DIR = "${HiddifyPanel.HOME}/data/backup"

    /**
     * Список копий Hiddify — те, что сделала сама панель (`hiddify-panel-cli backup` в panel/cli.py: `ГГГГ_ММ_ДД__ЧЧ_ММ_СС.json`).
     * Имена переводятся в имена Hydra: `hiddify-ГГГГММДД-ЧЧММСС.json` ([hiddifyRawName] даёт обратное).
     */
    fun hiddifyListCommand() = "ls -1 $HIDDIFY_DIR 2>/dev/null | sed -n " +
        "'s/^\\([0-9]\\{4\\}\\)_\\([0-9]\\{2\\}\\)_\\([0-9]\\{2\\}\\)__\\([0-9]\\{2\\}\\)_\\([0-9]\\{2\\}\\)_\\([0-9]\\{2\\}\\)\\.json\$/hiddify-\\1\\2\\3-\\4\\5\\6.json/p'; true"

    /** Команда списка копий панели [kind]. */
    fun listCommand(kind: PanelKind) = if (kind == PanelKind.HIDDIFY) hiddifyListCommand() else listCommand()

    /** Копии этой панели из вывода [listCommand]: только имена нужного вида, новые — первыми. */
    fun parse(out: String, kind: PanelKind): List<Backup> {
        val k = key(kind); val e = ext(kind)
        return out.lineSequence().map { it.trim() }
            .mapNotNull { f -> NAME.matchEntire(f)?.takeIf { it.groupValues[1] == k && it.groupValues[3] == e }?.let { Backup(f, it.groupValues[2]) } }
            .sortedByDescending { it.stamp }.toList()
    }

    /** Имя файла из списка — единственное, что подставляется в команды (никаких путей из пользовательского ввода). */
    fun validFile(f: String) = NAME.matches(f)

    /** Имя копии Hiddify в её каталоге: панели `hiddify-20261023-183005.json` отвечает `2026_10_23__18_30_05.json`. */
    fun hiddifyRawName(file: String): String {
        val m = NAME.matchEntire(file)?.takeIf { it.groupValues[1] == "hiddify" && it.groupValues[3] == "json" } ?: throw IllegalArgumentException("Недопустимая копия")
        val s = m.groupValues[2]
        return "${s.substring(0, 4)}_${s.substring(4, 6)}_${s.substring(6, 8)}__${s.substring(9, 11)}_${s.substring(11, 13)}_${s.substring(13, 15)}.json"
    }

    /** Под этим именем копия-страховка кладётся в каталог панели, чтобы вернуть прежнюю базу. */
    private const val HIDDIFY_SAFE_RAW = "19700101__00_00_00.json"

    private const val ENSURE_SQLITE = "(command -v sqlite3 >/dev/null || (DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=120 install -y -q sqlite3 || " +
        "dnf install -y sqlite || yum install -y sqlite) >/dev/null 2>&1)"

    fun restoreSteps(kind: PanelKind, file: String): List<Step> {
        require(validFile(file)) { "Недопустимая копия" }
        val match = NAME.matchEntire(file)!!
        require(match.groupValues[1] == key(kind) && match.groupValues[3] == ext(kind)) { "Копия другой панели" }
        return when (kind) {
            PanelKind.PASARGUARD -> pasarguardSteps(file)
            PanelKind.REMNAWAVE -> remnawaveSteps(file)
            PanelKind.NEXORA -> error("Восстановление NX Panel выполняется из копии каталога /var/opt/nx-panel")
            PanelKind.HIDDIFY -> hiddifySteps(file)
            PanelKind.WDTT -> error("Копии сервера WDTT из Hydra не восстанавливаются")
            PanelKind.ADGUARD -> adguardSteps(file)
            else -> sqliteSteps(kind, file)
        }
    }

    /**
     * Hiddify-Manager (сверено с admin/backup_api.py, panel/cli.py и services/panel/backup.sh на v14.2.0). Восстановление —
     * два запроса к локальному REST панели ([HiddifyPanel.localApi]): `POST admin/backup/restore/` проверяет копию и прячет
     * её под одноразовый токен, `POST admin/backup/restore/run/` восстанавливает пользователей, домены и настройки и
     * запускает переустановку (юнит `hiddify-install`, журнал `data/log/0-install.log`, последняя строка — `Finished!`).
     *
     * Файла базы нет (по умолчанию MySQL/MariaDB), поэтому откат — не подмена файла, а восстановление копии-страховки тем же
     * способом: перед восстановлением панель делает копию текущего состояния (`hiddify-panel-cli backup`; Hydra запускает её
     * штатный сценарий `services/panel/backup.sh`) и сохраняет её в `/root/hydra-backups`. Не ожила — копия возвращается
     * через тот же REST; если панель не отвечает, Hydra сообщает, где лежит страховка (ограничение).
     */
    private fun hiddifySteps(file: String): List<Step> {
        val raw = hiddifyRawName(file); val src = "$HIDDIFY_DIR/$raw"; val safe = "${ServerOps.BACKUP_DIR}/hiddify-before-restore.json"
        // hrestore <имя панели>: подготовить восстановление (токен) и запустить его; ненулевой код — панель отказала
        val hrestore = "hrestore(){ local r t; jq -n --arg f \"\$1\" '{file:\$f,settings:true,users:true,domains:true}' > /run/.hydra-hrestore.json; " +
            "r=\$(hapi POST backup/restore/ --data-binary @/run/.hydra-hrestore.json) || return 1; " +
            "t=\$(printf '%s' \"\$r\" | jq -r '.token // empty'); [ -n \"\$t\" ] || { printf '%s\\n' \"\$r\" >&2; return 1; }; " +
            "jq -n --arg t \"\$t\" '{token:\$t}' > /run/.hydra-hrestore.json; hapi POST backup/restore/run/ --data-binary @/run/.hydra-hrestore.json; }; "
        // переустановка панели идёт до нескольких минут; когда юнит завершился — журнал должен кончиться успехом, служба — работать
        val wait = "for i in \$(seq 1 80); do systemctl is-active hiddify-install.service 2>/dev/null | grep -qE '^(active|activating|deactivating)\$' || break; sleep 15; done; sleep 5; " +
            "tail -n 30 ${HiddifyPanel.HOME}/data/log/0-install.log 2>/dev/null | grep -q 'Finished!' && systemctl is-active --quiet ${HiddifyPanel.SERVICE}"
        return listOf(
            Step("restore-check", "Проверить копию $file", "${HiddifyPanel.ensureJq()}test -s $src && jq -e 'has(\"admin_users\")' $src >/dev/null",
                failHint = "Копия повреждена, пуста или это не копия Hiddify — восстановление не начато, панель не тронута"),
            // тот же сценарий, что делает копию перед обновлением панели: он же выставляет владельца каталога копий
            Step("restore-safe", "Сохранить текущую базу на случай отката",
                "touch /run/.hydra-hb.stamp && bash ${HiddifyPanel.HOME}/services/panel/backup.sh >/dev/null 2>&1; " +
                    "f=\$(find $HIDDIFY_DIR -maxdepth 1 -name '*.json' -newer /run/.hydra-hb.stamp 2>/dev/null | head -n 1); rm -f /run/.hydra-hb.stamp; " +
                    "[ -n \"\$f\" ] && mkdir -p ${ServerOps.BACKUP_DIR} && chmod 700 ${ServerOps.BACKUP_DIR} && cp \"\$f\" $safe && chmod 600 $safe && test -s $safe",
                failHint = "Панель не смогла сделать копию текущего состояния — восстановление не начато"),
            Step("restore-run", "Восстановить из копии пользователей, домены и настройки; запустить переустановку панели",
                "umask 077; ${HiddifyPanel.ensureJq()}${HiddifyPanel.HAPI}$hrestore; hrestore $raw; rc=\$?; rm -f /run/.hydra-hrestore.json; [ \$rc -eq 0 ] || exit \$rc",
                failHint = "Панель не приняла восстановление (идёт другая операция или база требует обновления) — панель не тронута"),
            // не ожила — прежняя база возвращается тут же, в этом шаге (откат Installer отдельно не вызывается)
            Step("restore-start", "Дождаться переустановки панели и проверить её службу",
                "umask 077; ${HiddifyPanel.ensureJq()}${HiddifyPanel.HAPI}$hrestore; if { $wait; }; then echo restore-ok; exit 0; fi; echo 'панель не завершила переустановку после восстановления' >&2; " +
                    "if [ -s $safe ] && cp $safe $HIDDIFY_DIR/$HIDDIFY_SAFE_RAW && chown hiddify-panel:hiddify-panel $HIDDIFY_DIR/$HIDDIFY_SAFE_RAW && chmod 640 $HIDDIFY_DIR/$HIDDIFY_SAFE_RAW && " +
                    "hrestore $HIDDIFY_SAFE_RAW && { $wait; }; then echo restore-rolled-back; else echo restore-manual; fi; rm -f $HIDDIFY_DIR/$HIDDIFY_SAFE_RAW; exit 1",
                accept = { r -> r.out.lineSequence().any { it.trim() == "restore-ok" } },
                failHint = "Панель не запустилась с этой копией — прежняя база возвращена либо лежит в $safe (её можно восстановить на сайте " +
                    "панели: Backup → восстановление). Журнал: ${HiddifyPanel.HOME}/data/log/0-install.log"),
        )
    }

    private fun sqliteSteps(kind: PanelKind, file: String): List<Step> {
        val db = OtherPanels.dbPath(kind); val svc = OtherPanels.serviceOf(kind)
        val src = "${ServerOps.BACKUP_DIR}/$file"; val safe = "${ServerOps.BACKUP_DIR}/${key(kind)}-before-restore.db"
        return listOf(
            Step("restore-check", "Проверить копию $file", "$ENSURE_SQLITE && test -s $src && [ \"\$(sqlite3 $src 'PRAGMA integrity_check')\" = ok ]",
                failHint = "Копия повреждена или пуста — восстановление не начато, панель не тронута"),
            Step("restore-safe", "Сохранить текущую базу на случай отката", "mkdir -p ${ServerOps.BACKUP_DIR} && rm -f $safe && sqlite3 $db \".backup '$safe'\" && test -s $safe",
                failHint = "Не удалось сохранить текущую базу (нет места?) — восстановление не начато"),
            // «Остановить» между шагами: панель запускается снова, база ещё не тронута (0.8.7, аудит).
            Step("restore-stop", "Остановить панель", "systemctl stop $svc", rollback = "systemctl start $svc; true"),
            // Подмена атомарна (0.8.7, аудит): копия сначала кладётся рядом с базой (та же файловая система) и только затем
            // одним mv заменяет её. Раньше cp писал прямо в базу: не хватило места — cp падал на половине, Installer откатывал
            // только выполненные шаги (шаг подмены в их число не входит) и запускал панель с наполовину подменённой базой.
            Step("restore-copy", "Подменить базу копией", "tmp=$db.hydra-restore && trap 'rm -f \$tmp' EXIT && cp $src \$tmp && chmod 600 \$tmp && " +
                "rm -f $db-wal $db-shm && mv -f \$tmp $db",
                failHint = "Не удалось подменить базу — прежняя база не тронута"),
            // не запустилась — прежняя база возвращается тут же, в этом шаге (откат Installer отдельно не вызывается);
            // возврат атомарен, как и подмена: страховка — во временный файл, затем один mv. Не вернулась (нет места?) —
            // база остаётся целой копией, панель запускается с ней, и журнал говорит правду: restore-rollback-failed.
            Step("restore-start", "Запустить панель", "systemctl start $svc; sleep 3; if systemctl is-active --quiet $svc; then echo restore-ok; else " +
                "systemctl stop $svc; tmp=$db.hydra-rollback; if cp -a $safe \$tmp && mv -f \$tmp $db && rm -f $db-wal $db-shm; then echo restore-rolled-back; else rm -f \$tmp; echo restore-rollback-failed; fi; " +
                "systemctl start $svc; fi",
                accept = { r -> r.out.lineSequence().any { it.trim() == "restore-ok" } },
                failHint = "Панель не запустилась с этой копией — прежняя база возвращена; если нет (restore-rollback-failed в журнале), она лежит в $safe"),
        )
    }

    /**
     * AdGuard Home (0.8.7, [AdGuardPanel]): единой базы нет — состояние в `AdGuardHome.yaml` и каталоге `data/`, копия — архив
     * `adguard-<дата>-<время>.tgz`. Архив проверяется (`tar -tzf`, внутри обязан быть файл настроек) до остановки службы.
     * Файл настроек подменяется атомарно (временный файл + один `mv`), каталог `data` — переименованием; прежнее состояние
     * остаётся страховкой `adguard-before-restore.tgz` в [ServerOps.BACKUP_DIR]. Не запустилась — возвращается тут же.
     */
    private fun adguardSteps(file: String): List<Step> {
        val src = "${ServerOps.BACKUP_DIR}/$file"; val safe = "${ServerOps.BACKUP_DIR}/adguard-before-restore.tgz"
        val d = AdGuardPanel.DIR; val cfg = AdGuardPanel.CONFIG; val data = AdGuardPanel.DATA; val svc = AdGuardPanel.SERVICE
        // распаковать архив во временный каталог и проверить, что в нём есть и настройки, и данные
        val stage = "rm -rf $d/.hydra-restore && mkdir -m 700 $d/.hydra-restore && tar -xzf $src -C $d/.hydra-restore && test -s $d/.hydra-restore/AdGuardHome.yaml && test -d $d/.hydra-restore/data && rm -f $d/$OLD_YAML && cp $cfg $d/$OLD_YAML"
        // прежнее состояние: каталог данных переименовывается, файл настроек копируется рядом (удаляются после успешного запуска)
        // проверка, что служба ожила; нет — прежние настройки и данные возвращаются (каталог — переименованием, файл — одним mv)
        val ok = "systemctl is-active --quiet $svc && curl -s -o /dev/null -w '%{http_code}' -m 5 http://127.0.0.1:${AdGuardPanel.WEB_PORT}/control/status | grep -qE '^(200|401)\$'"
        val start = "systemctl start $svc; ${AdGuardPanel.WAIT_UP}if $ok; then rm -rf $d/$OLD_DATA $d/$OLD_YAML; " +
            // «Свой домен» (0.8.7): таймер продления лежит вне копии — включается снова, если в ней есть сценарий продления
            "if [ -f $d/acme/renew.sh ]; then ${AdGuardTls.ensureTimerCommand()}; fi; echo restore-ok; else " +
            "systemctl stop $svc; rm -rf $data; mv $d/$OLD_DATA $data; tmp=$cfg.hydra-rollback; " +
            "if cp $d/$OLD_YAML \$tmp && mv -f \$tmp $cfg && rm -f $d/$OLD_YAML; then echo restore-rolled-back; else rm -f \$tmp; echo restore-rollback-failed; fi; " +
            "systemctl start $svc; fi"
        return listOf(
            Step("restore-check", "Проверить копию $file", "test -s $src && tar -tzf $src 2>/dev/null | grep -qx AdGuardHome.yaml",
                failHint = "Копия повреждена, пуста или это не копия AdGuard Home — восстановление не начато, панель не тронута"),
            Step("restore-safe", "Сохранить текущие настройки на случай отката",
                "mkdir -p ${ServerOps.BACKUP_DIR} && rm -f $safe && tar -czf $safe -C $d AdGuardHome.yaml data 2>/dev/null; chmod 600 $safe; test -s $safe",
                failHint = "Не удалось сохранить текущие настройки (нет места?) — восстановление не начато"),
            // «Остановить» между шагами: служба запускается снова, настройки ещё не тронуты (0.8.7, аудит).
            Step("restore-stop", "Остановить AdGuard Home", "systemctl stop $svc", rollback = "systemctl start $svc; true"),
            Step("restore-stage", "Распаковать копию во временный каталог и проверить её содержимое", stage,
                rollback = "rm -rf $d/.hydra-restore $d/$OLD_YAML; true", failHint = "Копию не удалось распаковать — прежние настройки не тронуты"),
            // копия настроек сначала кладётся рядом с файлом (та же файловая система); затем каталог данных переименовывается,
            // настройки заменяются одним mv, данные — переименованием. Шаг сам возвращает прежнее состояние при сбое
            // (Installer откатывает только выполненные шаги — сбойный шаг в их число не входит); `false` сохраняет код ошибки.
            Step("restore-copy", "Подменить настройки и данные копией",
                "{ tmp=$cfg.hydra-restore && cp $d/.hydra-restore/AdGuardHome.yaml \$tmp && chmod 600 \$tmp && " +
                    "rm -rf $d/$OLD_DATA && mv $data $d/$OLD_DATA && mv -f \$tmp $cfg && mv $d/.hydra-restore/data $data && " +
                    // сертификат «Своего домена» переносится, только когда на этом сервере его нет; свой (тот же домен) остаётся
                    "if [ -d $d/.hydra-restore/acme ] && [ ! -d $d/acme ]; then mv $d/.hydra-restore/acme $d/acme; fi; rm -rf $d/.hydra-restore; } || " +
                    "{ rm -rf $d/.hydra-restore; if [ -d $d/$OLD_DATA ] && [ ! -d $data ]; then mv $d/$OLD_DATA $data; fi; false; }",
                rollback = "rm -rf $d/.hydra-restore; if [ -d $d/$OLD_DATA ] && [ ! -d $data ]; then mv $d/$OLD_DATA $data; fi; true",
                failHint = "Не удалось подменить настройки — прежние настройки вернутся"),
            Step("restore-start", "Запустить AdGuard Home и проверить, что она отвечает", start,
                accept = { r -> r.out.lineSequence().any { it.trim() == "restore-ok" } },
                failHint = "AdGuard Home не запустилась с этой копией — прежние настройки возвращены; если нет (restore-rollback-failed в журнале), страховка лежит в $safe"),
        )
    }

    private const val OLD_DATA = ".hydra-old-data"
    private const val OLD_YAML = ".hydra-old.yaml"

    /** PasarGuard: база лежит на общем томе, поэтому меняется на хосте; контейнер перезапускается после подмены. */
    private fun pasarguardSteps(file: String): List<Step> {
        val db = ServerOps.PANEL_DBS.getValue("pasarguard")
        val src = "${ServerOps.BACKUP_DIR}/$file"; val safe = "${ServerOps.BACKUP_DIR}/pasarguard-before-restore.db"
        val up = "cd ${PasarGuardPanel.DIR} && docker compose -p pasarguard up -d"
        return listOf(
            Step("restore-check", "Проверить копию $file", "$ENSURE_SQLITE && test -s $src && [ \"\$(sqlite3 $src 'PRAGMA integrity_check')\" = ok ]",
                failHint = "Копия повреждена или пуста — восстановление не начато, панель не тронута"),
            Step("restore-safe", "Сохранить текущую базу на случай отката", "$up && test -s $db && rm -f $safe && sqlite3 $db \".backup '$safe'\" && test -s $safe",
                failHint = "Не удалось сохранить текущую базу — восстановление не начато"),
            // «Остановить» между шагами: контейнер поднимается снова, база ещё не тронута (0.8.7, аудит).
            Step("restore-stop", "Остановить контейнер панели", "cd ${PasarGuardPanel.DIR} && docker compose -p pasarguard stop pasarguard", rollback = "$up; true"),
            Step("restore-copy", "Подменить базу копией", "tmp=$db.hydra-restore && trap 'rm -f \$tmp' EXIT && cp $src \$tmp && chmod 600 \$tmp && " +
                "rm -f $db-wal $db-shm && mv -f \$tmp $db",
                failHint = "Не удалось подменить базу — прежняя база не тронута"),
            Step("restore-start", "Запустить панель", "$up; sleep 5; if curl -s -o /dev/null --max-time 10 http://127.0.0.1:${PasarGuardPanel.PORT}/api/admin/token -X POST; then echo restore-ok; else " +
                "cd ${PasarGuardPanel.DIR}; docker compose -p pasarguard stop pasarguard; tmp=$db.hydra-rollback; " +
                "if cp -a $safe \$tmp && mv -f \$tmp $db && rm -f $db-wal $db-shm; then echo restore-rolled-back; else rm -f \$tmp; echo restore-rollback-failed; fi; $up; fi",
                accept = { r -> r.out.lineSequence().any { it.trim() == "restore-ok" } },
                failHint = "Панель не запустилась с этой копией — прежняя база возвращена; если нет (restore-rollback-failed в журнале), она лежит в $safe"),
        )
    }

    /** Remnawave: восстановление всего кластера PostgreSQL в пустой каталог, затем атомарная замена тома базы. */
    private fun remnawaveSteps(file: String): List<Step> {
        val src = "${ServerOps.BACKUP_DIR}/$file"; val safe = "${ServerOps.BACKUP_DIR}/remnawave-before-restore.sql"
        val tmp = "${ServerOps.BACKUP_DIR}/remnawave-restore-new.sql"
        val old = "${ServerOps.BACKUP_DIR}/remnawave-before-restore.volume"
        val data = "/var/lib/docker/volumes/remnawave-db-data/_data"
        val stop = "cd ${RemnawavePanel.DIR} && docker compose stop remnawave remnawave-db"
        val swap = "rm -rf $old && mv $data $old && mkdir -m 700 $data && docker run --rm -v remnawave-db-data:/var/lib/postgresql postgres:18.4 chown -R 999:999 /var/lib/postgresql"
        return listOf(
            Step("restore-check", "Проверить копию $file", "test -s $src && head -n 5 $src | grep -q 'PostgreSQL database dump' && grep -q 'PostgreSQL database dump complete' $src",
                failHint = "Копия повреждена, пуста или не является полным pg_dump — восстановление не начато"),
            Step("restore-safe", "Сохранить текущую базу на случай отката",
                "docker start remnawave-db >/dev/null && sleep 3 && docker exec remnawave-db pg_dump -U postgres postgres > $safe && test -s $safe && grep -q 'PostgreSQL database dump complete' $safe && chmod 600 $safe",
                failHint = "Не удалось сохранить текущую базу — восстановление не начато"),
            Step("restore-stop", "Остановить панель и базу", stop, rollback = "docker start remnawave-db >/dev/null 2>&1; cd ${RemnawavePanel.DIR} && docker compose up -d remnawave >/dev/null 2>&1; true"),
            Step("restore-copy", "Восстановить копию в новый каталог PostgreSQL",
                "cp -a $src $tmp && chmod 600 $tmp && $swap && docker start remnawave-db && for i in \$(seq 1 30); do docker exec remnawave-db pg_isready -U postgres >/dev/null 2>&1 && break; sleep 2; done && " +
                    "docker exec -i remnawave-db psql -v ON_ERROR_STOP=1 -U postgres postgres < $tmp && docker exec remnawave-db psql -At -U postgres postgres -c 'SELECT 1' | grep -qx 1 && " +
                    "cd ${RemnawavePanel.DIR} && docker compose stop remnawave-db && rm -f $tmp",
                // Идемпотентный откат (0.8.7, аудит): прежний каталог возвращается, только пока страховка на месте. Installer
                // откатывает выполненные шаги и после неудачного restore-start, который уже вернул прежний том сам: второй
                // откат делал rm -rf возвращённого тома, а mv страховки (её уже нет) молча пропускал — том оставался пустым.
                rollback = "cd ${RemnawavePanel.DIR}; docker compose stop remnawave remnawave-db >/dev/null 2>&1; if [ -d $old ]; then rm -rf $data && mv $old $data; fi; rm -f $tmp; true",
                failHint = "PostgreSQL не принял копию — прежний каталог базы будет возвращён"),
            Step("restore-start", "Запустить панель", "cd ${RemnawavePanel.DIR} && docker compose up -d; sleep 8; if curl -s -o /dev/null --max-time 10 ${RemnawaveApi.HEADERS} http://127.0.0.1:${RemnawavePanel.API_PORT}/api/auth/status; then " +
                "rm -rf $old; echo restore-ok; else docker compose stop remnawave remnawave-db; " +
                // прежний каталог возвращается до удаления непринятого: mv страхуется, rm -rf идёт последним
                "if mv $data $data.rejected && mv $old $data; then rm -rf $data.rejected; else rm -rf $data.rejected 2>/dev/null; fi; docker compose up -d; echo restore-rolled-back; fi",
                rollback = "cd ${RemnawavePanel.DIR}; docker compose stop remnawave remnawave-db >/dev/null 2>&1; if [ -d $old ]; then rm -rf $data && mv $old $data; fi; docker compose up -d >/dev/null 2>&1; true",
                accept = { r -> r.out.lineSequence().any { it.trim() == "restore-ok" } },
                failHint = "Панель не запустилась с этой копией — прежняя база возвращена; если панель не отвечает, прежний каталог лежит в $old"),
        )
    }
}
