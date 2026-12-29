package ru.gidravpn.hydra.proservers

import org.json.JSONArray
import org.json.JSONObject

/**
 * NX Panel v0.1.x (бывш. Nexora): панель ставится официальным закреплённым установщиком, ноды — штатными
 * SSH-заданиями самой панели. Используется только стабильный `/api/v1`; пароль и ключ ноды передаются панели
 * в запросе и нигде ею не сохраняются. Сайт панели слушает 127.0.0.1 и открывается через SSH-туннель Hydra.
 *
 * С 0.1.x репо переехало `Nexora-VPN/panel` → `nx-panel/panel`, а бинарь/служба/каталоги переименованы
 * `nexora-*` → `nx-*`. Первичная настройка больше не JSON `/api/setup`, а CLI: `nx-panel migrate -user -pass`
 * создаёт владельца без браузера, `nx-panel ingress reset -listen 127.0.0.1:PORT -yes` переводит панель на петлю.
 */
object NexoraPanel {
    const val TAG = "v0.4.2"
    const val REPO = "nx-panel/panel"
    const val HOME = "/opt/nx-panel"
    const val DATA = "/var/opt/nx-panel"
    const val SERVICE = "nx-panel"
    const val NODE_PORT = 62050
    /** Бинарь панели (в PATH после установки, но используется полный путь). */
    const val BIN = "$HOME/nx-panel"
    const val MARK = "${ServerOps.STATE_DIR}/nexora.installed"
    const val NODE_MARK = "${ServerOps.STATE_DIR}/nexora-node.installed"
    private const val SCRIPT = "/root/.hydra-nexora-install.sh"

    fun scriptUrl(tag: String = TAG) = "https://raw.githubusercontent.com/$REPO/$tag/install.sh"

    private fun fetchStep() = Step("nexora-fetch", "Загрузить официальный установщик NX Panel $TAG",
        "curl -fsSL -m 180 ${Installer.shq(scriptUrl())} -o $SCRIPT && chmod 700 $SCRIPT && sha256sum $SCRIPT && " +
            ScriptPins.verify(REPO, TAG, "install.sh", SCRIPT),
        rollback = "rm -f $SCRIPT", failHint = "Не удалось скачать установщик NX Panel или его SHA-256 не совпал с проверенным")

    /**
     * План установки. Без изменений с 0.8.7: сертификат на домен из анкеты ([ServiceForm.fqdn]) настраивается позже — после
     * первичной настройки ([tlsSteps]) — потому что `nx-panel ingress reset`, которым панель переводится на петлю, по CLI
     * «serves the panel plain at / on one listener again», то есть сбрасывает и TLS (сверено по v0.3.0).
     */
    fun installSteps(): List<Step> = listOf(
        Step("nexora-exists", "Проверить, что NX Panel ещё не установлена", "test ! -e $HOME",
            failHint = "На сервере уже стоит NX Panel — удалите её или выберите другой сервер"),
        fetchStep(),
        Step("nexora-install", "Установить NX Panel $TAG",
            "bash $SCRIPT --version $TAG < /dev/null > /tmp/.hydra-nexora.log 2>&1; rc=\$?; " +
                "if [ \$rc -ne 0 ]; then tail -n 8 /tmp/.hydra-nexora.log; fi; rm -f /tmp/.hydra-nexora.log $SCRIPT; exit \$rc",
            rollback = uninstallCommand(), failHint = "Установка NX Panel не удалась"),
        Step("nexora-active", "Проверить службу NX Panel", "systemctl is-active $SERVICE && test -x $BIN",
            failHint = "Панель не запустилась (journalctl -u $SERVICE)"),
        Step("nexora-mark", "Отметить, что панель поставила Hydra",
            "mkdir -p ${ServerOps.STATE_DIR} && chmod 700 ${ServerOps.STATE_DIR} && touch $MARK"),
    )

    /**
     * Сертификат на домен и HTTPS панели (0.8.7) — после `ingress reset` ([MyServerService.deployNexora]). Сертификат — acme.sh
     * (общий движок [XuiPanel.certIssueSteps] через [PanelCert.issueSteps]); продление — по cron acme.sh, после каждого
     * продления панель перезапускается (`--reloadcmd systemctl restart nx-panel`). Настройки — штатным CLI `nx-panel config set`
     * («takes effect on restart», сверено по v0.3.0): пути к файлам, домен, затем режим `files` (он «refused unless
     * web_cert_file and web_key_file are already set»). После перезапуска панель обязана ответить по HTTPS на петле — иначе
     * (по CLI: «a TLS mode with nothing behind it silently serves plain HTTP») режим возвращается в `none`, и панель
     * работает по HTTP, как без домена. Файрвол открывает 80/tcp только по галочке «открыть порты» ([openFirewall]).
     *
     * [port] = 0 — предпросмотр (порт панели генерируется при запуске; в команде проверки подставляется `2095`).
     */
    fun tlsSteps(domain: String, port: Int = 0, openFirewall: Boolean = false, firewall: String = "", serverIp: String? = null): List<Step> {
        Fqdn.requireSafe(domain)
        require(port in 0..65535) { "Неверный порт панели" }
        val d = PanelCert.dir(PanelKind.NEXORA)
        val crt = "$d/fullchain.pem"; val key = "$d/privkey.pem"
        val off = "${configSet("web_tls_mode", "none")}; systemctl restart $SERVICE"
        val p = if (port > 0) port else 2095
        return PanelCert.issueSteps(PanelKind.NEXORA, domain, openFirewall, firewall, "systemctl restart $SERVICE", serverIp) + listOf(
            // порядок ключей важен: режим `files` — только после путей к файлам
            Step("nexora-tls-files", "Включить HTTPS панели: файлы сертификата $domain, домен, режим files (nx-panel config set)",
                "${configSet("web_domain", domain)} && ${configSet("web_cert_file", crt)} && ${configSet("web_key_file", key)} && ${configSet("web_tls_mode", "files")}",
                rollback = off, failHint = "NX Panel не приняла настройки сертификата"),
            // панель слушает только 127.0.0.1:$p (ingress reset) — проверяем HTTPS именно там; сертификат на домен, запрос по адресу — curl -k
            Step("nexora-tls-https", "Перезапустить панель и проверить, что она отвечает по HTTPS на 127.0.0.1:$p",
                "systemctl restart $SERVICE && sleep 3 && systemctl is-active $SERVICE >/dev/null && " +
                    "for i in \$(seq 1 30); do c=\$(curl -sk -o /dev/null -w '%{http_code}' -m 3 https://127.0.0.1:$p/api/login); case \$c in 2*|3*|4*) exit 0;; esac; sleep 1; done; " +
                    "$off; exit 1",
                failHint = "Панель не поднялась с сертификатом — HTTPS выключен, панель работает по HTTP как раньше"),
        )
    }

    private fun configSet(key: String, value: String) = "$BIN config set $key ${Installer.shq(value)} >/dev/null"

    /** Отказ от домена при удалении: запись acme.sh и файлы снимаются ([PanelCert.revokeCommand]). */
    fun uninstallCommand(fqdn: String): String = uninstallCommand() + (PanelCert.revokeCommand(PanelKind.NEXORA, fqdn)?.let { "; $it" } ?: "")

    /** Первичная настройка (CLI): создать владельца и перевести панель на петлю — сюда подставляются креды из [MyServerService.deployNexora]. */
    fun setupPreviewSteps() = listOf(
        Step("nexora-setup", "Создать владельца панели без браузера (nx-panel migrate)", "nx-panel migrate …"),
        Step("nexora-ingress", "Перевести панель на 127.0.0.1 (nx-panel ingress reset)", "nx-panel ingress reset …"),
        Step("nexora-token", "Выпустить API-токен Hydra (его открытый текст панель показывает один раз)", "curl … /api/tokens"),
    )

    /** Команда CLI-создания владельца панели без браузера. Пароль маскируется в журналах Hydra (секрет Installer); в аргументах CLI он виден в `ps` сервера лишь секунды выполнения — как у CLI-установщиков других панелей. */
    fun migrateCommand(user: String, pass: String) = "$BIN migrate -user ${Installer.shq(user)} -pass ${Installer.shq(pass)}"

    /** Перевести панель на один слушатель 127.0.0.1:<port> (обычный HTTP, панель в корне). */
    fun ingressCommand(port: Int) = "$BIN ingress reset -listen 127.0.0.1:$port -yes"

    /** Применяет [ingressCommand]: `ingress reset` меняет только конфигурацию, слушатель панель меняет при запуске. */
    fun restartCommand() = "systemctl restart $SERVICE && systemctl is-active $SERVICE"

    /**
     * Проба готовности панели после первичной настройки: GET `/api/v1/me` — без токена отвечающая панель даёт 401.
     * `/api/login` не годится: он принимает только POST, и на GET панель отвечает 404 (сверено по v0.3.0 и v0.4.2).
     */
    fun readyCommand(localBase: String) = "curl -s -o /dev/null -w '%{http_code}' -m 3 ${Installer.shq("${localBase.trimEnd('/')}/api/v1/me")}"

    /** Панель отвечает на пробу [readyCommand]: вошла (200) или запросила вход (401); 404 и отсутствие ответа (000) — ещё нет. */
    fun isReady(code: String): Boolean = code == "200" || code == "401"

    /** Официальный uninstall сохраняет базу; полная очистка Hydra удаляет и её после явного подтверждения пользователя. */
    fun uninstallCommand(): String =
        "curl -fsSL -m 180 ${Installer.shq(scriptUrl())} -o $SCRIPT && chmod 700 $SCRIPT && " +
            ScriptPins.verify(REPO, TAG, "install.sh", SCRIPT) + " && bash $SCRIPT --uninstall < /dev/null; rc=\$?; " +
            "rm -f $SCRIPT; [ \$rc -eq 0 ] && rm -rf $DATA && rm -f $MARK ${OtherPanels.PANEL_STATE}; exit \$rc"

    fun uninstallSteps(fqdn: String = ""): List<Step> = listOf(
        Step("nexora-backup", "Сохранить копию данных NX Panel в ${ServerOps.BACKUP_DIR}",
            "mkdir -p ${ServerOps.BACKUP_DIR} && chmod 700 ${ServerOps.BACKUP_DIR}; if [ -d $DATA ]; then " +
                "cp -a $DATA ${ServerOps.BACKUP_DIR}/nexora-\$(date +%Y%m%d-%H%M%S) || exit 1; fi"),
        Step("nexora-remove", "Удалить NX Panel официальным установщиком и очистить её данные" + (if (fqdn.isNotBlank()) " и сертификат $fqdn" else ""),
            if (fqdn.isBlank()) uninstallCommand() else uninstallCommand(fqdn),
            failHint = "NX Panel удалить не удалось; данные сохранены в ${ServerOps.BACKUP_DIR}"),
    )

    /** Аварийная очистка ноды, если главная панель уже недоступна. Обычное удаление идёт через install-job панели. */
    fun nodeUninstallCommand() =
        "systemctl disable --now nx-node >/dev/null 2>&1; rm -f /etc/systemd/system/nx-node.service /usr/local/bin/nx-node; " +
            "systemctl daemon-reload; rm -rf /opt/nx-node /var/opt/nx-node; rm -f $NODE_MARK; true"

    /** Тело создания API-токена: без ограничений по областям (`scopes` пуст) — токен действует в рамках роли владельца. */
    fun tokenBody() = JSONObject().put("desc", "Hydra").put("scopes", JSONArray()).put("rateLimit", 0).put("expiry", 0)

    fun userBody(name: String) = JSONObject().put("name", name).put("enable", true).put("allTemplates", true)

    fun nodeBody(name: String, target: SshTarget): JSONObject = JSONObject()
        .put("name", name).put("address", target.host.removePrefix("[").removeSuffix("]"))
        .put("port", NODE_PORT).put("linkAddress", target.host.removePrefix("[").removeSuffix("]"))
        .put("isLocal", false).put("remark", "Hydra")
        .put("sshHost", target.host.removePrefix("[").removeSuffix("]")).put("sshPort", target.port).put("sshUser", target.user)

    fun credentials(target: SshTarget): JSONObject = JSONObject()
        .put("sshHost", target.host.removePrefix("[").removeSuffix("]")).put("sshPort", target.port).put("sshUser", target.user)
        .also {
            if (target.password.orEmpty().isNotEmpty()) it.put("password", target.password)
            if (target.privateKey.orEmpty().isNotEmpty()) it.put("privateKey", target.privateKey)
            if (target.keyPassphrase.orEmpty().isNotEmpty()) it.put("passphrase", target.keyPassphrase)
        }

    fun installBody(target: SshTarget, uninstall: Boolean = false): JSONObject = credentials(target)
        .put("method", "script").put("source", "upload").put("installKey", true).put("rememberHost", true).put("uninstall", uninstall)

    /** POST по SSH с телом во временном файле 0600: пароль и setup-token не попадают в командную строку/`ps`. */
    private fun post(ssh: SshSession, url: String, body: JSONObject): JSONObject {
        val suffix = XuiPanel.random(8).lowercase()
        val input = "/tmp/.hydra-nexora-$suffix.json"
        val output = "/tmp/.hydra-nexora-$suffix.out"
        try {
            ssh.upload(body.toString().toByteArray(), input, 384)
            val r = ssh.exec("curl -sS -m 30 -X POST -H 'Content-Type: application/json' --data @$input ${Installer.shq(url)} -o $output -w '%{http_code}'")
            val text = ssh.exec("cat $output 2>/dev/null").out
            val code = r.out.trim().toIntOrNull() ?: 0
            if (code !in 200..299) throw XuiApiException("Nexora HTTP $code ${text.take(200)}")
            return runCatching { JSONObject(text) }.getOrElse { throw XuiApiException("Nexora вернула некорректный JSON") }
        } finally {
            ssh.exec("rm -f $input $output")
        }
    }

    /** Вход веб-сессией и создание долговременного Bearer-токена; открытый текст возвращается только здесь. [insecure] — HTTPS на домен, запрос на 127.0.0.1 (`-k`). */
    fun createToken(ssh: SshSession, localBase: String, username: String, password: String, insecure: Boolean = false): String {
        val base = localBase.trimEnd('/')
        val suffix = XuiPanel.random(8).lowercase()
        val cookies = "/tmp/.hydra-nexora-$suffix.cookie"
        try {
            // post() использует cookie-файл по своему суффиксу, поэтому два запроса выполняются одной curl-сессией ниже.
            val loginIn = "/tmp/.hydra-nexora-$suffix-login.json"; val tokenIn = "/tmp/.hydra-nexora-$suffix-token.json"
            val loginOut = "/tmp/.hydra-nexora-$suffix-login.out"; val tokenOut = "/tmp/.hydra-nexora-$suffix-token.out"
            try {
                ssh.upload(JSONObject().put("username", username).put("password", password).put("remember", true).toString().toByteArray(), loginIn, 384)
                ssh.upload(tokenBody().toString().toByteArray(), tokenIn, 384)
                // без домена — команда байт в байт прежняя (`curl -sS`); с сертификатом на домен запрос к 127.0.0.1 идёт с `-k`
                val k = if (insecure) " -k" else ""
                val r = ssh.exec("curl$k -sS -m 30 -c $cookies -H 'Content-Type: application/json' --data @$loginIn ${Installer.shq("$base/api/login")} -o $loginOut -w '%{http_code}'; " +
                    "curl$k -sS -m 30 -b $cookies -H 'Content-Type: application/json' --data @$tokenIn ${Installer.shq("$base/api/tokens")} -o $tokenOut -w ' %{http_code}'")
                val codes = r.out.trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
                if (codes.size != 2 || codes.any { it !in 200..299 }) {
                    val detail = ssh.exec("cat $loginOut $tokenOut 2>/dev/null").out.take(200)
                    throw XuiApiException("Nexora: вход или создание токена отклонены (${codes.joinToString("/")}) $detail")
                }
                val token = runCatching { JSONObject(ssh.exec("cat $tokenOut").out).getString("token") }.getOrDefault("")
                if (token.isBlank()) throw XuiApiException("NX Panel не выдала API-токен")
                return token
            } finally {
                ssh.exec("rm -f $loginIn $tokenIn $loginOut $tokenOut")
            }
        } finally {
            ssh.exec("rm -f $cookies")
        }
    }
}

/** Стабильный API Nexora `/api/v1` поверх общего Bearer transport (на сервере или напрямую). */
class NexoraApi(
    private val t: XuiTransport,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    data class User(val id: Int, val name: String, val subUrl: String)
    data class Node(val id: Int, val name: String, val status: String, val message: String)
    data class Job(val id: String, val status: String, val message: String)

    private fun objectResponse(raw: String): JSONObject = runCatching { JSONObject(raw.trim()) }
        .getOrElse { throw XuiApiException("Nexora вернула некорректный JSON: ${raw.take(120)}") }

    private fun items(raw: String): List<JSONObject> {
        val trimmed = raw.trim()
        val a = if (trimmed.startsWith("[")) JSONArray(trimmed) else objectResponse(trimmed).optJSONArray("items")
            ?: throw XuiApiException("Nexora: в ответе списка нет items")
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    /** Все страницы стабильного списка, а не только первые 100 записей. */
    private fun list(path: String): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        var offset = 0
        while (true) {
            val raw = t.call("GET", "$path?limit=1000&offset=$offset")
            val page = items(raw)
            result += page
            val total = if (raw.trim().startsWith("[")) page.size else objectResponse(raw).optInt("total", result.size)
            if (page.isEmpty() || result.size >= total) return result
            offset += page.size
        }
    }

    fun me(): JSONObject = objectResponse(t.call("GET", "/api/v1/me"))

    fun users(): List<User> = list("/api/v1/users").map {
        User(it.optInt("id"), it.optString("name"), it.optString("subUrl"))
    }.filter { it.id > 0 && it.name.isNotBlank() }

    fun addUser(name: String): User {
        val o = objectResponse(t.call("POST", "/api/v1/users", NexoraPanel.userBody(name).toString()))
        return User(o.optInt("id"), o.optString("name", name), o.optString("subUrl")).also {
            if (it.id <= 0 || it.subUrl.isBlank()) throw XuiApiException("Nexora не вернула пользователя и его подписку")
        }
    }

    fun user(name: String): User = users().firstOrNull { it.name == name }
        ?: throw XuiApiException("Пользователя «$name» в Nexora нет")

    fun deleteUser(id: Int) { t.call("DELETE", "/api/v1/users/$id") }

    fun nodes(): List<Node> = list("/api/v1/nodes").map {
        Node(it.optInt("id"), it.optString("name"), it.optString("status"), it.optString("message"))
    }.filter { it.id > 0 }

    fun addNode(name: String, target: SshTarget): Int {
        val o = objectResponse(t.call("POST", "/api/v1/nodes", NexoraPanel.nodeBody(name, target).toString()))
        return o.optInt("id").takeIf { it > 0 } ?: nodes().firstOrNull { it.name == name }?.id
            ?: throw XuiApiException("Nexora не вернула номер ноды")
    }

    fun probe(id: Int, target: SshTarget): JSONObject =
        objectResponse(t.call("POST", "/api/v1/nodes/$id/install/probe", NexoraPanel.credentials(target).toString()))

    private fun job(o: JSONObject): Job = Job(o.optString("id"), o.optString("status"), o.optString("message"))

    fun startInstall(id: Int, target: SshTarget, uninstall: Boolean = false): Job =
        job(objectResponse(t.call("POST", "/api/v1/nodes/$id/install", NexoraPanel.installBody(target, uninstall).toString())))

    fun job(id: String, cursor: Int = 0): Triple<Job, List<String>, Int> {
        val o = objectResponse(t.call("GET", "/api/v1/nodes/install/jobs/$id?cursor=$cursor"))
        val lines = o.optJSONArray("lines")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        return Triple(job(o.optJSONObject("job") ?: o), lines, o.optInt("cursor", cursor))
    }

    fun awaitInstall(id: Int, target: SshTarget, uninstall: Boolean = false, onLines: (List<String>) -> Unit = {}): Job {
        val started = startInstall(id, target, uninstall)
        if (started.id.isBlank()) throw XuiApiException("Nexora не вернула номер задания установки")
        if (started.status == "error") throw XuiApiException(started.message.ifBlank { "Задание Nexora завершилось ошибкой" })
        if (started.status == "done") return started
        var cursor = 0
        repeat(150) {
            val (current, lines, next) = job(started.id, cursor)
            onLines(lines); cursor = next
            when (current.status) {
                "done" -> return current
                "error" -> throw XuiApiException(current.message.ifBlank { lines.lastOrNull().orEmpty().ifBlank { "Установка ноды Nexora не удалась" } })
                "running" -> sleep(2000)
                else -> throw XuiApiException("Nexora: неизвестное состояние задания ${current.status}")
            }
        }
        throw XuiApiException("Задание Nexora не завершилось за 5 минут")
    }

    fun waitConnected(id: Int): String? {
        repeat(30) {
            val n = nodes().firstOrNull { it.id == id }
            if (n?.status == "connected") return null
            if (n == null) return "нода удалена"
            if (n.status == "error" && n.message.isNotBlank()) return n.message
            sleep(2000)
        }
        return nodes().firstOrNull { it.id == id }?.message?.ifBlank { null } ?: "нода не подключилась"
    }

    fun deleteNode(id: Int) { t.call("DELETE", "/api/v1/nodes/$id") }
}
