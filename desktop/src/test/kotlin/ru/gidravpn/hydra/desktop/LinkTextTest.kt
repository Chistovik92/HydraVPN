package ru.gidravpn.hydra.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import ru.gidravpn.hydra.data.subscription.HydraCryptLink
import ru.gidravpn.hydra.data.subscription.LinkText
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Единая нормализация ссылок (0.8.7, `LinkText`) — те же векторы, что `LinkTextTest` на Android и
 * `LinkTextTests.swift` в HydraKit (iOS): ссылка из чата/QR открывается одинаково на всех платформах.
 * Плюс — путь ПК целиком: аргумент командной строки / файл LinkHandoff → AppController.import.
 */
class LinkTextTest {

    private val crypt = "hydra://crypt1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI"
    private val cryptUrl = "https://sub.your-provider.example/abc123token"

    // --- нормализация (векторы общие с Android/iOS) ---

    @Test fun `trims, strips BOM and wrapping quotes`() {
        assertEquals("vless://u@h:443", LinkText.normalize("  vless://u@h:443 \n"))
        assertEquals("vless://u@h:443", LinkText.normalize("\uFEFFvless://u@h:443"))
        assertEquals("vless://u@h:443", LinkText.normalize(" \uFEFF vless://u@h:443\r\n"))
        for (w in listOf("<$crypt>", "«$crypt»", "\"$crypt\"", "'$crypt'", "  <$crypt>  ", "\"<$crypt>\"", "« \"$crypt\" »")) {
            assertEquals(crypt, LinkText.normalize(w), w)
        }
    }

    @Test fun `lowercases scheme only`() {
        assertEquals("hydra://CRYPT1/" + crypt.removePrefix("hydra://crypt1/"), LinkText.normalize("HYDRA://CRYPT1/" + crypt.removePrefix("hydra://crypt1/")))
        assertEquals("vless://Uuid@Host.Example:443#Name", LinkText.normalize("VLESS://Uuid@Host.Example:443#Name"))
        assertEquals("https://Sub.Example.com/AbC", LinkText.normalize("HTTPS://Sub.Example.com/AbC"))
    }

    @Test fun `payload case is not touched`() {
        val upper = crypt.uppercase()
        assertEquals("hydra" + upper.removePrefix("HYDRA"), LinkText.normalize(upper))
        // Испорченный регистром payload — честный отказ, а не «починка».
        assertTrue(LinkText.isHydra(upper))
        assertNull(HydraCryptLink.decode(upper))
    }

    @Test fun `supported schemes are untouched beyond scheme case`() {
        val links = listOf(
            "vless://b831381d-6324-4d53-ad4f-8cda48b30811@203.0.113.10:443?security=reality&sni=example.com#Test",
            "vmess://eyJhZGQiOiIxOTIuMC4yLjEiLCJwb3J0IjoiNDQzIiwiaWQiOiJ1In0=",
            "trojan://pw@t.example.com:443?security=tls&sni=t.example#T",
            "ss://YWVzLTI1Ni1nY206cGFzc3dvcmQ@203.0.113.10:8388#SS",
            "hysteria2://pw@h.example.com:8443?sni=h.example#H",
            "tuic://uuid:pw@[2001:db8::1]:443?sni=t.example#T6",
            "wireguard://privkey@203.0.113.5:51820?publickey=pbk#WG",
            "awg://privkey@203.0.113.5:51820?publickey=pbk#AWG",
            "sstp://user:pass@203.0.113.6:443#S",
            "l2tp://user:pass@203.0.113.6:1701#L",
            "pptp://user:pass@203.0.113.6:1723#P",
            "olcrtc://meet.jit.si/room#key",
            "openflux://v1/abc",
            "byedpi://?s=strategy#B",
            "qwdtt://config?host=h.example&room=r",
            "hydra://node1/eyJ2IjoxLCJwIjoidmxlc3MifQ",
            crypt,
            "sing-box://import-remote-profile?url=https%3A%2F%2Fsub.example.com%2Fa",
            "clash://install-config?url=https%3A%2F%2Fsub.example.com%2Fa",
            "hiddify://import/https://sub.example.com/a",
            "v2rayng://install-sub?url=https%3A%2F%2Fsub.example.com%2Fa",
            "olcbox://add?url=https%3A%2F%2Fsub.example.com%2Fa",
            "https://sub.example.com/sub/abc123token",
            "http://sub.example.com/sub/abc123token",
            "hydravpn-router://192.168.1.1:8088?token=abcdef0123456789&tls=1",
        )
        links.forEach { assertEquals(it, LinkText.normalize(it)) }
        links.forEach { l ->
            val upperScheme = l.substringBefore("://").uppercase() + "://" + l.substringAfter("://")
            val dirty = "  \uFEFF<$upperScheme>  \n"
            assertEquals(l, LinkText.normalize(dirty), dirty)
        }
    }

    @Test fun `garbage is not mangled`() {
        assertEquals("hello world", LinkText.normalize("  hello world  "))
        assertEquals("", LinkText.normalize("   \n "))
        assertEquals("[Interface]\nPrivateKey = abc=\nAddress = 10.8.1.2/32", LinkText.normalize("[Interface]\nPrivateKey = abc=\nAddress = 10.8.1.2/32"))
        assertEquals("{\"outbounds\": []}", LinkText.normalize("{\"outbounds\": []}"))
        assertEquals("<vless://u@h:443", LinkText.normalize("<vless://u@h:443"))
        assertEquals("vless://u@h:443>", LinkText.normalize("vless://u@h:443>"))
        assertEquals("see https://a.com", LinkText.normalize("see https://a.com"))
        assertEquals("See HTTPS://a.com", LinkText.normalize("See HTTPS://a.com"))
        assertEquals("сервер:порт://", LinkText.normalize("сервер:порт://"))
        assertNull(LinkText.schemeOf("See HTTPS://a.com"))
    }

    // --- аргумент командной строки / LinkHandoff (Main.kt, LiteMain.kt, LinkHandoff.drain) ---

    @Test fun `hydraFromArg accepts quoted and uppercase`() {
        assertEquals(crypt, LinkText.hydraFromArg("\"$crypt\""))          // "%1" в реестре Windows
        assertEquals(crypt, LinkText.hydraFromArg(" $crypt\n"))          // файл LinkHandoff
        assertEquals("hydra://CRYPT1/" + crypt.removePrefix("hydra://crypt1/"),
            LinkText.hydraFromArg("HYDRA://CRYPT1/" + crypt.removePrefix("hydra://crypt1/")))
        assertNull(LinkText.hydraFromArg("vless://u@h:443"))
        assertNull(LinkText.hydraFromArg("--minimized"))
        assertNull(LinkText.hydraFromArg(""))
    }

    @Test fun `isHydra`() {
        assertTrue(LinkText.isHydra("HYDRA://CRYPT1/abc"))
        assertTrue(LinkText.isHydra(" \"hydra://node1/abc\" "))
        assertFalse(LinkText.isHydra("vless://u@h:443"))
        assertFalse(LinkText.isHydra("hydravpn-router://192.168.1.1:8088?token=abc"))
        assertFalse(LinkText.isHydra(""))
    }

    // --- путь ПК целиком: AppController.import ---

    private fun controller(scope: CoroutineScope, file: File) = AppController(scope, Store(file), background = false)

    @Test fun `import accepts quoted, bom-prefixed and uppercase-scheme crypt link`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val file = File.createTempFile("hydra-linktext", ".json").apply { deleteOnExit(); delete() }
        val c = controller(scope, file)
        try {
            // Обёрнутая кавычками (как отдаёт ОС/мессенджер) ссылка с верхним регистром схемы.
            c.import("  \"HYDRA://CRYPT1/" + crypt.removePrefix("hydra://crypt1/") + "\"  ")
            val subs = c.ui.value.data.subscriptions
            assertEquals(1, subs.size)
            assertEquals(cryptUrl, subs.single().url)
            assertEquals("sub.your-provider.example", subs.single().name)   // вектор без имени → хост
        } finally { scope.cancel() }
    }

    @Test fun `uppercase https is subscription`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val file = File.createTempFile("hydra-linktext2", ".json").apply { deleteOnExit(); delete() }
        val c = controller(scope, file)
        try {
            c.import("HTTPS://sub.example.com/sub/abc123token")
            val subs = c.ui.value.data.subscriptions
            assertEquals(1, subs.size)
            assertEquals("https://sub.example.com/sub/abc123token", subs.single().url)
        } finally { scope.cancel() }
    }
}
