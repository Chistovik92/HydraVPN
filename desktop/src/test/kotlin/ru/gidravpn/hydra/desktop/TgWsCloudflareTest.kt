package ru.gidravpn.hydra.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.gidravpn.hydra.data.routing.RouteConfig
import ru.gidravpn.hydra.data.tgws.TgWsCloudflare
import ru.gidravpn.hydra.data.tgws.TgWsProxy

/** TG WS через Cloudflare (0.8.5): настройки, их сохранение и адреса попыток. */
class TgWsCloudflareTest {
    @Test fun `domain is cleaned and junk is rejected`() {
        assertEquals("a.workers.dev", TgWsCloudflare.normalize("  HTTPS://A.Workers.Dev/ "))
        assertEquals("x.org", TgWsCloudflare.normalize("*.x.org"))
        assertNull(TgWsCloudflare.normalize(""))
        assertNull(TgWsCloudflare.normalize("localhost"))
        assertNull(TgWsCloudflare.normalize("https://"))
        assertNull(TgWsCloudflare.normalize("bad dom!ain.org"))
        assertNull(TgWsCloudflare.normalize("-a.org"))
    }

    @Test fun `worker list accepts any separator and drops duplicates`() {
        assertEquals(listOf("a.workers.dev", "b.workers.dev"), TgWsCloudflare.parseWorkers(" a.workers.dev, b.workers.dev;a.workers.dev\n.noise https://"))
    }

    @Test fun `hosts and paths follow the reference proxy`() {
        assertEquals("kws2.cf.example.org", TgWsCloudflare.cfHost(2, "cf.example.org"))
        assertEquals("kws203.cf.example.org", TgWsCloudflare.cfHost(203, "cf.example.org"))
        assertEquals("/apiws?dst=149.154.167.220&dc=2", TgWsCloudflare.workerPath("149.154.167.220", 2))
    }

    @Test fun `settings are off until a domain is given`() {
        assertFalse(TgWsCloudflare().isConfigured)
        assertTrue(TgWsCloudflare(cfProxyDomain = "cf.example.org").isConfigured)
        assertTrue(TgWsCloudflare(workerDomains = listOf("a.workers.dev")).isConfigured)
    }

    @Test fun `config round-trips and defaults to the build-time domain`() {
        val cf = TgWsCloudflare(cfProxyDomain = "Example.ORG", workerDomains = listOf("a.workers.dev"))
        // При записи домен нормализуется.
        assertEquals(TgWsCloudflare("example.org", listOf("a.workers.dev")), RouteConfig.fromJson(RouteConfig(tgws = cf).toJson()).tgws)
        assertEquals(TgWsCloudflare.DEFAULT_CF_PROXY_DOMAIN, RouteConfig.fromJson("{}").tgws.cfProxyDomain)
        assertEquals(TgWsCloudflare.DEFAULT_CF_PROXY_DOMAIN, RouteConfig().tgws.cfProxyDomain)
    }

    @Test fun `default domain comes from the build and is either empty or a plain domain`() {
        val d = TgWsCloudflare.DEFAULT_CF_PROXY_DOMAIN
        assertTrue(d == "" || TgWsCloudflare.normalize(d) == d, "default CfProxy domain is not a clean domain")
    }

    @Test fun `an explicitly disabled or broken domain stays off and unknown keys are harmless`() {
        assertEquals("", RouteConfig.fromJson("""{"tgws":{"cf_proxy_domain":""}}""").tgws.cfProxyDomain)
        assertEquals("", RouteConfig.fromJson("""{"tgws":{"cf_proxy_domain":"not a domain"}}""").tgws.cfProxyDomain)
        val r = RouteConfig.fromJson("""{"tgws":{"cf_proxy_domain":"example.org","worker_domains":["a.workers.dev","?!"],"x":1}}""")
        assertEquals(TgWsCloudflare("example.org", listOf("a.workers.dev")), r.tgws)
        assertEquals(TgWsCloudflare.DEFAULT_CF_PROXY_DOMAIN, RouteConfig.fromJson("""{"tgws":"junk"}""").tgws.cfProxyDomain)
    }

    /**
     * Кандидаты `openWs`: у каждого домена — адреса из DNS плюс запасной адрес ЦОД, и путь `/apiws` (у Worker — со
     * своим запросом). 05.12.2026 при добавлении Cloudflare поля пары «путь → запасной адрес» перепутали местами: в
     * кандидатах оказывался «адрес» `/apiws`, а запасной адрес ЦОД не пробовался вовсе — у провайдера, блокирующего
     * DNS-адрес ЦОД по IP, TG WS переставал работать. Ловит это офлайн: живой `TgWsLiveTest` в CI не запускается.
     */
    @Test fun `candidates carry a real ip and the http path for every endpoint`() {
        // DNS отключён: кандидаты детерминированы и тест не зависит от сети.
        fun proxies(): Pair<TgWsProxy, TgWsProxy> = TgWsProxy(resolveIpv4 = { emptyList() }) to
            TgWsProxy(cf = TgWsCloudflare("cf.example.org", listOf("a.workers.dev")), resolveIpv4 = { emptyList() })
        val (plain, viaCf) = proxies()
        try {
            fun TgWsProxy.candidates(dc: Int): List<String> {
                val m = javaClass.getDeclaredMethod("candidates", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Long::class.javaPrimitiveType)
                    .apply { isAccessible = true }
                return (m.invoke(this, dc, false, 0L) as List<*>).map { it.toString() }
            }
            for (dc in listOf(1, 2, 4, 203)) {
                val fallback = TgWsProxy.DEFAULT_DC_IPS.getValue(dc)
                val direct = plain.candidates(dc)
                assertTrue(direct.isNotEmpty())
                assertTrue(direct.all { c -> Regex("""C\(domain=kws[\d.-]*web\.telegram\.org, ip=\d+\.\d+\.\d+\.\d+, path=/apiws\)""").matches(c) }, "$direct")
                assertTrue(direct.all { c -> c.contains("ip=$fallback") }, "$dc: без DNS каждый прямой кандидат идёт на запасной адрес — $direct")
                val all = viaCf.candidates(dc)
                assertEquals("C(domain=kws$dc.cf.example.org, ip=kws$dc.cf.example.org, path=/apiws)", all[direct.size])
                assertEquals("C(domain=a.workers.dev, ip=a.workers.dev, path=/apiws?dst=$fallback&dc=$dc)", all.last())
            }
        } finally { plain.stop(); viaCf.stop() }
    }
}
