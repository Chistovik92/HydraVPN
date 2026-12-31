package ru.gidravpn.hydra.desktop

import org.json.JSONObject
import ru.gidravpn.hydra.proservers.*
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Домен панели из анкеты (0.8.7, [ServiceForm.fqdn]): валидация, инъекция домена в скрипты каждой панели, кавычки для
 * враждебного домена, порядок шагов, откат, продление с перезапуском панели, прежние планы при пустом домене байт в байт,
 * WDTT без домена, срок сертификата.
 */
class PanelDomainPlanTest {
    private val d = "panel.example.com"
    private val pw = "p" + "x".repeat(39)
    private fun List<Step>.ids() = map { it.id }
    private fun List<Step>.cmd(id: String) = single { it.id == id }.command!!
    /** [Step] без `equals` — планы сравниваются по id, командам, откатам и загружаемым файлам (секреты `rw-env` случайны — только факт наличия). */
    private fun List<Step>.snapshot() = map { listOf(it.id, it.title, it.command, it.rollback,
        it.upload?.let { u -> if (it.id == "rw-env") "${u.path}:<secrets>" else "${u.path}:${String(u.data)}" }) }

    // ------------------------------------------------------------------------------------------------------ валидация

    @Test fun fqdnAcceptsNormalNamesAndNormalizes() {
        assertEquals("panel.example.com", Fqdn.normalize(" Panel.Example.COM "))
        assertEquals("panel.example.com", Fqdn.normalize("panel.example.com."), "абсолютная запись (точка в конце) принимается и нормализуется")
        assertEquals("xn--e1afmkfd.xn--p1ai", Fqdn.normalize("пример.рф"), "кириллица → punycode")
        assertEquals("", Fqdn.of("   "), "пустое поле — без домена")
        assertNull(Fqdn.normalize(""))
        assertTrue(Fqdn.valid(""), "пустое поле — допустимо (панель без домена)")
        assertEquals(d, PanelCert.domain(" $d "))
        assertNull(PanelCert.domain(""))
    }

    @Test fun fqdnRejectsJunk() {
        for (bad in listOf("https://panel.example.com", "panel.example.com/", "panel.example.com:443", "localhost", "1.2.3.4", "a b", "ex;ample.com", "dom'ain.com", "\$(id).com", "a..b", "-lead.com", "under_score.com")) {
            assertNull(Fqdn.normalize(bad), "должен быть отвергнут: $bad")
            assertFalse(Fqdn.valid(bad), bad)
        }
        val e = assertFailsWith<IllegalArgumentException> { Fqdn.of("https://x.com") }
        assertEquals(Fqdn.INVALID, e.message)
    }

    @Test fun domainIsNeverTakenFromUnvalidatedInput() {
        // даже прямой вызов с «враждебным» значением не соберёт команды
        assertFailsWith<IllegalArgumentException> { AdGuardPanel.installSteps("amd64", "ufw", "hyabc123", pw, fqdn = "a;b.com") }
        assertFailsWith<IllegalArgumentException> { NexoraPanel.tlsSteps("a;b.com", 2095) }
        assertFailsWith<IllegalArgumentException> { HiddifyPanel.domainSteps("\$(id)", null) }
        assertFailsWith<IllegalArgumentException> { PanelCert.issueSteps(PanelKind.NEXORA, "\$(id)", false, "none", "true") }
        assertFailsWith<IllegalArgumentException> { PanelCert.revokeCommand(PanelKind.NEXORA, "\$(id)") }
        assertFailsWith<IllegalArgumentException> { RemnawavePanel.caddyfile("\$(id)", true) }
    }

    // -------------------------------------------------------------------------------------------------- общий движок

    @Test fun certIssueStepsWithDomainHaveNoShortlivedProfileAndReloadPanel() {
        val steps = PanelCert.issueSteps(PanelKind.ADGUARD, d, openFirewall = false, firewall = "ufw", reload = "systemctl restart AdGuardHome")
        assertEquals(listOf("cert-port80", "cert-acme", "cert-issue", "cert-install"), steps.ids())
        val issue = steps.cmd("cert-issue")
        assertTrue("-d 'panel.example.com'" in issue, issue)
        assertFalse("--certificate-profile shortlived" in issue, "профиль shortlived — только для IP: $issue")
        val install = steps.cmd("cert-install")
        assertTrue("--key-file /root/cert/adguard/privkey.pem" in install && "--fullchain-file /root/cert/adguard/fullchain.pem" in install, install)
        assertTrue("--reloadcmd 'systemctl restart AdGuardHome'" in install, "после продления acme.sh перезапускает панель: $install")
    }

    @Test fun certIssueStepsFirewallOnlyByConsentAndARecordFirst() {
        val fw = PanelCert.issueSteps(PanelKind.NEXORA, d, openFirewall = true, firewall = "ufw", reload = "systemctl restart nx-panel")
        assertEquals("cert-fw80", fw.first().id, "первый шаг — открыть 80/tcp по галочке: ${fw.ids()}")
        assertTrue("ufw" in fw.cmd("cert-fw80"), fw.cmd("cert-fw80"))
        val a = PanelCert.issueSteps(PanelKind.NEXORA, d, false, "none", "systemctl restart nx-panel", serverIp = "203.0.113.7")
        assertEquals("cert-a", a.first().id, a.ids().toString())
        assertTrue("getent ahostsv4 'panel.example.com'" in a.cmd("cert-a") && "203.0.113.7" in a.cmd("cert-a"), a.cmd("cert-a"))
        assertTrue(a.single { it.id == "cert-a" }.failHint.contains("A-запись"), "понятная подсказка")
        // без адреса сервера (сервер добавлен по имени) проверки нет
        assertFalse(PanelCert.issueSteps(PanelKind.NEXORA, d, false, "none", "systemctl restart nx-panel").any { it.id == "cert-a" })
        assertNull(PanelCert.serverIpv4("my.server.example"))
        assertEquals("203.0.113.7", PanelCert.serverIpv4("203.0.113.7"))
        assertNull(PanelCert.serverIpv4("2001:db8::1"))
        assertFailsWith<IllegalArgumentException> { PanelCert.aRecordStep(d, "not-an-ip") }
    }

    @Test fun expiryIsParsedFromOpenSslOutput() {
        val ms = PanelCert.parseExpiry("notAfter=Mar  1 12:00:00 2027 GMT")!!
        val z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneOffset.UTC)
        assertEquals(2027, z.year); assertEquals(3, z.monthValue); assertEquals(1, z.dayOfMonth)
        assertEquals(12, z.hour); assertEquals(0, z.minute)
        assertTrue(PanelCert.parseExpiry("notAfter=Jan 05 00:00:00 2027 GMT")!! > 0, "ведущий ноль дня")
        assertTrue(PanelCert.parseExpiry("Mar 15 00:00:00 2027 GMT")!! > 0, "без префикса notAfter=")
        assertNull(PanelCert.parseExpiry(""))
        assertNull(PanelCert.parseExpiry("garbage"))
        assertNull(PanelCert.expiryCommand(PanelKind.NEXORA, ""))
        assertNull(PanelCert.expiryCommand(PanelKind.REMNAWAVE, d), "Remnawave — файлы в томе Caddy, на хосте их нет")
        assertTrue(PanelCert.expiryCommand(PanelKind.HIDDIFY, d)!!.contains("/data/cert/$d.crt"))
        assertTrue(PanelCert.expiryCommand(PanelKind.PASARGUARD, d)!!.contains("/certs/$d/fullchain.pem"))
    }

    @Test fun revokeRemovesOnlyWhatHydraIssued() {
        val mine = PanelCert.revokeCommand(PanelKind.NEXORA, d)!!
        assertTrue("--remove -d 'panel.example.com'" in mine, mine)
        assertTrue("rm -rf /root/cert/nexora" in mine, mine)
        assertTrue(mine.endsWith("; true"), "не ломает цепочку в uninstallCommand: $mine")
        // панели с собственным механизмом: Hydra снимает лишь запись acme.sh, чужие каталоги не трогает
        for (k in listOf(PanelKind.PASARGUARD, PanelKind.HIDDIFY, PanelKind.REMNAWAVE)) {
            val cmd = PanelCert.revokeCommand(k, d)!!
            assertTrue("--remove -d" in cmd && "rm -rf" !in cmd, "$k: $cmd")
        }
        assertNull(PanelCert.revokeCommand(PanelKind.NEXORA, ""))
    }

    // ------------------------------------------------------------------------------------------------------------- WDTT

    @Test fun wdttIgnoresDomainAndIsNotSupported() {
        assertFalse(PanelCert.supports(PanelKind.WDTT))
        val svc = MyServerService { error("не нужен") }
        assertEquals(svc.planPreviewWdtt("amd64", "ufw", 22).snapshot(), svc.planPreviewWdtt("amd64", "ufw", 22).snapshot())
        assertEquals(FriendlyText.planSentences(ServerKind.PANEL_WDTT, false, UiLang.RU),
            FriendlyText.planSentences(ServerKind.PANEL_WDTT, false, UiLang.RU, fqdn = d))
    }

    @Test fun friendlyTextMentionsCertOnceForEverySupportedPanel() {
        for (k in listOf(ServerKind.PANEL_3XUI, ServerKind.PANEL_SUI, ServerKind.PANEL_XUI, ServerKind.PANEL_PASARGUARD, ServerKind.PANEL_REMNAWAVE,
            ServerKind.PANEL_NEXORA, ServerKind.PANEL_HIDDIFY, ServerKind.PANEL_ADGUARD)) {
            val with = FriendlyText.planSentences(k, false, UiLang.RU, fqdn = d)
            val without = FriendlyText.planSentences(k, false, UiLang.RU)
            assertEquals(without.size + 1, with.size, "$k: ровно одна фраза о сертификате")
            assertEquals(without, with.dropLast(1), "$k: прежние фразы не меняются")
            assertTrue(with.last().contains(d), "$k: ${with.last()}")
            assertTrue(FriendlyText.planSentences(k, false, UiLang.EN, fqdn = d).last().contains(d), "$k: английский тоже")
        }
        // AmneziaWG / OpenFlux / Slipstream — домена нет, фразы те же
        for (k in listOf(ServerKind.AMNEZIAWG, ServerKind.OPENFLUX, ServerKind.SLIPSTREAM)) {
            assertEquals(FriendlyText.planSentences(k, false, UiLang.RU), FriendlyText.planSentences(k, false, UiLang.RU, fqdn = d), "$k")
        }
    }

    // ----------------------------------------------------------------------------------------------------- AdGuard Home

    @Test fun adguardTlsStepsInjectDomainAndRestartPanelOnRenewal() {
        val plain = AdGuardPanel.installSteps("amd64", "ufw", "hyabc123", pw).ids()
        // firewall = ufw → галочка «открыть порты» включена: 80/tcp и 443/853 открываются (это выбор пользователя)
        val steps = AdGuardPanel.installSteps("amd64", "ufw", "hyabc123", pw, fqdn = d, serverIp = "203.0.113.7")
        val ids = steps.ids()
        val tlsIds = setOf("cert-a", "cert-fw80", "cert-port80", "cert-acme", "cert-issue", "cert-install", "ag-tls-login-file", "ag-tls-body", "ag-tls-configure", "ag-fw-tls-0", "ag-fw-tls-1")
        // прежние шаги — на своих местах, TLS-шаги — между ними и меткой
        assertTrue(ids.indexOf("ag-login") < ids.indexOf("cert-a") && ids.indexOf("cert-a") < ids.indexOf("cert-issue"), "сначала панель, потом сертификат: $ids")
        assertTrue(ids.indexOf("cert-install") < ids.indexOf("ag-tls-configure") && ids.indexOf("ag-tls-configure") < ids.indexOf("ag-mark"), ids.toString())
        assertEquals(plain, ids.filter { it !in tlsIds }, "шаги без домена те же и в том же порядке")
        assertTrue(ids.indexOf("ag-login") < ids.indexOf("cert-fw80") && ids.indexOf("cert-fw80") < ids.indexOf("cert-issue"), "80/tcp открывается перед выпуском: $ids")
        assertTrue("systemctl restart AdGuardHome" in steps.cmd("cert-install"), "продление перезапускает AdGuard Home")
        val cfg = steps.cmd("ag-tls-configure")
        assertTrue("valid_cert" in cfg && "valid_pair" in cfg && "enabled" in cfg, "тело ответа проверяется, а не только код: $cfg")
        assertTrue("/control/tls/configure" in cfg && "/control/login" in cfg, "сначала вход, потом настройка: $cfg")
        assertTrue(cfg.endsWith("exit 1; }"), "неудача — шаг завершается ошибкой: $cfg")
        // ufw → порты DoH/DoT открываются (галочка «открыть порты» = firewall ≠ none)
        assertEquals(listOf("ag-fw-tls-0", "ag-fw-tls-1"), ids.filter { it.startsWith("ag-fw-tls") })
        assertTrue(steps.cmd("ag-fw-tls-0").contains("443") && steps.cmd("ag-fw-tls-1").contains("853"))
        // firewall = "" (галочка «открыть порты» снята — так deployAdGuard и план передают её) — ничего не открывается
        val closed = AdGuardPanel.installSteps("amd64", "", "hyabc123", pw, fqdn = d).ids()
        assertFalse(closed.any { it == "cert-fw80" || it.startsWith("ag-fw-tls") || it.startsWith("ag-fw-") }, "без галочки порты закрыты: $closed")
        assertFalse(AdGuardPanel.installSteps("amd64", "none", "hyabc123", pw, fqdn = d).ids().any { it.startsWith("ag-fw-tls") })
    }

    @Test fun adguardWithoutDomainIsByteIdenticalToBefore() {
        // план без домена не содержит ни одного нового шага
        val ids = AdGuardPanel.installSteps("amd64", "ufw", "hyabc123", pw).ids()
        assertFalse(ids.any { it.startsWith("cert-") || it.startsWith("ag-tls") || it.startsWith("ag-fw-tls") }, ids.toString())
        assertEquals(ids, AdGuardPanel.installSteps("amd64", "ufw", "hyabc123", pw, fqdn = "").ids())
        assertTrue(AdGuardPanel.uninstallCommand("").startsWith(AdGuardPanel.uninstallCommand() + ";"))
        assertTrue(AdGuardPanel.uninstallCommand("").contains("systemctl disable --now ${AdGuardTls.TIMER}.timer"))
        assertFalse(AdGuardPanel.uninstallCommand("").contains("--remove -d"))
        // план удаления без домена — прежний: только 53/udp и 53/tcp; 443/853 закрываются лишь когда домен был
        assertEquals(listOf("ag-fw-0", "ag-fw-1"), AdGuardPanel.uninstallSteps().filter { it.id.startsWith("ag-fw") }.ids())
        assertEquals(listOf("ag-fw-0", "ag-fw-1", "ag-fw-2", "ag-fw-3"), AdGuardPanel.uninstallSteps(d).filter { it.id.startsWith("ag-fw") }.ids())
        assertEquals(AdGuardPanel.uninstallSteps().snapshot(), AdGuardPanel.uninstallSteps("").snapshot())
    }

    @Test fun adguardUninstallRevokesCertWithSeparator() {
        val cmd = AdGuardPanel.uninstallCommand(d)
        assertTrue(cmd.startsWith(AdGuardPanel.uninstallCommand()), "прежняя команда — префикс")
        assertTrue(cmd.contains("; [ -x ~/.acme.sh/acme.sh ] && ~/.acme.sh/acme.sh --remove -d 'panel.example.com'"), "разделитель перед отзывом: $cmd")
        assertNotEquals(AdGuardPanel.uninstallCommand(), cmd)
    }

    @Test fun adguardTlsBodyHasDomainPortsAndNoForceHttps() {
        val body = JSONObject(AdGuardPanel.tlsBody(d, "/root/cert/adguard"))
        assertEquals(d, body.getString("server_name"))
        assertEquals(443, body.getInt("port_https")); assertEquals(853, body.getInt("port_dns_over_tls"))
        assertEquals(0, body.getInt("port_dns_over_quic"), "DoQ не включается")
        assertFalse(body.getBoolean("force_https"), "HTTP-админка на петле остаётся для туннеля")
        assertEquals("/root/cert/adguard/fullchain.pem", body.getString("certificate_path"))
        assertEquals("/root/cert/adguard/privkey.pem", body.getString("private_key_path"))
    }

    // ------------------------------------------------------------------------------------------------------- PasarGuard

    @Test fun pasarGuardWithDomainUsesInstallerSslDomain() {
        val steps = PasarGuardPanel.installSteps("k", d, "203.0.113.7")
        val ids = steps.ids()
        assertTrue(ids.indexOf("pg-fetch") < ids.indexOf("cert-a") && ids.indexOf("cert-a") < ids.indexOf("pg-install"), "A-запись до установщика: $ids")
        val install = steps.cmd("pg-install")
        assertTrue("bash /root/.hydra-pasarguard.sh install --ssl-domain 'panel.example.com'" in install, install)
        assertFalse("--no-ssl" in install, install)
        assertTrue("curl -sk" in install && "https://127.0.0.1:8000/api/admin/token" in install, "проба — по HTTPS с -k: $install")
        assertTrue(steps.cmd("pg-mark").contains("touch ") && ids.last() == "pg-mark")
    }

    @Test fun pasarGuardWithoutDomainIsTheOldCommand() {
        val steps = PasarGuardPanel.installSteps("k")
        assertFalse(steps.ids().any { it == "cert-a" })
        val install = steps.cmd("pg-install")
        assertTrue("printf 'n\\\\n' | bash /root/.hydra-pasarguard.sh install --no-ssl" in install, install)
        assertTrue("curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8000/api/admin/token -X POST" in install, install)
        assertEquals(steps.snapshot(), PasarGuardPanel.installSteps("k", "").snapshot())
    }

    @Test fun pasarGuardUninstallOnlyRemovesAcmeEntry() {
        val cmd = PasarGuardPanel.uninstallCommand(d)
        assertTrue(cmd.startsWith(PasarGuardPanel.uninstallCommand()))
        assertTrue("--remove -d 'panel.example.com'" in cmd && cmd.indexOf("--remove") > cmd.indexOf("rm -rf"), cmd)
        assertEquals(PasarGuardPanel.uninstallCommand(), PasarGuardPanel.uninstallCommand(""))
    }

    // ---------------------------------------------------------------------------------------------------------- Nexora

    @Test fun nexoraTlsStepsOrderRollbackAndRenewal() {
        val steps = NexoraPanel.tlsSteps(d, 2095, serverIp = "203.0.113.7")
        val ids = steps.ids()
        assertEquals(listOf("cert-a", "cert-port80", "cert-acme", "cert-issue", "cert-install", "nexora-tls-files", "nexora-tls-https"), ids)
        val files = steps.cmd("nexora-tls-files")
        assertTrue("config set web_domain 'panel.example.com'" in files, files)
        assertTrue(files.indexOf("web_cert_file") < files.indexOf("web_key_file") && files.indexOf("web_key_file") < files.indexOf("web_tls_mode"), "режим files — только после путей")
        assertTrue("config set web_tls_mode 'files'" in files, files)
        assertTrue("/root/cert/nexora/fullchain.pem" in files && "/root/cert/nexora/privkey.pem" in files, files)
        val filesStep = steps.single { it.id == "nexora-tls-files" }
        assertTrue("config set web_tls_mode 'none'" in filesStep.rollback!! && "systemctl restart nx-panel" in filesStep.rollback!!, "откат возвращает HTTP: ${filesStep.rollback}")
        assertTrue("systemctl restart nx-panel" in steps.cmd("cert-install"), "продление перезапускает панель")
        val https = steps.cmd("nexora-tls-https")
        assertTrue("curl -sk" in https && "https://127.0.0.1:2095/api/login" in https, "проверка HTTPS на петле: $https")
        assertTrue(https.trim().endsWith("exit 1"), "не поднялась — HTTPS выключен и шаг с ошибкой: $https")
        assertTrue("web_tls_mode 'none'" in https, "откат внутри шага: $https")
        // порт 0 — предпросмотр: в команде проверки 2095
        assertTrue("https://127.0.0.1:2095/" in NexoraPanel.tlsSteps(d).cmd("nexora-tls-https"))
        assertFalse(NexoraPanel.tlsSteps(d).ids().contains("cert-fw80"), "80/tcp — только по галочке")
        assertEquals("cert-fw80", NexoraPanel.tlsSteps(d, 2095, openFirewall = true, firewall = "ufw").first().id)
    }

    @Test fun nexoraPlanWithoutDomainIsUnchangedAndTlsAfterSetup() {
        val svc = MyServerService { error("не нужен") }
        assertEquals(svc.planPreviewNexora().snapshot(), svc.planPreviewNexora("").snapshot())
        assertFalse(svc.planPreviewNexora().ids().any { it.startsWith("cert-") || it.startsWith("nexora-tls") })
        val with = svc.planPreviewNexora(d, openFirewall = true, pre = pre(), host = "203.0.113.7").ids()
        assertTrue(with.indexOf("nexora-ingress") < with.indexOf("cert-a"), "ingress reset сбрасывает TLS — сертификат после него: $with")
        assertTrue(with.indexOf("nexora-token") < with.indexOf("nexora-tls-https"), with.toString())
    }

    @Test fun nexoraUninstallAppendsRevoke() {
        val cmd = NexoraPanel.uninstallCommand(d)
        assertTrue(cmd.startsWith(NexoraPanel.uninstallCommand()) && cmd.endsWith("; true"))
        val steps = NexoraPanel.uninstallSteps(d)
        assertEquals("nexora-remove", steps.last().id)
        assertTrue(steps.cmd("nexora-remove").contains("--remove -d 'panel.example.com'"))
        assertFalse(NexoraPanel.uninstallSteps().cmd("nexora-remove").contains("--remove"))
    }

    // --------------------------------------------------------------------------------------------------------- Hiddify

    @Test fun hiddifyDomainStepsAfterInstallWithExitCode3AsSuccess() {
        val steps = HiddifyPanel.installSteps(d)
        val ids = steps.ids()
        assertEquals(ids.indexOf("hiddify-no-update") + 1, ids.indexOf("hiddify-domain"), "домен — после установки, до метки: $ids")
        assertEquals(ids.indexOf("hiddify-domain") + 1, ids.indexOf("hiddify-cert"))
        assertEquals("hiddify-mark", ids.last())
        val cert = steps.cmd("hiddify-cert")
        assertTrue("issue-certificates --timeout 300" in cert, cert)
        assertTrue("[ \$rc -eq 0 ] || [ \$rc -eq 3 ]" in cert, "код 3 — успех (сертификат получен): $cert")
        assertTrue("add-domain -d 'panel.example.com' -m direct" in steps.cmd("hiddify-domain"))
        // с адресом сервера первым шагом — A-запись
        assertEquals("cert-a", HiddifyPanel.domainSteps(d, "203.0.113.7").first().id)
        assertFalse(HiddifyPanel.installSteps().ids().any { it == "hiddify-domain" || it == "hiddify-cert" || it == "cert-a" })
        assertEquals(HiddifyPanel.installSteps("").snapshot(), HiddifyPanel.installSteps().snapshot())
    }

    // ------------------------------------------------------------------------------------------------------- Remnawave

    @Test fun remnawavePublicSiteAddsCaddyBlockPortsVolumeAndCertStep() {
        val plain = RemnawavePanel.installSteps("1.2.3.4")
        val tunnel = RemnawavePanel.installSteps("1.2.3.4", d, publicSite = false)
        val pub = RemnawavePanel.installSteps("1.2.3.4", d, publicSite = true, serverIp = "203.0.113.7")
        // без согласия домен ни на что не влияет — план байт в байт как без домена
        val a = plain.snapshot(); val b = tunnel.snapshot()
        val diff = (0 until maxOf(a.size, b.size)).firstOrNull { i -> a.getOrNull(i) != b.getOrNull(i) }
        assertTrue(diff == null, "план с доменом без publicSite отличается на шаге #$diff: ${a.getOrNull(diff ?: 0)} vs ${b.getOrNull(diff ?: 0)}")
        val ids = pub.ids()
        assertTrue(ids.indexOf("rw-override") < ids.indexOf("cert-a") && ids.indexOf("cert-a") < ids.indexOf("rw-up"), "A-запись до запуска контейнеров: $ids")
        assertEquals(listOf("rw-cert"), ids.filter { it == "rw-cert" })
        assertTrue(ids.indexOf("rw-up") < ids.indexOf("rw-cert") && ids.indexOf("rw-cert") < ids.indexOf("rw-mark"))
        assertFalse(plain.ids().contains("rw-cert"))
        val caddy = String(pub.single { it.id == "rw-caddy" }.upload!!.data)
        assertTrue(caddy.contains("http://$d, https://$d {") && caddy.contains(":3080 {"), "и сайт на домене, и туннель: $caddy")
        assertTrue(!caddy.contains("\ttls") && !caddy.contains("internal"), "сертификат — Let's Encrypt от Caddy, не self-signed")
        val over = String(pub.single { it.id == "rw-override" }.upload!!.data)
        assertTrue(over.contains("      - 80:80") && over.contains("      - 443:443") && over.contains("hydra-caddy-data:/data"), over)
        assertTrue("https://$d/api/auth/status" in pub.cmd("rw-cert") && "--resolve $d:443:127.0.0.1" in pub.cmd("rw-cert"))
        // откат запуска снимает и том Caddy
        assertTrue(pub.single { it.id == "rw-up" }.rollback!!.contains("docker volume rm hydra-caddy-data"))
        assertFalse(plain.single { it.id == "rw-up" }.rollback!!.contains("docker volume rm"))
    }

    @Test fun remnawaveWithoutDomainIsTheOldCaddyfileAndOverride() {
        val base = RemnawavePanel.installSteps("1.2.3.4")
        assertEquals(RemnawavePanel.CADDYFILE, String(base.single { it.id == "rw-caddy" }.upload!!.data))
        val over = String(base.single { it.id == "rw-override" }.upload!!.data)
        assertEquals("services:\n  remnawave:\n    image: remnawave/backend:${RemnawavePanel.TAG}\n  hydra-caddy:\n    image: ${RemnawavePanel.CADDY}\n    container_name: hydra-caddy\n" +
            "    restart: always\n    networks:\n      - remnawave-network\n    ports:\n      - 127.0.0.1:${RemnawavePanel.WEB_PORT}:${RemnawavePanel.WEB_PORT}\n" +
            "    volumes:\n      - ./Caddyfile:/etc/caddy/Caddyfile:ro\n    depends_on:\n      - remnawave\n", over, "OVERRIDE до 0.8.7 — байт в байт")
        assertEquals(base.snapshot(), RemnawavePanel.installSteps("1.2.3.4", "").snapshot())
        assertEquals(RemnawavePanel.uninstallCommand(), RemnawavePanel.uninstallCommand("", true))
        assertEquals(RemnawavePanel.uninstallCommand(), RemnawavePanel.uninstallCommand(d, false))
        assertTrue(RemnawavePanel.uninstallCommand(d, true).contains("docker volume rm hydra-caddy-data"))
        assertTrue(RemnawavePanel.caddyfile(d, false) == RemnawavePanel.CADDYFILE)
    }

    // ------------------------------------------------------------------------------------------------ 3x-ui / s-ui / x-ui

    @Test fun threeXuiPassesDomainToInstallerAndChecksARecordBeforeIt() {
        val pre = pre()
        val params = XuiPanel.InstallParams("v2.8.11", "u", pw, 2053, "abcdef", sslIp = true, domain = d)
        val steps = XuiPanel.installSteps(params, true, "ufw", "203.0.113.7")
        val ids = steps.ids()
        assertTrue(ids.indexOf("xui-env") < ids.indexOf("cert-a") && ids.indexOf("cert-a") < ids.indexOf("xui-install"), ids.toString())
        val env = String(steps.single { it.id == "xui-env" }.upload!!.data)
        assertTrue("XUI_SSL_MODE=domain\nXUI_DOMAIN=$d\n" in env, env)
        assertTrue("XUI_ENABLE_FAIL2BAN=false" in env)
        // прежний путь (без адреса сервера) — шага A-записи нет
        assertFalse(XuiPanel.installSteps(params, true, "ufw").ids().contains("cert-a"))
        // sslIp = false → none, домен не используется установщиком
        val none = String(XuiPanel.installSteps(XuiPanel.InstallParams("v2.8.11", "u", pw, 2053, "abcdef", sslIp = false, domain = d), true, "ufw")
            .single { it.id == "xui-env" }.upload!!.data)
        assertTrue("XUI_SSL_MODE=none" in none && "XUI_DOMAIN" !in none, none)
    }

    @Test fun threeXuiServicePlanPrefersDomainCert() {
        val svc = MyServerService { error("не нужен") }
        val pre = pre()
        val with = svc.planPreviewXui("v2.8.11", true, pre, sslIp = false, fqdn = d, host = "203.0.113.7")
        assertTrue(with.ids().contains("cert-a"), "с доменом сертификат включается даже при снятом sslIp")
        val env = String(with.single { it.id == "xui-env" }.upload!!.data)
        assertTrue("XUI_SSL_MODE=domain" in env, env)
        val without = svc.planPreviewXui("v2.8.11", true, pre, sslIp = false)
        assertFalse(without.ids().contains("cert-a"))
        assertEquals(without.snapshot(), svc.planPreviewXui("v2.8.11", true, pre, sslIp = false, fqdn = "").snapshot())
    }

    @Test fun suiXuiPlanPrefersDomainCertOverIp() {
        val svc = MyServerService { error("не нужен") }
        val pre = pre()
        val s = OtherPanels.spec(PanelKind.SUI)!!
        val dom = svc.planPreviewPanel(PanelKind.SUI, OtherPanels.latestTag(s), true, pre, sslIp = true, host = "203.0.113.7", fqdn = d)
        val cert = dom.ids().filter { it.startsWith("cert-") }
        assertEquals(listOf("cert-a", "cert-fw80", "cert-port80", "cert-acme", "cert-issue", "cert-install", "cert-panel"), cert, "домен важнее IP")
        val issueD = dom.cmd("cert-issue"); val installD = dom.cmd("cert-install")
        assertTrue("-d 'panel.example.com'" in issueD && "--certificate-profile shortlived" !in issueD, issueD)
        assertTrue("systemctl restart s-ui" in installD, "продление перезапускает панель: $installD")
        val ip = svc.planPreviewPanel(PanelKind.SUI, OtherPanels.latestTag(s), true, pre, sslIp = true, host = "203.0.113.7")
        assertEquals(listOf("cert-fw80", "cert-port80", "cert-acme", "cert-issue", "cert-install", "cert-panel"), ip.ids().filter { it.startsWith("cert-") })
        val issueI = ip.cmd("cert-issue")
        assertTrue("-d '203.0.113.7'" in issueI && "--certificate-profile shortlived" in issueI, issueI)
        assertEquals(ip.snapshot(), svc.planPreviewPanel(PanelKind.SUI, OtherPanels.latestTag(s), true, pre, sslIp = true, host = "203.0.113.7", fqdn = "").snapshot())
    }

    /** Регресс: в превью шаг A-записи был, а в реальной установке s-ui/x-ui с доменом — нет (`certHost` терялся). */
    @Test fun suiDeployChecksARecordWithDomainBeforeIssuing() {
        val ssh = object : SshSession {
            val cmds = mutableListOf<String>()
            override fun exec(command: String, onLine: (String) -> Unit): ExecResult {
                cmds += command
                // проверка запуска установщика: служба active и панель отвечает 200 — дальше идут шаги сертификата
                return if (command.startsWith("sleep 2; systemctl is-active")) ExecResult(0, "active\n200") else ExecResult(0, "")
            }
            override fun upload(data: ByteArray, remotePath: String, mode: Int) {}
            override fun close() {}
        }
        val pre = pre()
        val spec = OtherPanels.spec(PanelKind.SUI)!!
        MyServerService { error("не нужен") }.deployPanel(MyServer("i", "n", "203.0.113.7", fingerprint = "fp"), PanelKind.SUI, OtherPanels.latestTag(spec),
            false, pre, Installer(ssh, emptyList()) { }, fqdn = d)
        val a = ssh.cmds.singleOrNull { it.startsWith("ips=") }
        assertTrue(a != null, "шаг A-записи выполнен: ${ssh.cmds.map { it.take(40) }}")
        assertTrue("getent ahostsv4 'panel.example.com'" in a!! && "grep -qx '203.0.113.7'" in a, a)
        assertTrue(ssh.cmds.any { "--issue -d 'panel.example.com' --standalone" in it && "shortlived" !in it }, "сертификат — на домен")
        assertTrue(ssh.cmds.indexOf(a) < ssh.cmds.indexOfFirst { "--issue -d" in it }, "A-запись — до выпуска")
    }

    @Test fun panelInstanceKeepsFqdnOnlyWhenSet() {
        val p = PanelInstance(PanelKind.SUI, "http://1.2.3.4:2095/app/", "u", pw, "t", "v", fqdn = d)
        assertEquals(d, p.toJson().getString("fqdn"))
        assertEquals(p, PanelInstance.fromJson(p.toJson()))
        val q = PanelInstance(PanelKind.SUI, "http://1.2.3.4:2095/app/", "u", pw, "t", "v")
        assertFalse(q.toJson().has("fqdn"), "без домена запись прежняя")
        assertEquals(q, PanelInstance.fromJson(q.toJson()))
    }

    @Test fun statusCommandReadsCertExpirySection() {
        val cmd = ServerOps.statusCommand()
        val i = cmd.indexOf("---CERT")
        assertTrue(i > 0 && cmd.indexOf("---END") > i, "секция CERT перед END: " + cmd.substring(cmd.length / 2))
        assertTrue("openssl x509 -in \"\$c\" -noout -enddate" in cmd, "срок читается openssl по первому существующему файлу")
        assertTrue("/root/cert/ip/fullchain.pem" in cmd && "/root/cert/nexora/fullchain.pem" in cmd && "/root/cert/adguard/fullchain.pem" in cmd &&
            "/var/lib/pasarguard/certs/" in cmd && "/opt/hiddify-manager/data/cert/" in cmd, cmd.substring(i))
        val parsed = ServerOps.parseStatus("OS=Debian\n---CERT\nMar  1 12:00:00 2027 GMT\n---END\n")
        assertTrue(parsed.certExpiry > 0, "срок из секции CERT")
        assertEquals(0L, ServerOps.parseStatus("OS=Debian\n---CERT\n\n---END\n").certExpiry, "нет сертификата — 0")
    }

    private fun pre() = Preflight("amd64", "Debian GNU/Linux 12 (bookworm)", root = true, systemd = true, portFree = true, internet = true, firewall = "ufw", issues = emptyList())
}
