package ru.gidravpn.hydra.proservers

/** Итог операции над сервером. */
sealed interface DeployResult {
    data class Ok(val server: MyServer, val links: List<String> = emptyList()) : DeployResult
    /** [partial] — панель уже стоит на сервере: её данные сохраняем, чтобы вход не пропал (пароль и токен есть только в памяти). */
    data class Failed(val reason: String, val partial: MyServer? = null) : DeployResult
}

/**
 * Сценарии «Моих серверов» поверх SSH-сеанса: проверка, установка служб (AmneziaWG, узел OpenFlux), клиенты, удаление, очистка.
 * Не знает ни об интерфейсе, ни о хранении — вызывающий передаёт сеанс и сохраняет результат.
 */
class MyServerService(private val bundleFor: (arch: String) -> AwgBundle) {

    fun preflight(ssh: SshSession, port: Int): Preflight = PreflightCheck.parse(ssh.exec(PreflightCheck.command(port)).out)

    fun status(ssh: SshSession, iface: String = "awg0"): ServerStatus = ServerOps.parseStatus(ssh.exec(ServerOps.statusCommand(iface)).out)

    /**
     * Сверить запись приложения с сервером (0.8.0-rc4). Сервер — источник правды: копия `/etc/hydra/awg.json` с него
     * побеждает (клиентов могли добавить с другого устройства); если копии нет, а служба стоит — восстанавливаем по конфигу
     * сервера; если службы нет — убираем её из записи.
     * @return обновлённая запись и нужно ли записать копию состояния на сервер (её не было — сервер поставлен rc1–rc3).
     */
    fun reconcile(s: MyServer, st: ServerStatus): Pair<MyServer, Boolean> {
        if (!st.complete) return s to false   // оборванный вывод: не стираем AWG-клиентов, панель и узел OpenFlux
        var r = s.copy(osName = st.osName.ifBlank { s.osName }, arch = st.arch.ifBlank { s.arch })
        var writeState = false
        if (st.awgInstalled) {
            val fromState = st.awgStateJson.takeIf { it.isNotBlank() }?.let(ServerOps::parseAwgState)
            when {
                fromState != null -> {
                    // закрытые ключи клиентов, известные только этому устройству, не теряем
                    val known = s.clients.associateBy { it.publicKey }
                    val merged = fromState.second.map { c -> if (c.privateKey.isEmpty()) known[c.publicKey]?.let { c.copy(privateKey = it.privateKey) } ?: c else c }
                    r = r.copy(awg = fromState.first.copy(host = s.host), clients = merged)
                }
                s.awg != null -> writeState = true
                else -> AwgServerSpec.fromServerConf(st.awgServerConf, s.host)?.let { (spec, cl) -> r = r.copy(awg = spec, clients = cl); writeState = true }
            }
        } else if (s.awg != null) r = r.copy(awg = null, clients = emptyList())

        // сервер Slipstream (0.8.6): исчез с сервера — убираем; стоит, но записи нет — берём под управление по копии
        if (st.slipstreamInstalled) {
            val spec = s.slipstream ?: st.slipstreamStateJson.trim().takeIf { it.startsWith("{") }
                ?.let { runCatching { SlipstreamServerSpec.fromJson(org.json.JSONObject(it)) }.getOrNull() }
            if (spec != null) r = r.copy(slipstream = spec)
        } else if (s.slipstream != null) r = r.copy(slipstream = null)

        // панель, поставленная по SSH, исчезла с сервера — убираем; подключённую без SSH (panelOnly) не трогаем
        if (s.panel != null && !s.panelOnly) {
            val present = when (s.panel.kind) { PanelKind.SUI -> st.suiInstalled; PanelKind.PASARGUARD -> st.pgInstalled; PanelKind.REMNAWAVE -> st.rwInstalled; PanelKind.NEXORA -> st.nexoraInstalled; PanelKind.HIDDIFY -> st.hiddifyInstalled; PanelKind.WDTT -> st.wdttInstalled; PanelKind.ADGUARD -> st.adguardInstalled; else -> st.xuiInstalled }
            if (!present) r = r.copy(panel = null)
        }
        // копия записи панели на сервере (любой вид) — второе устройство берёт панель под управление
        if (r.panel == null && st.panelStateJson.trim().startsWith("{")) {
            runCatching { PanelInstance.fromJson(org.json.JSONObject(st.panelStateJson)) }.getOrNull()
                ?.takeIf { when (it.kind) { PanelKind.SUI -> st.suiInstalled; PanelKind.PASARGUARD -> st.pgInstalled; PanelKind.REMNAWAVE -> st.rwInstalled; PanelKind.NEXORA -> st.nexoraInstalled; PanelKind.HIDDIFY -> st.hiddifyInstalled; PanelKind.WDTT -> st.wdttInstalled; PanelKind.ADGUARD -> st.adguardInstalled; else -> st.xuiInstalled } }
                ?.let { r = r.copy(panel = it) }
        }
        // панель поставлена Hydra с другого устройства — берём под управление по её install-result.env
        if (r.panel == null && st.xuiInstalled && st.xuiByHydra && st.xuiResult.isNotBlank()) {
            val res = XuiPanel.parseResult(st.xuiResult)
            val token = res["XUI_API_TOKEN"].orEmpty()
            val port = res["XUI_PANEL_PORT"]?.toIntOrNull()
            if (token.isNotBlank() && port != null) {
                val path = res["XUI_WEB_BASE_PATH"].orEmpty().trim('/')
                r = r.copy(panel = PanelInstance(PanelKind.XUI3, "http://${if (s.host.contains(':')) "[${s.host}]" else s.host}:$port/$path",
                    res["XUI_USERNAME"].orEmpty(), res["XUI_PASSWORD"].orEmpty(), token, res["XUI_VERSION"].orEmpty()))
            }
        }

        val ofxStates = st.ofxStateJson.mapNotNull { runCatching { OfxNodeSpec.fromJson(org.json.JSONObject(it)) }.getOrNull() }
        val ofx = s.ofx?.takeIf { it.channel in st.ofxChannels } ?: ofxStates.firstOrNull { it.channel in st.ofxChannels }?.copy(host = s.host)
        r = r.copy(ofx = ofx)
        return r to writeState
    }

    // ---------------------------------------------------------------------------------------------------- AmneziaWG

    /** Шаги, которые будут выполнены, — для показа до запуска. */
    fun planPreview(spec: AwgServerSpec, pre: Preflight, openFirewall: Boolean): List<Step> =
        AwgInstallPlan.steps(spec, emptyList(), AwgBundle(pre.arch, dummyBundle()), openFirewall, pre.firewall)

    fun deployAwg(srv: MyServer, generation: AwgGeneration, port: Int, openFirewall: Boolean, pre: Preflight, installer: Installer, onLog: (String) -> Unit): DeployResult {
        val spec = AwgServerSpec.create(srv.host, port, generation)
        val first = AwgServerSpec.newClient("Hydra", spec.nextAddress(emptyList())!!)
        val bundle = try { bundleFor(pre.arch).also { onLog("Серверный пакет AmneziaWG (${pre.arch}) получен, SHA-256 сверены") } }
            catch (e: Exception) { return DeployResult.Failed(e.message ?: "Не удалось получить серверный пакет") }
        installer.addSecret(spec.privateKey); installer.addSecret(first.privateKey); installer.addSecret(first.presharedKey)
        val ok = installer.run(AwgInstallPlan.steps(spec, listOf(first), bundle, openFirewall, pre.firewall))
        if (!ok) return DeployResult.Failed("Установка остановлена")
        return DeployResult.Ok(srv.copy(awg = spec, clients = listOf(first), arch = pre.arch, osName = pre.osName.ifBlank { srv.osName }),
            listOf(spec.clientConf(first)))
    }

    fun addClient(ssh: SshSession, s: MyServer, name: String, installer: Installer): Pair<MyServer, AwgClient>? {
        val spec = s.awg ?: return null
        // R5 (часть 2): перечитываем состояние сервера — клиентов могли добавить с другого устройства
        val st = status(ssh, spec.iface)
        val (fresh, _) = reconcile(s, st)
        val currentSpec = fresh.awg ?: return null
        val currentClients = fresh.clients
        val addr = currentSpec.nextAddress(currentClients.map { it.address }) ?: return null
        val c = AwgServerSpec.newClient(name, addr)
        installer.addSecret(c.privateKey); installer.addSecret(c.presharedKey)
        val all = currentClients + c
        if (!installer.run(AwgInstallPlan.applyClientsSteps(currentSpec, all))) return null
        return fresh.copy(clients = all) to c
    }

    fun removeClient(ssh: SshSession, s: MyServer, name: String, installer: Installer): MyServer? {
        val spec = s.awg ?: return null
        // R5 (часть 2): перечитываем состояние сервера — клиентов могли удалить с другого устройства
        val st = status(ssh, spec.iface)
        val (fresh, _) = reconcile(s, st)
        val currentSpec = fresh.awg ?: return null
        val all = fresh.clients.filterNot { it.name == name }
        if (!installer.run(AwgInstallPlan.applyClientsSteps(currentSpec, all))) return null
        return fresh.copy(clients = all)
    }

    fun uninstallAwg(s: MyServer, installer: Installer): MyServer? =
        s.awg?.let { if (installer.run(AwgInstallPlan.uninstallSteps(it))) s.copy(awg = null, clients = emptyList()) else null }

    fun restartAwg(installer: Installer): Boolean = installer.run(listOf(
        Step("restart", "Перезапустить службу ${AwgInstallPlan.SERVICE}", "systemctl restart ${AwgInstallPlan.SERVICE} && systemctl is-active ${AwgInstallPlan.SERVICE}",
            failHint = "Служба не запустилась (journalctl -u ${AwgInstallPlan.SERVICE})"),
    ))

    // ---------------------------------------------------------------------------------------------------- OpenFlux

    /** Что будет выполнено при установке узла OpenFlux — для показа до запуска (порт выберет `plan` на сервере). */
    fun planPreviewOfx(spec: OfxNodeSpec): List<Step> = OpenFluxNode.fetchSteps() +
        Step("ofx-plan", "Спросить у скрипта план установки и порт (ничего не меняет)", "sh ${OpenFluxNode.SCRIPT} plan") +
        OpenFluxNode.applySteps(spec) + ServerOps.ofxStateSteps(spec)

    fun deployOfx(
        ssh: SshSession, srv: MyServer, channel: String, vyandex: String, mailru: String, cupsonline: String, autoupdate: Boolean,
        installer: Installer, onLog: (String) -> Unit,
    ): DeployResult {
        val key = OfxNodeSpec.newKey()
        installer.addSecret(key)
        var spec = OfxNodeSpec(srv.host, channel, 0, key, vyandex, mailru, cupsonline, autoupdate)
        if (!installer.run(OpenFluxNode.fetchSteps())) return DeployResult.Failed("Установка остановлена")
        // plan: только чтение; порт выбирает скрипт (свободный и не занятый другими каналами)
        val cfg = "/tmp/.hydra-ofx-plan.cfg"
        ssh.upload(spec.config(false).toByteArray(), cfg, 384)
        val plan = ssh.exec(OpenFluxNode.planCommand(cfg))
        val port = OpenFluxNode.portOfPlan(plan.out)
            ?: return DeployResult.Failed(OpenFluxNode.errorOf(plan.out) ?: "Скрипт не предложил порт: ${plan.out.trim().takeLast(200)}")
        onLog("Порт узла: $port/tcp")
        spec = spec.copy(port = port)
        if (!installer.run(OpenFluxNode.applySteps(spec) + ServerOps.ofxStateSteps(spec))) return DeployResult.Failed("Установка остановлена")
        return DeployResult.Ok(srv.copy(ofx = spec), listOf(spec.shareLink(srv.name)))
    }

    fun uninstallOfx(s: MyServer, installer: Installer): MyServer? =
        s.ofx?.let { if (installer.run(OpenFluxNode.removeSteps(it.channel))) s.copy(ofx = null) else null }

    fun restartOfx(s: MyServer, installer: Installer): Boolean = s.ofx?.let {
        installer.run(listOf(Step("restart", "Перезапустить узел OpenFlux «${it.channel}»", OpenFluxNode.restartCommand(it.channel), failHint = "Узел не запустился")))
    } ?: false

    // ---------------------------------------------------------------------------------------------------- Панель 3x-ui (0.8.1)

    /** Что будет выполнено при установке панели — для показа до запуска. [fqdn] (0.8.7) — домен из анкеты: сертификат на домен. */
    fun planPreviewXui(tag: String, openFirewall: Boolean, pre: Preflight, sslIp: Boolean = false, mask: XuiPanel.RealityMask = XuiPanel.RealityMask.VK,
                       transport: XuiPanel.Transport = XuiPanel.Transport.GRPC, customDomain: String = "", fqdn: String = "", host: String = ""): List<Step> {
        // домен из анкеты важнее галочки «сертификат на IP» — как в [deployXui]: установщик выпускает на домен
        val dom = PanelCert.domain(fqdn)
        return XuiPanel.installSteps(XuiPanel.InstallParams(tag, "••••", "••••", 0, "••••", sslIp || dom != null, fqdn), openFirewall, pre.firewall, PanelCert.serverIpv4(host)) + listOf(
            Step("xui-access", "Создать доступ: инбаунд VLESS + ${transport.title} + Reality (маскировка под ${XuiPanel.realitySni(mask, customDomain)}) и клиент — через API панели, по токену",
                "curl … /panel/api/inbounds/add, /panel/api/clients/add"),
            Step("xui-import", "Добавить подписку клиента в «Серверы» — правки на сайте панели будут приходить сами"),
        )
    }

    fun deployXui(
        ssh: SshSession, srv: MyServer, tag: String, accessPort: Int, openFirewall: Boolean, pre: Preflight,
        installer: Installer, sslIp: Boolean = false, mask: XuiPanel.RealityMask = XuiPanel.RealityMask.VK,
        transport: XuiPanel.Transport = XuiPanel.Transport.GRPC, customDomain: String = "", fqdn: String = "", onLog: (String) -> Unit,
    ): DeployResult {
        // сертификат: домен из анкеты (0.8.7) важнее адреса сервера — `XUI_SSL_MODE=domain` силами самого установщика 3x-ui;
        // иначе на IPv4 — профиль shortlived Let's Encrypt, на имя сервера — обычный; IPv6-адрес установщик 3x-ui не поддерживает
        val v4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(srv.host)
        val dom = PanelCert.domain(fqdn)
        val ssl = dom != null || (sslIp && (v4 || ':' !in srv.host))
        val params = XuiPanel.InstallParams(tag, sslIp = ssl, domain = dom ?: if (ssl && !v4) srv.host else "")
        installer.addSecret(params.password); installer.addSecret(params.username)
        if (!installer.run(XuiPanel.installSteps(params, openFirewall, pre.firewall, PanelCert.serverIpv4(srv.host)))) return DeployResult.Failed("Установка остановлена")
        val res = XuiPanel.parseResult(ssh.exec("cat ${XuiPanel.RESULT}").out)
        val token = res["XUI_API_TOKEN"].orEmpty()
        val port = res["XUI_PANEL_PORT"]?.toIntOrNull() ?: params.port
        val path = (res["XUI_WEB_BASE_PATH"] ?: params.webPath).trim('/')
        if (token.isBlank()) return DeployResult.Failed("Установщик не выдал API-токен (${XuiPanel.RESULT})")
        installer.addSecret(token)
        // HTTPS: XUI_ACCESS_URL установщик пишет с https:// даже тогда, когда сертификат не выдался (проверено в rc2 на стенде) —
        // поэтому спрашиваем саму панель: отвечает ли она по https на сервере
        // (панель поднимается несколько секунд; http-запрос к https-панели Go отвечает 400 — его успехом не считаем)
        val https = ssl && ssh.exec("for i in \$(seq 1 20); do for s in https http; do c=\$(curl -sk -o /dev/null -w '%{http_code}' --max-time 5 \$s://127.0.0.1:$port/$path/); " +
            "case \$c in 2*|3*) echo \$s; exit 0;; esac; done; sleep 2; done; echo none").out.trim().lines().lastOrNull() == "https"
        if (ssl) onLog(if (!https) (if (dom != null) "Сертификат на домен выдать не удалось (запись A не указывает на сервер? порт 80 закрыт снаружи?) — панель пока по HTTP"
            else "Сертификат выдать не удалось (порт 80 закрыт снаружи?) — панель пока по HTTP")
            else if (dom != null) "Сертификат на домен $dom выдан — панель и подписка по HTTPS, продлевается само"
            else "Сертификат на IP выдан — панель и подписка по HTTPS")
        val scheme = if (https) "https" else "http"
        val api = XuiApi(SshXuiTransport(ssh, "$scheme://127.0.0.1:$port/$path", token, srv.host))
        try {
            val version = res["XUI_VERSION"].orEmpty().ifBlank { tag }
            waitPanelReady(api, onLog) // служба запущена, но порт панель открывает не сразу; заодно проверяется токен
            onLog("Токен принят, панель отвечает")
            val (priv, pub) = api.newRealityKeys()
            val inboundId = api.addInbound(XuiPanel.defaultInbound(accessPort, priv, pub, mask, remark = "Hydra", transport = transport, customDomain = customDomain))
            if (openFirewall) ServerOps.openPortStep(pre.firewall, "$accessPort/tcp")?.let { installer.run(listOf(it)) }
            val email = "hydra-1"
            val subId = XuiPanel.random(16).lowercase()
            api.addClient(email, subId, listOf(inboundId), flow = "")
            val links = api.links(email)
            if (links.isEmpty()) return DeployResult.Failed("Панель не выдала ссылку клиента")
            onLog("Создан инбаунд VLESS + ${transport.title} + Reality (маскировка под ${XuiPanel.realitySni(mask, customDomain)}) на порту $accessPort и клиент $email")
            // подписка вместо голой ссылки: правки инбаунда на сайте панели приложение заберёт само (запрос владельца 15.10.2026)
            val sub = runCatching { api.subscriptionUrl(srv.host, subId) }.getOrNull()
            if (sub != null) onLog("Подписка клиента: ${sub.substringBeforeLast('/')}/…")
            val panel = PanelInstance(PanelKind.XUI3, "$scheme://${if (srv.host.contains(':')) "[${srv.host}]" else srv.host}:$port/$path",
                params.username, params.password, token, version, inboundId, email, fqdn = dom ?: "")
            installer.run(OtherPanels.stateSteps(panel))
            return DeployResult.Ok(srv.copy(panel = panel), sub?.let { listOf(it) } ?: links)
        } catch (e: Exception) {
            // Не только XuiApiException: панель другой версии отвечает иной формой JSON (JSONException и т. п.).
            val bare = PanelInstance(PanelKind.XUI3, "$scheme://${if (srv.host.contains(':')) "[${srv.host}]" else srv.host}:$port/$path",
                params.username, params.password, token, res["XUI_VERSION"].orEmpty().ifBlank { tag }, fqdn = dom ?: "")
            return DeployResult.Failed("Панель установлена, но доступ создать не удалось: ${e.message ?: e::class.simpleName}. Адрес: http://${srv.host}:$port/$path",
                partial = srv.copy(panel = bare))
        }
    }

    /**
     * HTTPS для уже стоящей панели (3x-ui — 0.8.1-rc1, s-ui и x-ui — 0.8.1-rc2): сертификат Let's Encrypt на IP сервера (или на
     * домен) — [XuiPanel.httpsSteps]. Адрес панели в записи переходит на `https://`; подписки после этого тоже отдаются по HTTPS.
     * Панель не поднялась с сертификатом — пути к нему стираются, панель возвращается на HTTP.
     */
    fun enablePanelHttps(s: MyServer, pre: Preflight, openFirewall: Boolean, installer: Installer): MyServer? {
        val panel = s.panel?.takeIf { it.kind.hydraSiteAccess } ?: return null
        // 0.8.7: панель ставилась с доменом из анкеты — сертификат и здесь выпускается на него, а не на адрес сервера
        val dom = PanelCert.domain(panel.fqdn)
        if (!issueAndApplyCert(s.host, panel, pre, openFirewall, installer, certHost = dom, serverIp = PanelCert.serverIpv4(s.host))) return null
        val upd = panel.copy(baseUrl = XuiPanel.toHttps(panel.baseUrl))
        installer.run(OtherPanels.stateSteps(upd))
        return s.copy(panel = upd)
    }

    @Deprecated("0.8.1-rc2: для всех панелей", ReplaceWith("enablePanelHttps(s, pre, openFirewall, installer)"))
    fun enableXuiHttps(s: MyServer, pre: Preflight, openFirewall: Boolean, installer: Installer): MyServer? =
        s.panel?.takeIf { it.kind == PanelKind.XUI3 }?.let { enablePanelHttps(s, pre, openFirewall, installer) }

    /** [certHost] (0.8.7) — имя, на которое выпускается сертификат, когда оно не адрес сервера (домен из анкеты); по умолчанию — [host]. */
    private fun issueAndApplyCert(host: String, panel: PanelInstance, pre: Preflight, openFirewall: Boolean, installer: Installer, certHost: String? = null,
                                  serverIp: String? = null): Boolean {
        val url = java.net.URL(panel.baseUrl)
        val h = certHost ?: host.removePrefix("[").removeSuffix("]")
        // A-запись домена из анкеты → этот сервер (когда сервер добавлен по адресу); для сертификата на адрес сервера проверки нет
        if (!installer.run(XuiPanel.certIssueSteps(h, openFirewall, pre.firewall, OtherPanels.serviceOf(panel.kind), checkA = if (certHost != null) serverIp else null))) return false
        if (installer.run(XuiPanel.certApplySteps(panel.kind, url.port, url.path))) return true
        installer.run(listOf(certRevertStep(panel.kind)))
        return false
    }

    /** Вернуть панель на HTTP: пути к сертификату в её настройках стираются. */
    fun certRevertStep(kind: PanelKind): Step {
        val svc = OtherPanels.serviceOf(kind)
        return Step("cert-revert", "Вернуть панель на HTTP (с сертификатом она не запустилась)",
            OtherPanels.settingsCommand(kind, listOf("webCertFile", "webKeyFile", "subCertFile", "subKeyFile").associateWith { "" }) + "; systemctl restart $svc")
    }

    /**
     * Закрыть порт панели извне или открыть снова (0.8.1-rc2) — [OtherPanels.listenSteps]. Закрытую панель приложение открывает
     * через SSH-туннель, а API 3x-ui вызывает `curl`-ом на сервере.
     */
    fun setPanelLocal(s: MyServer, local: Boolean, pre: Preflight, installer: Installer): MyServer? {
        // PasarGuard и Remnawave в Hydra слушают только 127.0.0.1 — открыть извне нельзя; слушателем Hiddify из Hydra не управляем
        val panel = s.panel?.takeIf { it.kind.hydraSiteAccess } ?: return null
        if (!installer.run(OtherPanels.listenSteps(panel, local, pre.firewall))) return null
        val upd = panel.copy(local = local)
        installer.run(OtherPanels.stateSteps(upd))
        return s.copy(panel = upd)
    }

    /** После установки панель поднимается несколько секунд: ждём ответ (до ~60 с); неверный токен и ошибки панели — сразу. */
    private fun waitPanelReady(api: XuiApi, onLog: (String) -> Unit) {
        var last: XuiApiException? = null
        repeat(30) {
            try { api.settings(); return } catch (e: XuiApiException) {
                if (!e.message.orEmpty().startsWith("Панель не ответила")) throw e
                last = e
                if (it == 0) onLog("Жду, пока панель начнёт отвечать…")
                Thread.sleep(2000)
            }
        }
        throw last ?: XuiApiException("Панель не ответила")
    }

    /** Удаление панели с сервера (скрипт самой панели, без вопросов); порт панели закрывается, если его открывала Hydra. */
    fun uninstallXui(s: MyServer, installer: Installer): MyServer? {
        val port = runCatching { java.net.URL(s.panel?.baseUrl ?: "").port }.getOrDefault(-1)
        val ok = installer.run(listOfNotNull(
            ServerOps.backupPanelsStep(),
            Step("xui-remove", "Удалить 3x-ui с сервера", "printf 'y\\n' | /usr/bin/x-ui uninstall; test ! -e /usr/local/x-ui/x-ui && rm -f ${ServerOps.XUI_MARK}",
                failHint = "3x-ui не удалось удалить"),
            port.takeIf { it > 0 }?.let { Step("xui-fw-close", "Закрыть порт панели $it/tcp, если его открывала Hydra", ServerOps.closePortCommand("$it/tcp")) },
        ))
        return if (ok) s.copy(panel = null) else null
    }

    // ---------------------------------------------------------------------------------------------------- s-ui, x-ui (0.8.1)

    /** [fqdn] (0.8.7) — домен из анкеты: сертификат Let's Encrypt на него силами acme.sh (общий движок [XuiPanel.certIssueSteps]). */
    fun planPreviewPanel(kind: PanelKind, tag: String, openFirewall: Boolean, pre: Preflight, sslIp: Boolean = false, host: String = "", fqdn: String = ""): List<Step> {
        val s = OtherPanels.spec(kind) ?: return emptyList()
        val h = host.removePrefix("[").removeSuffix("]")
        val dom = PanelCert.domain(fqdn)
        val cert = if (dom != null) XuiPanel.certIssueSteps(dom, openFirewall, pre.firewall, s.service, checkA = PanelCert.serverIpv4(h)) + XuiPanel.certApplySteps(kind)
            else if (sslIp && ':' !in h && h.isNotBlank())
                runCatching { XuiPanel.certIssueSteps(h, openFirewall, pre.firewall, s.service) + XuiPanel.certApplySteps(kind) }.getOrDefault(emptyList()) else emptyList()
        return OtherPanels.installSteps(s, OtherPanels.Params(tag, "••••", "••••", 0, "••••"), openFirewall, pre.firewall) + cert +
            Step("panel-state", "Сохранить копию данных панели на сервере (только для root)")
    }

    /**
     * Установка s-ui / x-ui. [sslIp] (0.8.1-rc2) — сразу HTTPS сертификатом Let's Encrypt на IP или имя сервера; не вышло
     * (порт 80 закрыт снаружи) — панель остаётся на HTTP, сертификат можно получить позже кнопкой «Включить HTTPS».
     * [fqdn] (0.8.7) — домен из анкеты: сертификат на него важнее сертификата на IP.
     */
    fun deployPanel(srv: MyServer, kind: PanelKind, tag: String, openFirewall: Boolean, pre: Preflight, installer: Installer,
                    sslIp: Boolean = false, onLog: (String) -> Unit = {}, fqdn: String = ""): DeployResult {
        val s = OtherPanels.spec(kind) ?: return DeployResult.Failed("Неизвестная панель")
        val p = OtherPanels.Params(tag)
        installer.addSecret(p.password); installer.addSecret(p.username)
        if (!installer.run(OtherPanels.installSteps(s, p, openFirewall, pre.firewall))) return DeployResult.Failed("Установка остановлена")
        val host = if (srv.host.contains(':')) "[${srv.host}]" else srv.host
        val dom = PanelCert.domain(fqdn)
        var panel = PanelInstance(kind, "http://$host:${p.port}/${p.path}/", p.username, p.password, "", tag, fqdn = dom ?: "")
        // IPv6-адрес acme.sh standalone не проверит так же надёжно — сертификат только на IPv4 или имя
        if (dom != null) {
            // 0.8.7: домен из анкеты — сертификат на него ([PanelCert]), панели он передаётся её собственной командой
            if (issueAndApplyCert(srv.host, panel, pre, openFirewall, installer, certHost = dom, serverIp = PanelCert.serverIpv4(srv.host))) {
                panel = panel.copy(baseUrl = XuiPanel.toHttps(panel.baseUrl))
                onLog("Сертификат на домен $dom выдан — панель работает по HTTPS, продлевается само")
            } else onLog("Сертификат на домен выдать не удалось (запись A не указывает на сервер? порт 80 закрыт снаружи?) — панель пока по HTTP, HTTPS можно включить позже")
        } else if (sslIp && ':' !in srv.host) {
            if (issueAndApplyCert(srv.host, panel, pre, openFirewall, installer)) {
                panel = panel.copy(baseUrl = XuiPanel.toHttps(panel.baseUrl))
                onLog("Сертификат выдан — панель работает по HTTPS")
            } else onLog("Сертификат выдать не удалось (порт 80 закрыт снаружи?) — панель пока по HTTP, HTTPS можно включить позже")
        }
        installer.run(OtherPanels.stateSteps(panel))
        return DeployResult.Ok(srv.copy(panel = panel))
    }

    fun planPreviewPasarGuard(fqdn: String = "", host: String = ""): List<Step> =
        PasarGuardPanel.installSteps("••••", fqdn, PanelCert.serverIpv4(host)) + PasarGuardPanel.setupPreviewSteps()

    /**
     * Установка PasarGuard (0.8.2-a3): официальными скриптами — панель и нода в Docker; владелец (логин и пароль придумывает Hydra)
     * — по одноразовому ключу CLI; нода регистрируется в панели. Без домена панель ставится как раньше (`--no-ssl`, API по HTTP
     * на 127.0.0.1); с доменом из анкеты ([fqdn], 0.8.7) — `--ssl-domain`: установщик сам выпускает и продлевает сертификат.
     */
    fun deployPasarGuard(ssh: SshSession, srv: MyServer, installer: Installer, onLog: (String) -> Unit = {}, fqdn: String = ""): DeployResult {
        val nodeKey = java.util.UUID.randomUUID().toString()
        val user = "hy" + XuiPanel.random(6).lowercase(); val pass = PasarGuardPanel.newPassword()
        installer.addSecret(nodeKey); installer.addSecret(pass)
        val dom = PanelCert.domain(fqdn)
        if (!installer.run(PasarGuardPanel.installSteps(nodeKey, dom ?: "", PanelCert.serverIpv4(srv.host)))) return DeployResult.Failed("Установка остановлена")
        val api = PasarGuardApi(ssh, user, pass, dom ?: "")
        try {
            val key = ssh.exec(PasarGuardPanel.tempKeyCommand()).out.trim()
            if (key.isBlank()) return DeployResult.Failed("PasarGuard не выдала ключ владельца")
            installer.addSecret(key)
            api.createOwner(key)
            api.login()
            onLog("Владелец панели создан")
            val ca = ssh.exec("cat ${PasarGuardPanel.NODE_CERT}").out.trim()
            api.addLocalNode(nodeKey, ca)
            onLog(if (api.waitNodeConnected()) "Нода подключена к панели" else "Нода пока не подключилась — проверьте её на сайте панели")
        } catch (e: Exception) {
            val h = if (srv.host.contains(':')) "[${srv.host}]" else srv.host
            return DeployResult.Failed("PasarGuard: ${e.message ?: e::class.simpleName}. Панель установлена — вход сохранён в карточке сервера",
                partial = srv.copy(panel = PanelInstance(PanelKind.PASARGUARD, "http://$h:${PasarGuardPanel.PORT}/dashboard/", user, pass, "", "", local = true, fqdn = dom ?: "")))
        }
        val host = if (srv.host.contains(':')) "[${srv.host}]" else srv.host
        val panel = PanelInstance(PanelKind.PASARGUARD, "http://$host:${PasarGuardPanel.PORT}/dashboard/", user, pass, "", api.version(), local = true, fqdn = dom ?: "")
        if (dom != null) onLog("Сертификат на домен $dom выпущен установщиком PasarGuard и продлевается сам — сайт панели https://$dom:${PasarGuardPanel.PORT}/dashboard/ (если порт открыт в файрволе хостинга)")
        installer.run(OtherPanels.stateSteps(panel))
        return DeployResult.Ok(srv.copy(panel = panel))
    }

    fun planPreviewRemnawave(host: String, fqdn: String = "", publicSite: Boolean = false): List<Step> =
        RemnawavePanel.installSteps(host, fqdn, publicSite, PanelCert.serverIpv4(host)) + RemnawavePanel.setupPreviewSteps()

    /**
     * Установка Remnawave (0.8.2-a3): панель в Docker (закреплённые образы) за Caddy на 127.0.0.1; владелец — регистрацией
     * (открыта, пока владельца нет; наружу панель не видна), нода — с ключом от панели, на адресе шлюза сети Docker.
     * [fqdn] + [publicSite] (0.8.7): сайт Caddy на `https://<домен>` с портами 80/443 наружу — Caddy сам выпускает и продлевает.
     */
    fun deployRemnawave(ssh: SshSession, srv: MyServer, installer: Installer, onLog: (String) -> Unit = {}, fqdn: String = "", publicSite: Boolean = false): DeployResult {
        val user = "hy" + XuiPanel.random(6).lowercase(); val pass = RemnawavePanel.newPassword()
        installer.addSecret(pass)
        val dom = PanelCert.domain(fqdn)
        val public = publicSite && dom != null
        if (!installer.run(RemnawavePanel.installSteps(srv.host, dom ?: "", public, PanelCert.serverIpv4(srv.host)))) return DeployResult.Failed("Установка остановлена")
        val api = RemnawaveApi(ssh, user, pass)
        try {
            api.register()
            onLog("Владелец панели создан")
            val key = api.secretKey()
            installer.addSecret(key)
            if (!installer.run(RemnawavePanel.nodeSteps(key))) return DeployResult.Failed("Нода Remnawave не запустилась")
            val gw = ssh.exec("docker network inspect remnawave-network -f '{{range .IPAM.Config}}{{.Gateway}} {{end}}'").out.trim().split(' ').firstOrNull { it.contains('.') } ?: "172.17.0.1"
            api.addLocalNode(gw)
            onLog(if (api.waitNodeConnected()) "Нода подключена к панели" else "Нода пока не подключилась — проверьте её на сайте панели")
        } catch (e: Exception) {
            val h = if (srv.host.contains(':')) "[${srv.host}]" else srv.host
            return DeployResult.Failed("Remnawave: ${e.message ?: e::class.simpleName}. Панель установлена — вход сохранён в карточке сервера",
                partial = srv.copy(panel = PanelInstance(PanelKind.REMNAWAVE, "http://$h:${RemnawavePanel.WEB_PORT}/", user, pass, "", RemnawavePanel.TAG, local = true, fqdn = dom ?: "")))
        }
        val host = if (srv.host.contains(':')) "[${srv.host}]" else srv.host
        val panel = PanelInstance(PanelKind.REMNAWAVE, "http://$host:${RemnawavePanel.WEB_PORT}/", user, pass, "", RemnawavePanel.TAG, local = true, fqdn = dom ?: "")
        if (public) onLog("Сертификат на домен $dom выпускает и продлевает Caddy — сайт панели https://$dom/ (порты 80 и 443 открыты)")
        installer.run(OtherPanels.stateSteps(panel))
        return DeployResult.Ok(srv.copy(panel = panel))
    }

    /** [fqdn] (0.8.7) — домен из анкеты: в план добавляются выпуск сертификата и включение HTTPS панели ([NexoraPanel.tlsSteps]). */
    fun planPreviewNexora(fqdn: String = "", openFirewall: Boolean = false, pre: Preflight? = null, host: String = ""): List<Step> {
        val dom = PanelCert.domain(fqdn)
        return NexoraPanel.installSteps() + NexoraPanel.setupPreviewSteps() +
            (if (dom != null) NexoraPanel.tlsSteps(dom, 0, openFirewall, pre?.firewall ?: "", PanelCert.serverIpv4(host)) else emptyList())
    }

    /**
     * NX Panel: официальный установщик, первичная настройка CLI (`migrate` + `ingress reset`) и Bearer API v1.
     * [fqdn] (0.8.7) — домен из анкеты: после `ingress reset` (он сбрасывает TLS) выпускается сертификат и включается HTTPS
     * ([NexoraPanel.tlsSteps]); API-вызовы с сервера идут по `https://127.0.0.1` с `-k` (сертификат на домен).
     */
    fun deployNexora(ssh: SshSession, srv: MyServer, installer: Installer, onLog: (String) -> Unit = {}, fqdn: String = "",
                     openFirewall: Boolean = false, pre: Preflight? = null): DeployResult {
        val user = "hy" + XuiPanel.random(6).lowercase()
        val pass = "Hx1!" + XuiPanel.random(16)
        val port = 20000 + java.security.SecureRandom().nextInt(40000)
        installer.addSecret(pass)
        if (!installer.run(NexoraPanel.installSteps())) return DeployResult.Failed("Установка остановлена")
        val host = if (':' in srv.host) "[${srv.host}]" else srv.host
        val base = "http://$host:$port/"
        val local = "http://127.0.0.1:$port"
        val dom = PanelCert.domain(fqdn)
        fun bare(token: String = "", https: Boolean = false) = PanelInstance(PanelKind.NEXORA, if (https) XuiPanel.toHttps(base) else base, user, pass, token, NexoraPanel.TAG, local = true, fqdn = dom ?: "")
        try {
            // NX 0.1.x: владелец создаётся CLI без браузера, слушатель переводится на петлю — вместо JSON /api/setup.
            if (!installer.run(listOf(
                    Step("nexora-migrate", "Создать владельца панели без браузера", NexoraPanel.migrateCommand(user, pass),
                        failHint = "nx-panel migrate не удался — посмотрите журнал на сервере"),
                    Step("nexora-ingress", "Перевести панель на 127.0.0.1:$port", NexoraPanel.ingressCommand(port),
                        failHint = "nx-panel ingress reset не удался — панель не слушает петлю"),
                // `ingress reset` печатает «restart the panel to apply»: без перезапуска панель держит прежний слушатель
                // (проверено на стенде 30.12.2026, v0.4.2) и проба готовности по новому порту не проходит
                Step("nexora-restart", "Перезапустить NX Panel", NexoraPanel.restartCommand(),
                    failHint = "NX Panel не перезапустилась — посмотрите journalctl -u nx-panel"),
                ))) return DeployResult.Failed("Настройка NX Panel остановлена", partial = srv.copy(panel = bare()))
            onLog("Владелец панели создан; жду перезапуск NX Panel…")
            // NX v0.3.0/v0.4.2 (проверено на стенде 30.12.2026): `/api/login` принимает только POST — на GET панель отвечает 404,
            // и проба готовности по нему никогда не проходила. Готовность проверяется GET `/api/v1/me` (401 без токена).
            var ready = false
            repeat(30) {
                val r = ssh.exec(NexoraPanel.readyCommand(local))
                if (NexoraPanel.isReady(r.out.trim())) { ready = true; return@repeat }
                Thread.sleep(2000)
            }
            if (!ready) throw XuiApiException("Панель не начала отвечать после первичной настройки")
            // 0.8.7: домен из анкеты — сертификат и HTTPS панели (после ingress reset: он сбрасывает TLS)
            var https = false
            if (dom != null) {
                val fw = pre?.firewall ?: ""
                if (installer.run(NexoraPanel.tlsSteps(dom, port, openFirewall, fw, PanelCert.serverIpv4(srv.host)))) { https = true; onLog("Сертификат на домен $dom выпущен — панель по HTTPS, продлевается само") }
                else onLog("Сертификат на домен $dom получить не удалось (запись A не указывает на сервер? порт 80 закрыт снаружи?) — панель работает по HTTP, как без домена")
            }
            // с HTTPS панель слушает TLS и на петле: запросы с сервера — https://127.0.0.1 с -k (сертификат на домен); через туннель сайт открывается так же
            val apiLocal = if (https) XuiPanel.toHttps(local) else local
            val token = NexoraPanel.createToken(ssh, apiLocal, user, pass, insecure = https)
            installer.addSecret(token)
            NexoraApi(SshXuiTransport(ssh, apiLocal, token, srv.host)).me()
            val panel = bare(token, https)
            installer.run(OtherPanels.stateSteps(panel))
            onLog("API-токен Hydra создан; панель доступна через защищённый туннель")
            return DeployResult.Ok(srv.copy(panel = panel))
        } catch (e: Exception) {
            return DeployResult.Failed("NX Panel: ${e.message ?: e::class.simpleName}. Панель установлена — вход сохранён в карточке сервера",
                partial = srv.copy(panel = bare()))
        }
    }

    /** [fqdn] (0.8.7) — домен из анкеты: в план добавляются шаги домена и сертификата ([HiddifyPanel.domainSteps]). */
    fun planPreviewHiddify(fqdn: String = "", host: String = ""): List<Step> =
        HiddifyPanel.installSteps() + (PanelCert.domain(fqdn)?.let { HiddifyPanel.domainSteps(it, PanelCert.serverIpv4(host)) } ?: emptyList()) + listOf(HiddifyPanel.markStep())

    /**
     * Hiddify-Manager: официальный выпуск закреплённого тега + `install.sh --no-gui`. Логина и API-токена у Hydra нет — адрес
     * сайта (с секретным путём) читается из `hiddify admin`; пользователям и подключениями управляют на сайте панели.
     * [fqdn] (0.8.7) — домен из анкеты: панель сама выпускает на него сертификат и продлевает ([HiddifyPanel.domainSteps]).
     */
    fun deployHiddify(ssh: SshSession, srv: MyServer, installer: Installer, onLog: (String) -> Unit = {}, fqdn: String = ""): DeployResult {
        val dom = PanelCert.domain(fqdn)
        // установка и домен — двумя запусками: неудачный выпуск сертификата не должен откатывать поставленную панель
        // (Installer.run откатывает успешно выполненные шаги только своего запуска); метка ставится один раз — после домена
        if (!installer.run(HiddifyPanel.installSteps().let { if (dom != null) it.dropLast(1) else it })) return DeployResult.Failed("Установка остановлена")
        val domainOk = dom == null || installer.run(HiddifyPanel.domainSteps(dom, PanelCert.serverIpv4(srv.host)))
        if (dom != null) installer.run(listOf(HiddifyPanel.markStep()))
        val host = if (':' in srv.host) "[${srv.host}]" else srv.host
        // адрес сайта (с секретным путём в нём) печатает `hiddify admin`; не прочёлся — в карточке останется адрес сервера
        val site = runCatching { ssh.exec(HiddifyPanel.adminCommand()) }.getOrNull()?.out?.let { HiddifyPanel.adminUrl(it) }
        site?.let { installer.addSecret(it) }
        val panel = PanelInstance(PanelKind.HIDDIFY, site ?: "http://$host/", "", "", "", HiddifyPanel.TAG, fqdn = dom ?: "")
        installer.run(OtherPanels.stateSteps(panel))
        onLog(if (site != null) "Панель установлена; адрес сайта — на карточке сервера" else
            "Панель установлена; адрес сайта и вход смотрите на сервере командой «hiddify admin»")
        if (dom != null) onLog(if (domainOk) "Домен $dom добавлен в панель: сертификат Let's Encrypt выдан, панель продлевает его сама"
            else "Сертификат на $dom пока не выдан (A-запись не указывает на сервер? порты 80/443 закрыты?) — панель продолжит попытки сама; установка завершена")
        return DeployResult.Ok(srv.copy(panel = panel))
    }

    /** Сервер WDTT: план до запуска — с паролем-заглушкой (настоящий придумывается в момент установки). */
    fun planPreviewWdtt(arch: String, firewall: String, sshPort: Int): List<Step> =
        WdttServerPanel.installSteps(arch, sshPort, firewall, WdttServerPanel.PREVIEW_PASSWORD)

    /**
     * Сервер WDTT ([WdttServerPanel], 0.8.6-b): бинарник из релиза Hydra + закреплённый `deploy.sh` апстрима. Пароль владельца
     * придумывает Hydra (он же — пароль подключения), токен админ-панели и отпечаток её сертификата читаются с сервера после
     * установки. Готовая ссылка `qwdtt://config` уходит в «Серверы» — подключаться можно сразу.
     */
    fun deployWdtt(ssh: SshSession, srv: MyServer, installer: Installer, openFirewall: Boolean, pre: Preflight, onLog: (String) -> Unit = {}): DeployResult {
        val password = WdttServerPanel.newPassword()
        installer.addSecret(password)
        if (!installer.run(WdttServerPanel.installSteps(pre.arch, srv.sshPort, if (openFirewall) pre.firewall else "", password)))
            return DeployResult.Failed("Установка остановлена")
        val host = if (':' in srv.host) "[${srv.host}]" else srv.host
        // токен и отпечаток админ-панели; не прочитались — панель всё равно работает (вход по токену из /etc/wdtt/admin.token)
        val admin = runCatching { ssh.exec(WdttServerPanel.adminCommand()) }.getOrNull()?.out?.let { WdttServerPanel.parseAdmin(it) }
        admin?.let { installer.addSecret(it.first) }
        val panel = PanelInstance(PanelKind.WDTT, WdttServerPanel.adminUrl(host), "", password,
            admin?.let { "${it.first}|${it.second}" } ?: "", WdttServerPanel.ASSET_VERSION)
        installer.run(OtherPanels.stateSteps(panel))
        onLog(if (admin != null) "Сервер WDTT установлен; адрес админ-панели, токен и отпечаток сертификата — на карточке сервера"
            else "Сервер WDTT установлен; токен админ-панели — на сервере в /etc/wdtt/admin.token")
        return DeployResult.Ok(srv.copy(panel = panel), listOfNotNull(WdttServerPanel.clientLink(srv.name, srv.host, password)))
    }

    /** [fqdn] (0.8.7) — домен из анкеты: в план добавляются выпуск сертификата, HTTPS и DoH/DoT ([AdGuardPanel.tlsSteps]). */
    fun planPreviewAdGuard(arch: String, firewall: String, fqdn: String = "", host: String = ""): List<Step> =
        AdGuardPanel.installSteps(arch, firewall, AdGuardPanel.PREVIEW_USER, AdGuardPanel.PREVIEW_PASSWORD, fqdn = fqdn, serverIp = PanelCert.serverIpv4(host))

    /**
     * AdGuard Home v1.0.3 ([AdGuardPanel], 0.8.7): выпуск GitHub закреплён хешем, служба — штатной командой программы, первая
     * настройка — без мастера. Логин и пароль администратора придумывает Hydra (пароль показывается один раз, в журнале
     * установки); копия записи — `/etc/hydra/panel.json`. Сайт — через туннель; подключений в «Серверы» не добавляется.
     * [fqdn] (0.8.7) — домен из анкеты: сертификат Let's Encrypt на него (acme.sh, продление — само с перезапуском панели),
     * HTTPS и DoH/DoT панели; порты 443/853 открываются в файрволе только вместе с галочкой «открыть порты».
     */
    fun deployAdGuard(ssh: SshSession, srv: MyServer, installer: Installer, openFirewall: Boolean, pre: Preflight, onLog: (String) -> Unit = {},
                      fqdn: String = "", dnsPort: Int = 53): DeployResult {
        val user = AdGuardPanel.newUser(); val password = AdGuardPanel.newPassword()
        installer.addSecret(password)
        val dom = PanelCert.domain(fqdn)
        if (!installer.run(AdGuardPanel.installSteps(pre.arch, if (openFirewall) pre.firewall else "", user, password, dnsPort, dom ?: "", serverIp = PanelCert.serverIpv4(srv.host))))
            return DeployResult.Failed("Установка остановлена")
        val panel = PanelInstance(PanelKind.ADGUARD, AdGuardPanel.siteUrl(srv.host), user, password, "", AdGuardPanel.VERSION, fqdn = dom ?: "")
        installer.run(OtherPanels.stateSteps(panel))
        onLog("AdGuard Home установлена: DNS-сервер на порту $dnsPort, сайт — кнопкой «Открыть панель» (через туннель). Логин и пароль администратора — на карточке сервера")
        if (dom != null) onLog("Сертификат на $dom выпущен: шифрованный DNS — DoH https://$dom:${AdGuardPanel.HTTPS_PORT}/dns-query и DoT $dom:${AdGuardPanel.DOT_PORT} " +
            "(порты открыты, если включена галочка «открыть порты»; сертификат продлевается и панель перезапускается автоматически)")
        return DeployResult.Ok(srv.copy(panel = panel), emptyList())
    }

    /** «Свой домен и сертификат» (0.8.7, [AdGuardTls]): план до запуска — с данными администратора записанной панели (в команды
     *  они не входят — только в файлы входа 0600). Домен должен быть указан пользователем заранее. */
    fun planPreviewAdGuardTls(arch: String, firewall: String, srv: MyServer, r: AdGuardTlsRequest): List<Step> {
        val panel = srv.panel?.takeIf { it.kind == PanelKind.ADGUARD } ?: throw IllegalArgumentException("Сначала установите AdGuard Home на этом сервере")
        return AdGuardTls.steps(arch, firewall, panel.username, panel.password, r)
    }

    /**
     * «Свой домен и сертификат» для AdGuard Home v1.0.3 ([AdGuardTls], 0.8.7): сертификат Let's Encrypt выпускает закреплённый
     * lego, панель получает файлы сертификата и включает DoH/DoT/DoQ — только выбранные; продление — таймер systemd.
     * Токен Cloudflare и пароль администратора — файлами 0600, в журнал не попадают. Подключений в «Серверы» не добавляется.
     */
    fun deployAdGuardTls(srv: MyServer, installer: Installer, pre: Preflight, r: AdGuardTlsRequest, onLog: (String) -> Unit = {}): DeployResult {
        val panel = srv.panel?.takeIf { it.kind == PanelKind.ADGUARD } ?: return DeployResult.Failed("Сначала установите AdGuard Home на этом сервере")
        installer.addSecret(panel.password)
        installer.addSecret(r.cloudflareToken)
        // в файрволе открываются только порты служб, выбранных пользователем (флажки DoH/DoT/DoQ), — как в показанном плане
        if (!installer.run(AdGuardTls.steps(pre.arch, pre.firewall, panel.username, panel.password, r))) return DeployResult.Failed("Настройка остановлена")
        val ep = AdGuardTls.Endpoints(r.primaryHost, r.doh, r.dot, r.doq)
        onLog("Сертификат выпущен и продлевается сам. Адреса для устройств: " + listOfNotNull(ep.dohUrl?.let { "DoH $it" }, ep.dotUrl?.let { "DoT $it" }).joinToString(", "))
        return DeployResult.Ok(srv, emptyList())
    }

    /** Убрать настройку «Своего домена» с сервера, оставив AdGuard Home и обычный DNS работающими (0.8.7). */
    fun uninstallAdGuardTls(s: MyServer, installer: Installer): MyServer? {
        val panel = s.panel?.takeIf { it.kind == PanelKind.ADGUARD } ?: return null
        return if (installer.run(AdGuardTls.uninstallSteps(panel.username, panel.password))) s else null
    }

    /** Удалить панель любого вида с сервера; порт панели закрывается, если его открывала Hydra. */
    fun uninstallPanel(s: MyServer, installer: Installer): MyServer? {
        val panel = s.panel ?: return null
        // 0.8.7: домен из анкеты — вместе с панелью снимается и её запись acme.sh (файлы сертификата; там, где продление ведёт сама панель, — только её каталог)
        val fqdn = panel.fqdn
        if (panel.kind == PanelKind.HIDDIFY) return if (installer.run(HiddifyPanel.uninstallSteps())) s.copy(panel = null) else null
        if (panel.kind == PanelKind.WDTT) return if (installer.run(WdttServerPanel.uninstallSteps())) s.copy(panel = null) else null
        // сертификат «Своего домена» снимается вместе с панелью (uninstallCommand); порты шифрованного DNS закрываются, если их открывала Hydra
        if (panel.kind == PanelKind.ADGUARD) return if (installer.run(AdGuardPanel.uninstallSteps(fqdn) + AdGuardTls.closePortsSteps())) s.copy(panel = null) else null
        if (panel.kind == PanelKind.XUI3) return uninstallXui(s, installer)?.also { installer.run(listOf(Step("panel-state-rm", "Удалить копию данных панели", "rm -f ${OtherPanels.PANEL_STATE}"))) }
        if (panel.kind == PanelKind.PASARGUARD) return if (installer.run(listOf(ServerOps.backupPanelsStep(),
                Step("panel-remove", "Удалить PasarGuard (панель и ноду) с сервера" + (if (fqdn.isNotBlank()) " и сертификат $fqdn" else ""), PasarGuardPanel.uninstallCommand(fqdn) + "; test ! -e ${PasarGuardPanel.DIR}", failHint = "Панель удалить не удалось"),
                Step("panel-fw-close", "Закрыть порты подключений PasarGuard, если их открывала Hydra", PasarGuardPanel.closePortsCommand()))))
            s.copy(panel = null) else null
        if (panel.kind == PanelKind.NEXORA) return if (installer.run(NexoraPanel.uninstallSteps(fqdn))) s.copy(panel = null) else null
        if (panel.kind == PanelKind.REMNAWAVE) return if (installer.run(listOf(
                Step("panel-backup", "Сохранить копию базы панели (пользователи, настройки) в ${ServerOps.BACKUP_DIR}", RemnawavePanel.backupCommand()),
                Step("panel-remove", "Удалить Remnawave (панель и ноду) с сервера", RemnawavePanel.uninstallCommand(fqdn) + "; test ! -e ${RemnawavePanel.DIR}", failHint = "Панель удалить не удалось"),
                Step("panel-fw-close", "Закрыть порты подключений Remnawave, если их открывала Hydra", PasarGuardPanel.closePortsCommand(RemnawavePanel.PORTS)))))
            s.copy(panel = null) else null
        val spec = OtherPanels.spec(panel.kind) ?: return null
        val port = runCatching { java.net.URL(panel.baseUrl).port }.getOrDefault(-1)
        val ok = installer.run(listOfNotNull(
            ServerOps.backupPanelsStep(),
            Step("panel-remove", "Удалить ${panel.kind.title} с сервера" + (if (fqdn.isNotBlank()) " и сертификат $fqdn" else ""), OtherPanels.uninstallCommand(spec) + (PanelCert.revokeCommand(panel.kind, fqdn)?.let { "; $it" } ?: "") + "; test ! -e ${spec.home}", failHint = "Панель удалить не удалось"),
            port.takeIf { it > 0 }?.let { Step("panel-fw-close", "Закрыть порт панели $it/tcp, если его открывала Hydra", ServerOps.closePortCommand("$it/tcp")) },
        ))
        return if (ok) s.copy(panel = null) else null
    }

    /** [fqdn] (0.8.7) — домен панели из карточки: PasarGuard с сертификатом слушает HTTPS на петле (`curl -k`). */
    fun restartPanel(kind: PanelKind, installer: Installer, fqdn: String = ""): Boolean {
        val dom = PanelCert.domain(fqdn)
        if (kind == PanelKind.PASARGUARD) return installer.run(listOf(Step("restart", "Перезапустить панель и ноду PasarGuard",
            "cd ${PasarGuardPanel.DIR} && docker compose -p pasarguard restart >/dev/null 2>&1 && cd ${PasarGuardPanel.NODE_DIR} && docker compose restart >/dev/null 2>&1 && sleep 5 && " +
                "curl ${if (dom != null) "-ks" else "-s"} -o /dev/null -w '%{http_code}' -X POST ${if (dom != null) "https" else "http"}://127.0.0.1:${PasarGuardPanel.PORT}/api/admin/token",
            accept = { it.out.trim().startsWith("4") || it.out.trim().startsWith("2") }, failHint = "Панель не запустилась (docker compose -p pasarguard logs)")))
        if (kind == PanelKind.REMNAWAVE) return installer.run(listOf(Step("restart", "Перезапустить панель и ноду Remnawave",
            "cd ${RemnawavePanel.DIR} && docker compose restart >/dev/null 2>&1 && cd ${RemnawavePanel.NODE_DIR} && docker compose restart >/dev/null 2>&1; " +
                "for i in \$(seq 1 30); do c=\$(curl -s -o /dev/null -w '%{http_code}' ${RemnawaveApi.HEADERS} http://127.0.0.1:${RemnawavePanel.API_PORT}/api/auth/status); [ \"\$c\" = 200 ] && break; sleep 3; done; echo \$c",
            accept = { it.out.trim().endsWith("200") }, failHint = "Панель не запустилась (cd ${RemnawavePanel.DIR} && docker compose logs)")))
        if (kind == PanelKind.NEXORA) return installer.run(listOf(Step("restart", "Перезапустить панель Nexora",
            "systemctl restart ${NexoraPanel.SERVICE} && systemctl is-active ${NexoraPanel.SERVICE}", failHint = "Панель не запустилась (journalctl -u ${NexoraPanel.SERVICE})")))
        if (kind == PanelKind.HIDDIFY) return installer.run(listOf(Step("restart", "Перезапустить Hiddify-Manager", HiddifyPanel.restartCommand(),
            accept = { it.out.trim().lines().lastOrNull() == "active" }, failHint = "Панель не запустилась (journalctl -u ${HiddifyPanel.SERVICE})")))
        if (kind == PanelKind.WDTT) return installer.run(listOf(Step("restart", "Перезапустить сервер WDTT", WdttServerPanel.restartCommand(),
            accept = { it.out.trim().lines().lastOrNull() == "active" }, failHint = "Сервер WDTT не запустился (journalctl -u ${WdttServerPanel.SERVICE})")))
        if (kind == PanelKind.ADGUARD) return installer.run(listOf(Step("restart", "Перезапустить AdGuard Home", AdGuardPanel.restartCommand(),
            accept = { it.out.trim().lines().lastOrNull() == "active" }, failHint = "AdGuard Home не запустилась (journalctl -u ${AdGuardPanel.SERVICE})")))
        val svc = OtherPanels.spec(kind)?.service ?: "x-ui"
        return installer.run(listOf(Step("restart", "Перезапустить панель", "systemctl restart $svc && systemctl is-active $svc", failHint = "Панель не запустилась (journalctl -u $svc)")))
    }

    fun restartXui(installer: Installer): Boolean = installer.run(listOf(
        Step("restart", "Перезапустить панель 3x-ui", "systemctl restart x-ui && systemctl is-active x-ui", failHint = "Панель не запустилась (journalctl -u x-ui)"),
    ))

    // ---------------------------------------------------------------------------------------------------- Slipstream (0.8.6)

    /** План до запуска; [IllegalArgumentException] — домен или порт не годятся (текст показывается пользователю). */
    fun planPreviewSlipstream(arch: String, sshPort: Int, firewall: String, domain: String, socksPort: Int): List<Step> =
        SlipstreamServerPanel.installSteps(arch, sshPort, firewall, SlipstreamServerSpec.create(domain, socksPort))

    /** Сервер Slipstream: службы microsocks + slipstream, самоподписанный сертификат; готовая ссылка уходит в «Серверы». */
    fun deploySlipstream(srv: MyServer, installer: Installer, openFirewall: Boolean, pre: Preflight, domain: String, socksPort: Int, onLog: (String) -> Unit = {}): DeployResult {
        val spec = try { SlipstreamServerSpec.create(domain, socksPort) } catch (e: IllegalArgumentException) { return DeployResult.Failed(e.message ?: "Неверный домен") }
        val steps = try { SlipstreamServerPanel.installSteps(pre.arch, srv.sshPort, if (openFirewall) pre.firewall else "", spec) }
            catch (e: IllegalArgumentException) { return DeployResult.Failed(e.message ?: "Сервер Slipstream нельзя поставить") }
        if (!installer.run(steps)) return DeployResult.Failed("Установка остановлена")
        onLog("Сервер Slipstream установлен: домен ${spec.domain}; ссылка подключения добавлена в «Серверы» (только ПК на Linux)")
        return DeployResult.Ok(srv.copy(slipstream = spec, arch = pre.arch, osName = pre.osName.ifBlank { srv.osName }),
            listOfNotNull(SlipstreamServerPanel.clientLink(srv.name, srv.host, spec)))
    }

    fun restartSlipstream(installer: Installer): Boolean = installer.run(listOf(Step("restart", "Перезапустить сервер Slipstream", SlipstreamServerPanel.restartCommand(),
        accept = { it.out.trim().lines().lastOrNull() == "active" }, failHint = "Сервер Slipstream не запустился (journalctl -u ${SlipstreamServerPanel.SERVICE})")))

    fun uninstallSlipstream(s: MyServer, installer: Installer): MyServer? =
        if (installer.run(SlipstreamServerPanel.uninstallSteps())) s.copy(slipstream = null) else null

    // ---------------------------------------------------------------------------------------------------- Сервер целиком

    /** Полная очистка сервера от всего, что ставила Hydra; запись остаётся (с ней можно снова что-то поставить). */
    fun wipe(s: MyServer, installer: Installer): MyServer? =
        if (installer.run(ServerOps.wipeSteps())) s.copy(awg = null, ofx = null, panel = null, nodeOf = null, slipstream = null, clients = emptyList()) else null

    /** Перезагрузка сервера: команда уходит в фон, сеанс закрывается сам. */
    fun reboot(ssh: SshSession) { ssh.exec("nohup sh -c 'sleep 2; systemctl reboot' >/dev/null 2>&1 &") }

    private fun dummyBundle(): Map<String, BundleFile> =
        listOf("amneziawg-go", "awg", "awg-quick").associateWith { BundleFile(it, ByteArray(0), "") }
}
