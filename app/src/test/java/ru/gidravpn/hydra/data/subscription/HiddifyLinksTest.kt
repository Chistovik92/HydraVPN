package ru.gidravpn.hydra.data.subscription

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile

/**
 * 0.8.6: протоколы только форка hiddify-sing-box. Ссылка → профиль → outbound (и обратно в ссылку),
 * `hydra://node1/…` и единый вход `hydra://`. Формы outbound закреплены по `sing-box check` форка
 * (hiddify-b6df084): конфиг с отклонённым ядром полем здесь не появился бы.
 */
class HiddifyLinksTest {
    private val tunKey = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    private val edPub = "O2onvM62pC1io6jQKm8Nc2UyFXcd4kOmOsBIoYtZ2ik"
    private val u1 = "b831381d-6324-4d53-ad4f-8cda48b30811"

    private fun p(id: String, addr: String, port: Int, key: String, extra: String = "{}", tr: String = "tcp", sec: String = "none") =
        ServerProfile(name = "n", protocolId = id, address = addr, port = port, uuidOrPassword = key, extra = extra, transport = tr, security = sec)

    private fun extra(p: ServerProfile) = JSONObject(p.extra)

    /** JSON равен по содержимому (порядок ключей не важен). */
    private fun jsonEqual(expected: Any, actual: Any): Boolean = when {
        expected is JSONObject && actual is JSONObject -> {
            if (expected.length() != actual.length()) false
            else {
                val keys = expected.keys()
                var ok = true
                while (ok && keys.hasNext()) {
                    val key = keys.next()
                    ok = actual.has(key) && jsonEqual(expected.get(key), actual.get(key))
                }
                ok
            }
        }
        expected is JSONArray && actual is JSONArray ->
            expected.length() == actual.length() &&
                (0 until expected.length()).all { jsonEqual(expected.opt(it), actual.opt(it)) }
        expected is Number && actual is Number -> expected.toDouble() == actual.toDouble()
        else -> expected == actual
    }

    private fun assertJson(expected: String, actual: String) {
        fun parse(s: String): Any = if (s.startsWith("[")) JSONArray(s) else JSONObject(s)
        assertTrue("expected=$expected actual=$actual", jsonEqual(parse(expected), parse(actual)))
    }

    // ------------------------------------------------------------ разбор ссылок Hiddify

    @Test fun mieruRepeatedParams() {
        val p = LinkParser.parseLine("mierus://baozi:manlianpenfen@1.2.3.4:6666?protocol=TCP&protocol=UDP&port=9998-9999&multiplexing=MULTIPLEXING_HIGH&handshake-mode=HANDSHAKE_NO_WAIT#m")!!
        assertEquals(Protocol.MIERU, p.protocol)
        assertEquals("baozi", extra(p).getString("username"))
        assertEquals("manlianpenfen", p.uuidOrPassword)
        assertEquals(6666, p.port)
        // URL-порт — первая привязка (protocol= на один больше, чем port=)
        assertJson("""[{"protocol":"TCP","port":6666},{"protocol":"UDP","portRange":"9998-9999"}]""", extra(p).getString("port_bindings"))
        assertEquals("MULTIPLEXING_HIGH", extra(p).getString("multiplexing"))
        assertEquals("HANDSHAKE_NO_WAIT", extra(p).getString("handshake_mode"))
        // без логина — тоже профиль
        assertEquals("", LinkParser.parseLine("mieru://203.0.113.10:443")!!.uuidOrPassword)
    }

    @Test fun gooserelayLink() {
        val p = LinkParser.parseLine("gooserelay://$tunKey@142.250.0.1:443?script=https://script.google.com/macros/s/id1/exec,id2&sni=a.com,b.com#g")!!
        assertEquals(Protocol.GOOSERELAY, p.protocol)
        assertEquals(tunKey, p.uuidOrPassword)
        assertEquals("id1,id2", extra(p).getString("scripts"))
        assertEquals("a.com,b.com", extra(p).getString("sni"))
        // без ключа — null, хост может отсутствовать (берётся по умолчанию)
        assertNull(LinkParser.parseLine("gooserelay://142.250.0.1:443?script=id1"))
        assertEquals("", LinkParser.parseLine("gooserelay://$tunKey@?script=id1")!!.address)
        // фронт параметром google_host=
        val g = LinkParser.parseLine("gooserelay://$tunKey@?script=id1&google_host=142.250.0.9:8443")!!
        assertEquals("142.250.0.9", g.address)
        assertEquals(8443, g.port)
    }

    @Test fun psiphonAndWarpAutoAddress() {
        val ps = LinkParser.parseLine("psiphon://auto?region=jp&remote_server_list_url=https://e/l&remote_server_list_signature_public_key=kk&scan_cidrs=1.1.1.0/24&scan_max_rtt=500ms&sni=x#p")!!
        assertEquals(Protocol.PSIPHON, ps.protocol)
        assertEquals("", ps.address)
        assertEquals("", ps.uuidOrPassword)
        val e = extra(ps)
        assertEquals("jp", e.getString("egress_region"))
        assertEquals("https://e/l", e.getString("remote_server_list_url"))
        assertEquals("kk", e.getString("remote_server_list_signature_public_key"))
        assertEquals("1.1.1.0/24", e.getString("scanner_cidrs"))
        assertEquals("500ms", e.getString("scanner_max_rtt"))
        // чужой параметр в профиль не попадает
        assertFalse(extra(ps).has("sni"))

        val w = LinkParser.parseLine("warp://reg-id@auto?mode=masque&mtu=1280&scan_ports=2408,500&scan_timeout=3#w")!!
        assertEquals(Protocol.WARP, w.protocol)
        assertEquals("", w.address)
        assertEquals("reg-id", w.uuidOrPassword)
        assertEquals("masque", extra(w).getString("mode"))
        assertEquals("3", extra(w).getString("scanner_timeout"))
        assertEquals("2408,500", extra(w).getString("scanner_ports"))
        assertNull(HiddifyLinks.parse("warp://auto?mode=wg"))
    }

    @Test fun dnsTunnels() {
        val soar = LinkParser.parseLine("soar://t.example.com?pk=$edPub&resolvers=1.1.1.1,8.8.8.8&tcp=on#s")!!
        assertEquals(Protocol.SOAR, soar.protocol)
        assertEquals(edPub, soar.uuidOrPassword)
        assertEquals("1.1.1.1,8.8.8.8", extra(soar).getString("resolvers"))
        assertEquals("on", extra(soar).getString("tcp"))
        assertNull(HiddifyLinks.parse("soar://t.example.com"))

        val dnstt = LinkParser.parseLine("dnstt://t.example.com?pubkey=0000&resolver=1.1.1.1&recordType=TXT#d")!!
        assertEquals(Protocol.DNSTT, dnstt.protocol)
        assertEquals("TXT", extra(dnstt).getString("record_type"))
        assertNull(HiddifyLinks.parse("dnstt://t.example.com"))

        val md = LinkParser.parseLine("masterdns://t.example.com?key=k&resolvers=1.1.1.1&encryption=aes#m")!!
        assertEquals(Protocol.MASTERDNS, md.protocol)
        assertEquals("k", md.uuidOrPassword)
        assertNull(HiddifyLinks.parse("masterdns://t.example.com?resolvers=1.1.1.1"))
    }

    @Test fun masqueLink() {
        val m = LinkParser.parseLine("masque://162.159.198.2:443?privateKey=PK&publicKey=PUB&ip=172.16.0.2/32&mtu=1280&sni=example.com&h2=1&insecure=1#m")!!
        assertEquals(Protocol.MASQUE, m.protocol)
        assertEquals("PK", m.uuidOrPassword)
        assertEquals("162.159.198.2", m.address)
        assertEquals(443, m.port)
        val e = extra(m)
        assertEquals("PUB", e.getString("endpoint_public_key"))
        assertEquals("172.16.0.2", e.getString("ipv4"))
        assertTrue(e.getBoolean("use_http2"))
        assertTrue(e.getBoolean("insecure"))
        assertEquals("1280", e.getString("mtu"))
        // ключ в userinfo, endpoint параметром
        val d = LinkParser.parseLine("masque://PK@?endpoint=162.159.198.60:443")!!
        assertEquals("PK", d.uuidOrPassword)
        assertEquals("162.159.198.60", d.address)
        // ключ в userinfo, endpoint — хост ссылки вместе с портом
        val k = LinkParser.parseLine("masque://PK@162.159.198.2:8095?address=172.16.0.2/32&transport=h3")!!
        assertEquals("PK", k.uuidOrPassword)
        assertEquals("162.159.198.2", k.address)
        assertEquals(8095, k.port)
        assertEquals("172.16.0.2", extra(k).getString("ipv4"))
    }

    // ------------------------------------------------------------ outbound (формы проверены ядром)

    @Test fun outboundShapes() {
        val mieru = HiddifyLinks.outbound(p("mieru", "example.com", 2000, "p", """{"username":"u","port_bindings":[{"port":2000,"protocol":"tcp"},{"portRange":"3000-3001","protocol":"udp"}],"multiplexing":"low"}"""))!!
        assertEquals("example.com", mieru.getString("server"))
        // несколько привязок — server_port опускается (иначе ядро: «Transport of Server Port is not defined»)
        assertFalse(mieru.has("server_port"))
        assertJson("""[{"port":2000,"protocol":"tcp"},{"portRange":"3000-3001","protocol":"udp"}]""", mieru.getJSONArray("portBindings").toString())
        assertEquals("low", mieru.getString("multiplexing"))
        val mieru1 = HiddifyLinks.outbound(p("mieru", "example.com", 2000, "p", """{"username":"u","port_bindings":[{"port":2000,"protocol":"tcp"}]}"""))!!
        assertEquals(2000, mieru1.getInt("server_port"))
        assertNull(HiddifyLinks.outbound(p("mieru", "example.com", 2000, "p")))

        val gr = HiddifyLinks.outbound(p("gooserelay", "", 0, tunKey, """{"scripts":["id1","id2"],"sni":"a.com"}"""))!!
        assertEquals(tunKey, gr.getString("tunnel_key"))
        assertJson("""["id1","id2"]""", gr.getJSONArray("script_keys").toString())
        assertNull(HiddifyLinks.outbound(p("gooserelay", "", 0, "", """{"scripts":["id1"]}""")))

        val ps = HiddifyLinks.outbound(p("psiphon", "", 0, "", """{"egress_region":"jp","scanner_cidrs":"1.1.1.0/24","scanner_count":5,"scanner_max_rtt":"500ms","scanner_timeout":"3"}"""))!!
        assertEquals("jp", ps.getString("egress_region"))
        val sc = ps.getJSONObject("scanner")
        assertJson("""["1.1.1.0/24"]""", sc.getJSONArray("cidrs").toString())
        assertEquals(5, sc.getInt("count"))
        assertEquals("500ms", sc.getString("max_rtt"))
        assertEquals("3s", sc.getString("timeout"))
        // выключенный сканер — блока нет
        assertFalse(HiddifyLinks.outbound(p("psiphon", "", 0, "", """{"scanner_enabled":false,"scanner_cidrs":"1.1.1.0/24"}"""))!!.has("scanner"))

        for ((id, key, extra) in listOf(
            Triple("soar", edPub, """{"resolvers":"1.1.1.1,8.8.8.8","tcp":"on"}"""),
            Triple("dnstt", "0000", """{"resolvers":"1.1.1.1","record_type":"TXT","mtu":"1200"}"""),
            Triple("masterdns", "k", """{"resolvers":"1.1.1.1","encryption":"aes","mode":"tcp"}"""))) {
            val o = HiddifyLinks.outbound(p(id, "t.example.com", 0, key, extra))!!
            assertEquals(id, o.getString("type"))
            assertFalse("resolvers не пустой", o.getJSONArray("resolvers").length() == 0)
            if (id == "dnstt") { assertEquals("TXT", o.getString("record-type")); assertEquals(1200, o.getInt("mtu")) }
            if (id == "soar") assertEquals("on", o.getString("tcp"))
        }

        val mq = HiddifyLinks.outbound(p("masque", "162.159.197.1", 443, "PK", """{"endpoint_public_key":"PUB","sni":"example.com","use_http2":true,"mtu":"1280","insecure":true,"vhttp":"h3"}"""))!!
        assertJson("""{"private_key":"PK","endpoint_v4":"162.159.197.1:443","ipv4":"172.16.0.2","endpoint_public_key":"PUB"}""", mq.getJSONObject("device").toString())
        val mqMin = HiddifyLinks.outbound(p("masque", "162.159.197.1", 443, "PK"))!!
        assertFalse(mqMin.has("use_http2"))
        assertFalse(mqMin.has("tls"))

        val su = HiddifyLinks.outbound(p("sudoku", "127.0.0.1", 2000, "k", """{"aead_method":"aes-128-gcm","padding_max":100,"http_mask":true,"http_mask_host":"a.com"}"""))!!
        assertEquals("aes-128-gcm", su.getString("aead_method"))
        assertEquals(100, su.getInt("padding_max"))
        assertEquals("a.com", su.getJSONObject("http_mask").getString("host"))
        assertNull(HiddifyLinks.outbound(p("sudoku", "127.0.0.1", 2000, "")))

        assertEquals("vk", HiddifyLinks.outbound(p("call", "vk", 0, "", """{"join_link":"https://vk.me/join/abc"}"""))!!.getString("platform"))
        assertNull(HiddifyLinks.outbound(p("call", "nope", 0, "", """{"join_link":"x"}""")))
    }

    @Test fun warpEndpoint() {
        val e = HiddifyLinks.outbound(p("warp", "", 0, "reg-id", """{"mode":"wg","mtu":"1280","license":"l","scanner_ports":"2408,500","scanner_noise_presets":"dns-google","scanner_max_rtt":"1","scanner_count":10}"""))!!
        assertEquals("warp", e.getString("type"))
        assertEquals("wg", e.getString("mode"))
        assertEquals("reg-id", e.getString("unique_identifier"))
        assertEquals(1280, e.getInt("mtu"))
        assertEquals("l", e.getJSONObject("profile").getString("license"))
        assertFalse("адрес auto — сканер сам ищет endpoint", e.has("server"))
        val sc = e.getJSONObject("scanner")
        assertJson("""[2408,500]""", sc.getJSONArray("ports").toString())
        assertEquals("1s", sc.getString("max_rtt"))
        // адрес и порт заданы — попадают в endpoint
        val e2 = HiddifyLinks.outbound(p("warp", "162.159.192.1", 2408, "reg-id", """{"mode":"awg"}"""))!!
        assertEquals("162.159.192.1", e2.getString("server"))
        assertEquals(2408, e2.getInt("server_port"))
        assertNull(HiddifyLinks.outbound(p("warp", "", 0, "")))
    }

    @Test fun shadowtlsCompanion() {
        val p = p("shadowtls", "127.0.0.1", 443, "pw", """{"version":3,"ss_password":"sp","method":"chacha20-ietf-poly1305"}""", sec = "tls")
        val cfg = SingBoxConfigBuilder.build(p)
        val outs = (0 until cfg.getJSONArray("outbounds").length()).map { cfg.getJSONArray("outbounds").getJSONObject(it) }
        val st = outs.single { it.optString("tag") == "proxy" }
        assertEquals("shadowtls", st.getString("type"))
        assertEquals("shadowtls-in", st.getString("detour"))
        val ss = outs.single { it.optString("tag") == "shadowtls-in" }
        assertEquals("shadowsocks", ss.getString("type"))
        assertEquals("sp", ss.getString("password"))
        assertEquals("chacha20-ietf-poly1305", ss.getString("method"))
        assertNull("эндпоинты и ShadowTLS узлом цепочки быть не могут", SingBoxConfigBuilder.nodeOutbound(p, "x"))
    }

    @Test fun bondAndTunnel() {
        val inner = "vless://$u1@127.0.0.1:2000?security=tls&sni=example.com"
        val bond = HiddifyLinks.outbound(p("bond", "", 0, "", """{"members":[{"link":"$inner","down":60,"up":60,"count":1},{"link":"$inner","down":40,"up":40}]}"""))!!
        assertEquals("bond", bond.getString("type"))
        val arr = bond.getJSONArray("outbounds")
        assertEquals(2, arr.length())
        assertEquals(60, arr.getJSONObject(0).getInt("download_ratio"))
        assertEquals(40, arr.getJSONObject(1).getInt("upload_ratio"))
        assertEquals("vless", arr.getJSONObject(0).getJSONObject("outbound").getString("type"))
        assertFalse(arr.getJSONObject(0).getJSONObject("outbound").has("tag"))
        // сумма долей ≠ 100 — делим поровну
        val even = HiddifyLinks.outbound(p("bond", "", 0, "", """{"members":[{"link":"$inner","down":10,"up":10},{"link":"$inner","down":10,"up":10}]}"""))!!
        assertEquals(50, even.getJSONArray("outbounds").getJSONObject(1).getInt("download_ratio"))
        assertNull(HiddifyLinks.outbound(p("bond", "", 0, "")))

        val t = HiddifyLinks.outbound(p("tunnel", "", 0, u1, """{"key":"b831381d-6324-4d53-ad4f-8cda48b30812","link":"$inner"}"""))!!
        assertEquals("tunnel_client", t.getString("type"))
        assertEquals(u1, t.getString("uuid"))
        assertEquals("vless", t.getJSONObject("outbound").getString("type"))
        assertFalse(t.getJSONObject("outbound").has("tag"))
        assertNull(SingBoxConfigBuilder.nodeOutbound(p("tunnel", "", 0, u1), "x"))
    }

    // ------------------------------------------------------------ сборка ссылок (закреплённые строки)

    @Test fun linkVectors() {
        assertEquals("mierus://u:p@example.com:2000?protocol=tcp&port=2000&protocol=udp&port=3000-3001&multiplexing=low&handshake-mode=default#n",
            LinkBuilder.toLink(p("mieru", "example.com", 2000, "p", """{"username":"u","port_bindings":[{"port":2000,"protocol":"tcp"},{"portRange":"3000-3001","protocol":"udp"}],"multiplexing":"low","handshake_mode":"default"}""")))
        assertEquals("gooserelay://$tunKey@?script=id1&sni=a.com#n",
            LinkBuilder.toLink(p("gooserelay", "", 0, tunKey, """{"scripts":["id1"],"sni":"a.com"}""")))
        assertEquals("gooserelay://$tunKey@142.250.0.1:443?script=id1%2Cid2#n",
            LinkBuilder.toLink(p("gooserelay", "142.250.0.1", 443, tunKey, """{"scripts":"id1,id2"}""")))
        assertEquals("psiphon://auto?region=jp&scancidrs=1.1.1.1%2F32&maxrtt=500ms#n",
            LinkBuilder.toLink(p("psiphon", "", 0, "", """{"egress_region":"jp","scanner_cidrs":"1.1.1.1/32","scanner_max_rtt":"500ms","scanner_enabled":true}""")))
        assertEquals("soar://t.example.com?pk=$edPub&resolvers=1.1.1.1%2C8.8.8.8&tcp=on#n",
            LinkBuilder.toLink(p("soar", "t.example.com", 0, edPub, """{"resolvers":"1.1.1.1,8.8.8.8","tcp":"on"}""")))
        assertEquals("warp://reg-id@auto?mode=wg&mtu=1280&license=l#n",
            LinkBuilder.toLink(p("warp", "", 0, "reg-id", """{"mode":"wg","mtu":"1280","license":"l"}""")))
        assertEquals("warp://reg-id@engage.cloudflareclient.com:2408?mode=awg#n",
            LinkBuilder.toLink(p("warp", "engage.cloudflareclient.com", 2408, "reg-id", """{"mode":"awg"}""")))
        assertEquals("masque://162.159.197.1:443?privateKey=PK&publickey=PUB&ip=172.16.0.2%2F32&sni=example.com&h2=1#n",
            LinkBuilder.toLink(p("masque", "162.159.197.1", 443, "PK", """{"endpoint_public_key":"PUB","ipv4":"172.16.0.2/32","sni":"example.com","use_http2":true}""")))
        assertEquals("dnstt://t.example.com?pubkey=0000&resolver=1.1.1.1&recordtype=TXT#n",
            LinkBuilder.toLink(p("dnstt", "t.example.com", 0, "0000", """{"resolvers":"1.1.1.1","record_type":"TXT"}""")))
        assertEquals("masterdns://t.example.com?key=k&resolvers=1.1.1.1#n",
            LinkBuilder.toLink(p("masterdns", "t.example.com", 0, "k", """{"resolvers":"1.1.1.1"}""")))
    }

    @Test fun roundTripKeepsOutbound() {
        val inner = "vless://$u1@127.0.0.1:2000?security=tls&sni=example.com"
        val profiles = listOf(
            p("mieru", "example.com", 2000, "p", """{"username":"u","port_bindings":[{"port":2000,"protocol":"tcp"},{"portRange":"3000-3001","protocol":"udp"}],"multiplexing":"low"}"""),
            p("gooserelay", "142.250.0.1", 443, tunKey, """{"scripts":"id1,id2","sni":"a.com"}"""),
            p("gooserelay", "", 0, tunKey, """{"scripts":"id1"}"""),
            p("psiphon", "", 0, "", """{"egress_region":"jp","scanner_cidrs":"1.1.1.1/32","scanner_max_rtt":"500ms"}"""),
            p("soar", "t.example.com", 0, edPub, """{"resolvers":"1.1.1.1,8.8.8.8","tcp":"on"}"""),
            p("dnstt", "t.example.com", 0, "0000", """{"resolvers":"1.1.1.1"}"""),
            p("masterdns", "t.example.com", 0, "k", """{"resolvers":"1.1.1.1"}"""),
            p("masque", "162.159.197.1", 443, "PK", """{"endpoint_public_key":"PUB","ipv4":"172.16.0.2/32","sni":"example.com","use_http2":true}"""),
            p("warp", "", 0, "reg-id", """{"mode":"wg","mtu":"1280","license":"l","scanner_ports":"2408,500"}"""),
            p("warp", "engage.cloudflareclient.com", 2408, "reg-id", """{"mode":"awg"}"""),
            p("sudoku", "127.0.0.1", 2000, "k", """{"aead_method":"aes-128-gcm","http_mask":true,"http_mask_host":"a.com"}"""),
            p("bond", "", 0, "", """{"members":[{"link":"$inner","down":100,"up":100}]}"""),
            p("call", "telemost", 0, "", """{"join_link":"https://example.com/j"}"""),
            p("tunnel", "", 0, u1, """{"key":"b831381d-6324-4d53-ad4f-8cda48b30812","link":"$inner"}"""),
            p("shadowtls", "127.0.0.1", 443, "pw", """{"version":3,"ss_password":"sp"}""", sec = "tls"),
        )
        for (x in profiles) {
            val link = LinkBuilder.toLink(x)!!
            val y = LinkParser.parseLine(link)
            assertEquals("не разбирается обратно: $link", outbound(x), outbound(y))
        }
        // без общепринятой ссылки — формат Hydra
        assertTrue(LinkBuilder.toLink(profiles.last())!!.startsWith("hydra://node1/"))
    }

    private fun outbound(p: ServerProfile?): String? = when (p?.protocol) {
        null -> null
        Protocol.WARP, Protocol.TUNNEL -> HiddifyLinks.outbound(p).toString()
        else -> SingBoxConfigBuilder.nodeOutbound(p, "proxy").toString()
    }

    // ------------------------------------------------------------ hydra://: единый вход

    @Test fun hydraDispatch() {
        val sudoku = "hydra://node1/eyJ2IjoxLCJwIjoic3Vkb2t1IiwibiI6Im4iLCJhIjoiMTI3LjAuMC4xIiwibyI6MjAwMCwiayI6ImsiLCJmIjoiIiwicyI6IiIsInQiOiJ0Y3AiLCJyIjoiIiwiZSI6Im5vbmUiLCJsIjoiIiwiaSI6ImNocm9tZSIsIngiOnsiYWVhZF9tZXRob2QiOiJhZXMtMTI4LWdjbSIsImh0dHBfbWFzayI6dHJ1ZSwiaHR0cF9tYXNrX2hvc3QiOiJhLmNvbSJ9fQ=="
        val s = HydraLink.decode(sudoku)
        assertTrue(s is HydraLink.Server)
        assertEquals("sudoku", (s as HydraLink.Server).profile.protocolId)
        assertEquals("k", s.profile.uuidOrPassword)
        assertEquals("a.com", extra(s.profile).getString("http_mask_host"))
        assertEquals(sudoku, HydraNodeLink.build(s.profile))
        assertEquals(sudoku, LinkBuilder.toLink(s.profile))
        assertEquals(sudoku, LinkParser.parseLine(sudoku)?.let { HydraNodeLink.build(it) })

        val call = "hydra://node1/eyJ2IjoxLCJwIjoiY2FsbCIsIm4iOiJuIiwiYSI6InRlbGVtb3N0IiwibyI6MCwiayI6IiIsImYiOiIiLCJzIjoiIiwidCI6InRjcCIsInIiOiIiLCJlIjoibm9uZSIsImwiOiIiLCJpIjoiY2hyb21lIiwieCI6eyJqb2luX2xpbmsiOiJodHRwczovL2V4YW1wbGUuY29tL2oifX0="
        assertEquals("telemost", (HydraLink.decode(call) as HydraLink.Server).profile.address)
        assertEquals(call, HydraNodeLink.build(LinkParser.parseLine(call)!!))

        // подписка — тот же вход
        assertTrue(HydraLink.decode("hydra://crypt1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI") is HydraLink.Subscription)
        assertNull(HydraLink.decode("hydra://node1/"))
        assertNull(HydraLink.decode("hydra://unknown/abc"))
        assertNull(HydraLink.decode("vless://u@h:443"))
        assertNull(HydraLink.decode("hydra://node1/" + "A".repeat(9)))  // не JSON
    }

    @Test fun transportParamsOfFork() {
        val o = SingBoxConfigBuilder.nodeOutbound(LinkParser.parseLine(
            "vless://$u1@127.0.0.1:443?security=tls&sni=example.com&type=xhttp&mode=packet-up&path=%2Fxh&extra=%7B%22xPaddingBytes%22%3A%22100-1000%22%2C%22noGRPCHeader%22%3Atrue%7D#x")!!, "proxy")!!
        val t = o.getJSONObject("transport")
        assertEquals("xhttp", t.getString("type"))
        assertEquals("packet-up", t.getString("mode"))
        assertEquals("/xh", t.getString("path"))
        assertEquals("100-1000", t.getString("x_padding_bytes"))
        assertTrue(t.getBoolean("no_grpc_header"))

        val k = SingBoxConfigBuilder.nodeOutbound(LinkParser.parseLine("vless://$u1@127.0.0.1:2000?type=kcp&mtu=1350&tti=20&uplinkCapacity=5&downlink_capacity=20#x")!!, "proxy")!!
        assertJson("""{"type":"kcp","mtu":1350,"tti":20,"uplink_capacity":5,"downlink_capacity":20}""", k.getJSONObject("transport").toString())

        val enc = SingBoxConfigBuilder.nodeOutbound(LinkParser.parseLine("vless://$u1@127.0.0.1:443?security=tls&encryption=mlkem768x25519plus.native.1rtt.$edPub#x")!!, "proxy")!!
        assertEquals("mlkem768x25519plus.native.1rtt.$edPub", enc.getString("encryption"))
        // `none` — обычный VLESS
        assertFalse(SingBoxConfigBuilder.nodeOutbound(LinkParser.parseLine("vless://$u1@127.0.0.1:443?encryption=none#x")!!, "proxy")!!.has("encryption"))

        val mux = SingBoxConfigBuilder.nodeOutbound(LinkParser.parseLine("vless://$u1@127.0.0.1:443?muxtype=rmux&muxmaxc=4&muxpad=1&muxup=10&muxdown=50#x")!!, "proxy")!!
        val m = mux.getJSONObject("multiplex")
        assertEquals("rmux", m.getString("protocol"))
        assertEquals(4, m.getInt("max_connections"))
        assertTrue(m.getBoolean("padding"))
        assertJson("""{"enabled":true,"up_mbps":10,"down_mbps":50}""", m.getJSONObject("brutal").toString())

        val fm = SingBoxConfigBuilder.nodeOutbound(LinkParser.parseLine("trojan://pw@127.0.0.1:443?security=tls&fm=%7B%22tcp%22%3A%5B%7B%22type%22%3A%22fragment%22%7D%5D%7D#x")!!, "proxy")!!
        assertJson("""{"tcp":[{"type":"fragment"}]}""", fm.getJSONObject("finalmask").toString())

        val xd = SingBoxConfigBuilder.nodeOutbound(LinkParser.parseLine(
            "vless://$u1@127.0.0.1:443?security=tls&type=xdrive&xdrive=%7B%22service%22%3A%22google-drive%22%2C%22remoteFolder%22%3A%22f%22%2C%22address%22%3A%22front.example.com%22%2C%22port%22%3A8443%7D#x")!!, "proxy")!!
        val xt = xd.getJSONObject("transport")
        assertEquals("xdrive", xt.getString("type"))
        assertEquals("front.example.com", xt.getString("fronting_address"))
        assertEquals(8443, xt.getInt("fronting_port"))
        assertEquals("f", xt.getString("remote_folder"))
    }

    // ------------------------------------------------------------ общие помощники ссылок

    @Test fun sharedHelpers() {
        assertEquals(listOf("protocol" to "tcp", "port" to "2000", "protocol" to "udp"), UriParser.parse("m://h?protocol=tcp&port=2000&protocol=udp").queryPairs())
        assertEquals(mapOf("protocol" to "udp", "port" to "2000"), UriParser.parse("m://h?protocol=tcp&port=2000&protocol=udp").queryMap())
        assertEquals("?a=1&b=x%20y", queryStr(listOf("a" to "1", "b" to "x y", "c" to "")))
        assertEquals("", queryStr(emptyMap<String, String>()))
        assertEquals("[2001:db8::1]", linkHost("2001:db8::1"))
        assertNull("таблицы «схема → протокол» нет — только разбор ссылки", LinkParser.parseLine("hinvalid://a@203.0.113.10:443"))
        assertTrue(HiddifyLinks.FORK_ONLY.containsAll(HiddifyLinks.HYDRA_ONLY))
        assertFalse("протоколы из самого sing-box 1.14.7 остаются в Classic", HiddifyLinks.FORK_ONLY.contains(Protocol.ANYTLS))
    }
}
