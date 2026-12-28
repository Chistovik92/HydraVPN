package ru.gidravpn.hydra.desktop

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.LinkParser
import ru.gidravpn.hydra.desktop.core.DesktopConfig
import ru.gidravpn.hydra.desktop.ui.engineLabel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 0.8.7: AmneziaWG на ПК — эндпоинт `awg` форка hiddify-sing-box (собран с `with_awg`, как libbox Android/iOS).
 * Параметры всех поколений (1.0 / 1.5 / 2.0 / 3.x) переходят из профиля в конфиг; конфигы складываются в
 * `build/singbox-configs` для проверки настоящим ядром (`sing-box check`).
 */
class AwgDesktopConfigTest {

    private val api = DesktopConfig.Api(9090, "secret")
    private val dumpDir = System.getProperty("hydra.configDump")?.let { File(it).apply { mkdirs() } }

    private val iface = "PrivateKey = eCtXsJZ27+4PbhDkHnB923tkUn2Gj59wZw5wFA75MnU=\nAddress = 10.8.0.2/32\n"
    private val peer = "\n\n[Peer]\nPublicKey = Cr8hWlKvtDt7nrvf+f0brNQQzabAqrjfBvas9pmowjo=\nEndpoint = example.com:51820\nAllowedIPs = 0.0.0.0/0, ::/0\n"

    private fun profile(conf: String): ServerProfile =
        assertNotNull(LinkParser.parseLine(conf), "не разобралось").copy(id = 7)

    private fun strings(a: org.json.JSONArray) = (0 until a.length()).map { a.getString(it) }

    private fun endpoint(cfg: JSONObject): JSONObject = cfg.getJSONArray("endpoints").let { e ->
        assertEquals(1, e.length()); e.getJSONObject(0)
    }

    @Test
    fun `amneziawg 1_0 is supported and goes to the awg endpoint`() {
        // 1.0: H1–H4 целыми числами — ядро ждёт строки и здесь, и в диапазонах 2.0 (числом — «cannot unmarshal number»)
        val p = profile("[Interface]\n$iface" + "Jc = 4\nJmin = 40\nJmax = 70\nS1 = 15\nS2 = 16\nH1 = 1234567\nH2 = 2345678\nH3 = 3456789\nH4 = 4567890\n$peer")
        assertEquals(Protocol.AMNEZIAWG.id, p.protocolId)
        assertEquals("1.0", JSONObject(p.extra).optString("awg_version"))
        assertTrue(DesktopConfig.isSupported(p))
        assertEquals(EngineToggles.Kind.AWG, DesktopConfig.engineFor(p, DesktopSettings(), xrayAvailable = false))
        assertEquals("AmneziaWG", engineLabel(DesktopConfig.engineFor(p, DesktopSettings(), false)))

        val cfg = DesktopConfig.build(p, DesktopSettings(), Os.LINUX, api, null)
        val ep = endpoint(cfg)
        assertEquals("awg", ep.getString("type")); assertEquals("proxy", ep.getString("tag"))
        assertEquals(listOf("10.8.0.2/32"), strings(ep.getJSONArray("address")))
        assertEquals("eCtXsJZ27+4PbhDkHnB923tkUn2Gj59wZw5wFA75MnU=", ep.getString("private_key"))
        assertEquals(1380, ep.getInt("mtu"))   // обфускация добавляет заголовки: не 1408 по умолчанию
        val awg = ep.getJSONObject("awg")
        assertEquals(4, awg.getInt("jc")); assertEquals(40, awg.getInt("jmin")); assertEquals(70, awg.getInt("jmax"))
        assertEquals(15, awg.getInt("s1")); assertEquals(16, awg.getInt("s2"))
        assertEquals("1234567", awg.getString("h1")); assertEquals("4567890", awg.getString("h4"))
        for (k in listOf("s3", "i1", "header_protection_key", "random_trailers", "disable_cookies")) assertFalse(awg.has(k), k)
        val pr = ep.getJSONArray("peers").getJSONObject(0)
        assertEquals("example.com", pr.getString("address")); assertEquals(51820, pr.getInt("port"))
        assertEquals("Cr8hWlKvtDt7nrvf+f0brNQQzabAqrjfBvas9pmowjo=", pr.getString("public_key"))
        assertEquals(listOf("0.0.0.0/0", "::/0"), strings(pr.getJSONArray("allowed_ips")))
        assertFalse(pr.has("pre_shared_key")); assertFalse(pr.has("persistent_keepalive_interval"))
        // Устаревшего outbound'а wireguard не осталось; правила ссылаются на тот же тег
        val outs = cfg.getJSONArray("outbounds")
        assertFalse((0 until outs.length()).any { outs.getJSONObject(it).optString("type") == "wireguard" })
        assertTrue(cfg.getJSONObject("route").toString().contains("\"proxy\""))
        dumpDir?.let { File(it, "awg-1.0.json").writeText(cfg.toString(2)) }
    }

    @Test
    fun `amneziawg 3_x keeps header protection key padding timers and flags`() {
        val key = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { (it + 1).toByte() })
        val p = profile("[Interface]\n${iface}MTU = 1280\nJc = 4\nJmin = 40\nJmax = 70\nS1 = 15\nS2 = 16\nS3 = 17\nS4 = 18\nH1 = 1-1\nH2 = 2-2\nH3 = 3-3\nH4 = 4-4\nI1 = 5-5\n" +
            "HeaderProtectionKey = $key\nContentPaddingAddition = 4-32\nRekeyAfterTime = 120-300\nRandomTrailers = on\nDisableCookies = on\n" +
            "\n\n[Peer]\nPublicKey = Cr8hWlKvtDt7nrvf+f0brNQQzabAqrjfBvas9pmowjo=\nPresharedKey = AAAA\nEndpoint = 203.0.113.5:51820\nAllowedIPs = 0.0.0.0/0\nPersistentKeepalive = 25\n")
        assertEquals("3.x", JSONObject(p.extra).optString("awg_version"))
        val cfg = DesktopConfig.build(p, DesktopSettings(), Os.WINDOWS, api, null)
        val ep = endpoint(cfg)
        assertEquals(1280, ep.getInt("mtu"))
        val awg = ep.getJSONObject("awg")
        // base64 из .conf → hex, как в UAPI amneziawg-go
        assertEquals("0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20", awg.getString("header_protection_key"))
        assertEquals("4-32", awg.getString("content_padding_addition"))
        assertEquals("120-300", awg.getString("rekey_after_time"))
        assertEquals("5-5", awg.getString("i1")); assertEquals(17, awg.getInt("s3")); assertEquals(18, awg.getInt("s4"))
        assertTrue(awg.getBoolean("random_trailers")); assertTrue(awg.getBoolean("disable_cookies"))
        assertFalse(awg.has("rekey_timeout"))   // не задано — не отправляем
        val pr = ep.getJSONArray("peers").getJSONObject(0)
        assertEquals("203.0.113.5", pr.getString("address"))
        assertEquals("AAAA", pr.getString("preshared_key")); assertFalse(pr.has("pre_shared_key"))
        assertEquals(25, pr.getInt("persistent_keepalive_interval"))
        dumpDir?.let { File(it, "awg-3.x.json").writeText(cfg.toString(2)) }
    }

    @Test
    fun `stock core builds (classic for windows) do not offer amneziawg`() {
        // Hydra Classic для Windows (Windows 7, 32 бита) — стоковый sing-box 1.14.7 без `awg`
        val awg = ServerProfile(name = "awg", protocolId = Protocol.AMNEZIAWG.id, address = "x", port = 1)
        assertEquals(!ru.gidravpn.hydra.desktop.Platform.classic || ru.gidravpn.hydra.desktop.Platform.os != Os.WINDOWS, DesktopConfig.isSupported(awg))
    }
}
