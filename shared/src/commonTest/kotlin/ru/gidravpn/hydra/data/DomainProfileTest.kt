package ru.gidravpn.hydra.data

import ru.gidravpn.hydra.data.model.DomainProfile
import ru.gidravpn.hydra.data.model.DomainProfiles
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.routing.viaOf
import ru.gidravpn.hydra.data.routing.withVia
import ru.gidravpn.hydra.data.subscription.LinkBuilder
import ru.gidravpn.hydra.data.subscription.LinkParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DomainProfileTest {
    private fun server(
        address: String = "node.example.com",
        port: Int = 443,
        transport: String = "tcp",
        security: String = "none",
        sni: String = "",
        extra: String = "{}",
    ) = ServerProfile(
        id = 1, name = "Node", protocolId = "vless", address = address, port = port, uuidOrPassword = "u-1",
        transport = transport, security = security, sni = sni, extra = extra,
    )

    @Test
    fun realityAndRelayWinOverEverythingElse() {
        assertEquals(DomainProfile.REALITY, DomainProfiles.of(server(security = "reality")))
        assertEquals(DomainProfile.REALITY, DomainProfiles.of(server(extra = """{"reality_pbk":"k"}""")))
        assertEquals(DomainProfile.REALITY, DomainProfiles.of(server(address = "edge.workers.dev", security = "reality")), "REALITY за CDN не бывает")
        val relay = withVia(server(address = "1.2.3.4"), "node-7")
        assertEquals(DomainProfile.RELAY, DomainProfiles.of(relay))
    }

    @Test
    fun cdnByDomainAndByTransport() {
        assertEquals(DomainProfile.CDN, DomainProfiles.of(server(address = "Edge.Workers.Dev.")))
        assertEquals(DomainProfile.CDN, DomainProfiles.of(server(transport = "ws", sni = "other.example.com")))
        assertEquals(DomainProfile.CDN, DomainProfiles.of(server(port = 2053, transport = "grpc", extra = """{"ws_host":"cdn.example.com"}""")))
        assertEquals(DomainProfile.DIRECT, DomainProfiles.of(server()), "tcp на 443 без признаков CDN — прямой")
        assertEquals(DomainProfile.DIRECT, DomainProfiles.of(server(address = "1.2.3.4", transport = "ws", sni = "other.example.com")), "голый IP за CDN не стоит")
        assertEquals(DomainProfile.DIRECT, DomainProfiles.of(server(port = 8443 + 1, transport = "ws", sni = "other.example.com")), "не CDN-порт")
    }

    @Test
    fun storedChoiceBeatsInferenceAndCanBeCleared() {
        val chosen = DomainProfiles.with(server(address = "edge.workers.dev"), DomainProfile.DIRECT)
        assertEquals(DomainProfile.DIRECT, DomainProfiles.of(chosen), "ручной выбор сильнее вывода")
        assertEquals(DomainProfile.DIRECT, DomainProfiles.stored(chosen))
        assertNull(DomainProfiles.stored(server()))
        val cleared = DomainProfiles.with(chosen, null)
        assertEquals(DomainProfile.CDN, DomainProfiles.of(cleared))
        assertTrue(cleared.extra == "{}" || !cleared.extra.contains(DomainProfiles.KEY), "запись убрана: ${cleared.extra}")
    }

    @Test
    fun extraIsPreservedWhenWritingProfile() {
        val out = DomainProfiles.with(server(extra = """{"via":"node-7","reality_pbk":"k"}"""), DomainProfile.CDN)
        assertEquals("node-7", viaOf(out), "прочие ключи extra сохранены")
        assertTrue(out.extra.contains("reality_pbk"))
        assertEquals(DomainProfile.CDN, DomainProfiles.of(out), "выбор в extra сильнее REALITY в extra")
    }

    @Test
    fun hiddifyDomainTypeMapsToProfile() {
        assertEquals(DomainProfile.DIRECT, DomainProfiles.fromHiddify("direct"))
        assertEquals(DomainProfile.CDN, DomainProfiles.fromHiddify("CDN"))
        assertEquals(DomainProfile.RELAY, DomainProfiles.fromHiddify("relay"))
        assertEquals(DomainProfile.REALITY, DomainProfiles.fromHiddify("fake"))
        assertNull(DomainProfiles.fromHiddify("sub_link_only"))
        assertNull(DomainProfiles.fromHiddify(null))
    }

    @Test
    fun linkCarriesTheChosenProfile() {
        // экспорт: ручной выбор уходит параметром dp=; без записи ссылка не меняется
        val chosen = DomainProfiles.with(server(address = "1.2.3.4"), DomainProfile.CDN)
        val link = LinkBuilder.toLink(chosen)!!
        assertTrue(link.contains("?dp=cdn&"), link)
        assertEquals(DomainProfile.CDN, LinkParser.parseLine(link)!!.let { DomainProfiles.stored(it) }, "при импорте выбор возвращается")
        assertTrue(!LinkBuilder.toLink(server(address = "edge.workers.dev"))!!.contains("dp="), "выведенный профиль в ссылку не пишется")
        val vmess = LinkBuilder.toLink(DomainProfiles.with(server(address = "1.2.3.4").copy(protocolId = Protocol.VMESS.id), DomainProfile.CDN))!!
        assertTrue(!vmess.contains("dp=cdn"), "vmess — base64-тело, параметр не дописывается")
        // метка Hiddify в имени: «Сервер | CDN | CHAIN(x)»
        val byTitle = LinkParser.parseLine("trojan://pw@1.2.3.4:443#Server%20%7C%20CDN%20%7C%20CHAIN%28x%29")!!
        assertEquals(DomainProfile.CDN, DomainProfiles.stored(byTitle))
        assertEquals("Server | CHAIN(x)", byTitle.name)
        assertEquals(DomainProfile.REALITY, DomainProfiles.stored(LinkParser.parseLine("vless://u@1.2.3.4:443#N%20%7C%20FAKE")!!))
        // параметр сильнее метки; неизвестное значение не записывается
        assertEquals(DomainProfile.RELAY, DomainProfiles.stored(LinkParser.parseLine("vless://u@1.2.3.4:443?dp=relay#N%20%7C%20CDN")!!))
        assertNull(DomainProfiles.stored(LinkParser.parseLine("vless://u@1.2.3.4:443?dp=zzz")!!))
    }

    @Test
    fun pingIsNotMeasuredForCascadeAndCdn() {
        assertTrue(!DomainProfiles.pingNotApplicable(server(address = "1.2.3.4")))
        assertTrue(DomainProfiles.pingNotApplicable(withVia(server(address = "1.2.3.4"), "node-7")), "каскад")
        assertTrue(DomainProfiles.pingNotApplicable(withVia(server(address = "1.2.3.4"), "dpi")), "обход DPI")
        assertTrue(DomainProfiles.pingNotApplicable(server(address = "edge.workers.dev", transport = "ws")), "CDN")
        assertTrue(DomainProfiles.pingNotApplicable(server(address = "1.2.3.4", extra = """{"domain_profile":"relay"}""")), "профиль из extra")
    }

    @Test
    fun ipAddressDetection() {
        assertTrue(DomainProfiles.isIpAddress("1.2.3.4"))
        assertTrue(DomainProfiles.isIpAddress("2400:cb00::1"))
        assertTrue(!DomainProfiles.isIpAddress("1.2.3.4.example.com"))
        assertTrue(!DomainProfiles.isIpAddress("1.2.3.999"))
    }
}
