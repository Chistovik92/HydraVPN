package ru.gidravpn.hydra.desktop

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.HydraNodeLink
import ru.gidravpn.hydra.data.subscription.LinkBuilder
import ru.gidravpn.hydra.data.subscription.LinkParser
import ru.gidravpn.hydra.data.subscription.WdttArgs
import ru.gidravpn.hydra.data.subscription.WdttLink
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** WDTT/qWDTT (0.8.6): разбор ссылок upstream, экспорт, аргументы клиента, тумблер ядра. */
@OptIn(ExperimentalEncodingApi::class)
class WdttTest {

    private fun extra(p: ServerProfile) = JSONObject(p.extra)

    // --- ссылки upstream

    @Test
    fun `legacy link - host, dtls port, password, 9 workers, no name from the link`() {
        val p = assertNotNull(WdttLink.parse("wdtt://203.0.113.7:56000:56001:9000:s3cret:vkhash1:vkhash2"))
        assertEquals(Protocol.WDTT.id, p.protocolId)
        assertEquals("203.0.113.7", p.address)
        assertEquals(56000, p.port)
        assertEquals("s3cret", p.uuidOrPassword)
        assertEquals("WDTT 203.0.113.7", p.name)
        assertEquals(WdttLink.AUTH_MODE, p.transport)
        assertEquals(9, extra(p).getInt("workers"))
        assertEquals(9000, extra(p).getInt("listenPort"))
    }

    @Test
    fun `legacy link - too few fields or bad port is rejected`() {
        assertNull(WdttLink.parse("wdtt://203.0.113.7:56000:56001:s3cret"))
        assertNull(WdttLink.parse("wdtt://203.0.113.7:56000:0:9000:s3cret"))
        assertNull(WdttLink.parse("wdtt://203.0.113.7:56000:56001:9000:"))
    }

    @Test
    fun `qwdtt link - hashes are dropped, workers normalised to a multiple of 9`() {
        val p = assertNotNull(WdttLink.parse(
            "qwdtt://config?name=My%20server&peer=203.0.113.7%3A56100&hashes=h1,h2&workers=20&port=9100&pass=p%2Bw&dk=abc&raw=56003&direct=56002"))
        assertEquals("My server", p.name)
        assertEquals(56100, p.port)
        assertEquals("p+w", p.uuidOrPassword)
        assertEquals(18, extra(p).getInt("workers"))
        assertEquals(9100, extra(p).getInt("listenPort"))
        assertEquals("abc", extra(p).getString("diagKey"))
        assertEquals(56003, extra(p).getInt("rawPort"))
        assertEquals(56002, extra(p).getInt("directPort"))
    }

    @Test
    fun `qwdtt without slashes and a dtls_port but no port in peer`() {
        val p = assertNotNull(WdttLink.parse("qwdtt:config?peer=203.0.113.7&dtls_port=56200&pass=xyz"))
        assertEquals(56200, p.port)
        assertEquals("WDTT 203.0.113.7", p.name)
        assertEquals(WdttLink.DEFAULT_PORT, assertNotNull(WdttLink.parse("qwdtt://config?peer=203.0.113.7&pass=xyz")).port)
    }

    @Test
    fun `qwdtt with no peer, no password or a bad number is rejected`() {
        assertNull(WdttLink.parse("qwdtt://config?name=x&pass=xyz"))
        assertNull(WdttLink.parse("qwdtt://config?peer=203.0.113.7"))
        assertNull(WdttLink.parse("qwdtt://config?peer=203.0.113.7&pass=xyz&workers=many"))
        assertNull(WdttLink.parse("qwdtt://config?peer=203.0.113.7&pass=xyz&port=70000"))
        assertNull(WdttLink.parse("qwdtt://config?peer=203.0.113.7&pass=xyz&raw=0"))
    }

    @Test
    fun `JSON profile - raw, base64 and aliases`() {
        val json = """{"name":"j","peer":"198.51.100.4:56000","password":"pw","workersPerHash":36,"listenPort":9200,"diagKey":"kk"}"""
        for (text in listOf(json, Base64.Mime.encode(json.toByteArray()), java.util.Base64.getEncoder().encodeToString(json.toByteArray()))) {
            val p = assertNotNull(WdttLink.parse(text), text.take(24))
            assertEquals("j", p.name)
            assertEquals("198.51.100.4", p.address)
            assertEquals(56000, p.port)
            assertEquals("pw", p.uuidOrPassword)
            assertEquals(36, extra(p).getInt("workers"))
            assertEquals(9200, extra(p).getInt("listenPort"))
            assertEquals("kk", extra(p).getString("diagKey"))
        }
        assertNull(WdttLink.parse("""{"name":"no peer","password":"pw"}"""))
        assertNull(WdttLink.parse("not a link at all"))
    }

    @Test
    fun `IPv6 peer in brackets`() {
        val p = assertNotNull(WdttLink.parse("qwdtt://config?peer=%5B2001%3Adb8%3A%3A1%5D%3A56000&pass=xyz"))
        assertEquals("2001:db8::1", p.address)
        assertEquals(56000, p.port)
        assertNull(WdttLink.splitPeer("a b"))
        assertNull(WdttLink.splitPeer(""))
        assertNull(WdttLink.splitPeer("host:0"))
        assertNull(WdttLink.splitPeer("host:70000"))
        assertNull(WdttLink.splitPeer("https://host:56000"))
        // Голый адрес без порта — допустим (порт по умолчанию), в том числе IPv6 без скобок.
        assertEquals("host" to null, WdttLink.splitPeer("host"))
        assertEquals("2001:db8::1:56000" to null, WdttLink.splitPeer("2001:db8::1:56000"))
    }

    // --- разбор через общий вход и экспорт

    @Test
    fun `LinkParser dispatches wdtt, qwdtt and JSON`() {
        assertEquals(Protocol.WDTT.id, assertNotNull(LinkParser.parseLine("wdtt://203.0.113.7:56000:56001:9000:s3cret")).protocolId)
        assertEquals(Protocol.WDTT.id, assertNotNull(LinkParser.parseLine("qwdtt://config?peer=203.0.113.7&pass=xyz")).protocolId)
        assertEquals(Protocol.WDTT.id, assertNotNull(LinkParser.parseLine("qwdtt:config?peer=203.0.113.7&pass=xyz")).protocolId)
        assertEquals(Protocol.WDTT.id, assertNotNull(LinkParser.parseLine("""{"peer":"203.0.113.7","pass":"xyz"}""")).protocolId)
        assertNull(LinkParser.parseLine("qwdtt://config?peer=203.0.113.7"))
    }

    @Test
    fun `export - qwdtt link, and hydra node1 for odd profiles`() {
        val p = assertNotNull(LinkParser.parseLine("wdtt://203.0.113.7:56000:56001:9000:s3cret"))
        val link = assertNotNull(LinkBuilder.toLink(p))
        assertTrue(link.startsWith("qwdtt://config?"), link)
        assertTrue("hashes=" !in link, link)
        val back = assertNotNull(WdttLink.parse(link))
        assertEquals(p.address, back.address)
        assertEquals(p.port, back.port)
        assertEquals(p.uuidOrPassword, back.uuidOrPassword)
        assertEquals(extra(p).toString(), extra(back).toString())

        val node = assertNotNull(HydraNodeLink.build(p))
        assertEquals(p.protocolId, assertNotNull(HydraNodeLink.parse(node)).protocolId)
    }

    // --- аргументы клиента

    @Test
    fun `client args - socks mode, peer, password, workers, optional parts`() {
        val base = ServerProfile(name = "w", protocolId = Protocol.WDTT.id, address = "203.0.113.7", port = 56100, uuidOrPassword = "s3cret",
            transport = WdttLink.AUTH_MODE, extra = JSONObject().put("workers", 27).put("listenPort", 9100).toString())
        assertEquals(
            listOf("-mode", "socks", "-peer", "203.0.113.7:56100", "-password", "s3cret", "-socks", "127.0.0.1:10886", "-n", "27",
                "-listen", "127.0.0.1:9100", "-teams-cache", "C"),
            WdttArgs.build(base, 10886, "C"),
        )
        assertEquals(listOf("-mode", "socks", "-peer", "[2001:db8::1]:56000", "-password", "s3cret", "-socks", "127.0.0.1:10886", "-n", "18"),
            WdttArgs.build(base.copy(address = "2001:db8::1", port = 0, extra = ""), 10886, null))
    }

    @Test
    fun `client args - obfs, turn transport and a valid diag key only`() {
        val good = Base64.UrlSafe.encode(ByteArray(32) { 7 })
        val bad = Base64.UrlSafe.encode(ByteArray(31) { 7 })
        val goodNoPad = good.trimEnd('=')
        assertEquals(44, good.length, good)
        assertTrue(good.endsWith("="), good)
        fun args(key: String) = WdttArgs.build(
            ServerProfile(name = "w", protocolId = Protocol.WDTT.id, address = "h", port = 56000, uuidOrPassword = "p",
                extra = JSONObject().put("obfs", "VIDEO").put("turnTransport", "tcp").put("diagKey", key).toString()),
            10886, null,
        )
        val expected = listOf("-mode", "socks", "-peer", "h:56000", "-password", "p", "-socks", "127.0.0.1:10886", "-n", "18",
            "-obfs", "video", "-turn-transport", "tcp")
        assertEquals(expected + listOf("-diag-key", goodNoPad), args(good))
        // Ссылка upstream кодирует ключ без padding — клиенту он и передаётся (parseDiagToken обрезает «=»).
        assertEquals(expected + listOf("-diag-key", goodNoPad), args(goodNoPad))
        assertEquals(expected, args(bad))
        assertEquals(expected, args("not base64url!"))
    }

    @Test
    fun `client args - no address, no password or no socks port is an error`() {
        val p = ServerProfile(name = "w", protocolId = Protocol.WDTT.id, address = "h", port = 56000, uuidOrPassword = "p")
        assertFailsWith<IllegalArgumentException> { WdttArgs.build(p.copy(address = " "), 10886, null) }
        assertFailsWith<IllegalArgumentException> { WdttArgs.build(p.copy(uuidOrPassword = ""), 10886, null) }
        assertFailsWith<IllegalArgumentException> { WdttArgs.build(p, 0, null) }
    }

    @Test
    fun `workers normalisation`() {
        assertEquals(18, WdttArgs.normalizeWorkers(18))
        assertEquals(18, WdttArgs.normalizeWorkers(20))
        assertEquals(162, WdttArgs.normalizeWorkers(500))
        assertEquals(9, WdttArgs.normalizeWorkers(0))
        assertEquals(18, WdttArgs.workers(JSONObject()))
    }

    // --- тумблер ядра

    @Test
    fun `WDTT has its own toggle and is no longer an always-disabled protocol`() {
        assertEquals(EngineToggles.Kind.WDTT, EngineToggles().engineFor(Protocol.WDTT, xrayAvailable = false))
        assertTrue(EngineToggles().isDisabled(Protocol.WDTT, xrayAvailable = false).not())
        assertNull(EngineToggles(wdtt = false).engineFor(Protocol.WDTT, xrayAvailable = false))
        assertTrue(EngineToggles(wdtt = false).isDisabled(Protocol.WDTT, xrayAvailable = false))
    }
}
