package ru.gidravpn.hydra.data.subscription

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Единая нормализация ссылок (0.8.7, `LinkText`) — одни и те же векторы для Android, ПК (`LinkTextTest` в :desktop)
 * и iOS (`LinkTextTests.swift` в HydraKit): ссылка, скопированная из чата или отсканированная камерой,
 * открывается одинаково на всех платформах. Векторы — только синтетические.
 */
class LinkTextTest {

    // --- служебные ---

    @Test fun trimsAndStripsBom() {
        assertEquals("vless://u@h:443", LinkText.normalize("  vless://u@h:443 \n"))
        assertEquals("vless://u@h:443", LinkText.normalize("\uFEFFvless://u@h:443"))
        assertEquals("vless://u@h:443", LinkText.normalize(" \uFEFF vless://u@h:443\r\n"))
    }

    @Test fun stripsWrappingQuotesAndBrackets() {
        val l = "hydra://crypt1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI"
        for (w in listOf("<$l>", "«$l»", "\"$l\"", "'$l'", "  <$l>  ", "\"<$l>\"", "« \"$l\" »")) {
            assertEquals(w, l, LinkText.normalize(w))
        }
    }

    @Test fun lowercasesSchemeOnly() {
        // Схема — без учёта регистра; остальное (хост CRYPT1, base64url, токен, имя хоста) — как было.
        // Ключевое: префикс crypt1 HydraCryptLink.decode сравнивает без учёта регистра, поэтому такая ссылка импортируется.
        assertEquals("hydra://CRYPT1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI",
            LinkText.normalize("HYDRA://CRYPT1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI"))
        assertEquals("vless://Uuid@Host.Example:443#Name", LinkText.normalize("VLESS://Uuid@Host.Example:443#Name"))
        assertEquals("https://Sub.Example.com/AbC", LinkText.normalize("HTTPS://Sub.Example.com/AbC"))
    }

    // --- все поддерживаемые схемы: нормализация не ломает ни одну ---

    @Test fun supportedSchemesAreUntouchedBeyondSchemeCase() {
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
            "hydra://crypt1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI",
            "sing-box://import-remote-profile?url=https%3A%2F%2Fsub.example.com%2Fa",
            "clash://install-config?url=https%3A%2F%2Fsub.example.com%2Fa",
            "hiddify://import/https://sub.example.com/a",
            "v2rayng://install-sub?url=https%3A%2F%2Fsub.example.com%2Fa",
            "olcbox://add?url=https%3A%2F%2Fsub.example.com%2Fa",
            "https://sub.example.com/sub/abc123token",
            "http://sub.example.com/sub/abc123token",
            "hydravpn-router://192.168.1.1:8088?token=abcdef0123456789&tls=1",
        )
        // Схема в нижнем регистре, остальное побайтово как было.
        links.forEach { assertEquals(it, LinkText.normalize(it)) }
        // Тот же список с «грязными» краями и верхним регистром схемы — нормализуется к исходному.
        links.forEach { l ->
            val upperScheme = l.substringBefore("://").uppercase() + "://" + l.substringAfter("://")
            val dirty = "  \uFEFF<$upperScheme>  \n"
            assertEquals(dirty, l, LinkText.normalize(dirty))
        }
    }

    @Test fun garbageIsNotMangled() {
        // Не-ссылки проходят как есть (только trim): классификатор сам решит, что это мусор.
        assertEquals("hello world", LinkText.normalize("  hello world  "))
        assertEquals("", LinkText.normalize("   \n "))
        assertEquals("[Interface]\nPrivateKey = abc=\nAddress = 10.8.1.2/32", LinkText.normalize("[Interface]\nPrivateKey = abc=\nAddress = 10.8.1.2/32"))
        assertEquals("{\"outbounds\": []}", LinkText.normalize("{\"outbounds\": []}"))
        // `<` без пары — не обёртка, не срезается.
        assertEquals("<vless://u@h:443", LinkText.normalize("<vless://u@h:443"))
        assertEquals("vless://u@h:443>", LinkText.normalize("vless://u@h:443>"))
        // `://` в середине текста (не ссылка) — не трогаем: перед ним не схема (пробел), текст остаётся как был.
        assertEquals("see https://a.com", LinkText.normalize("see https://a.com"))
        assertEquals("See HTTPS://a.com", LinkText.normalize("See HTTPS://a.com"))
        assertEquals("сервер:порт://", LinkText.normalize("сервер:порт://"))
        assertNull(LinkText.schemeOf("See HTTPS://a.com"))
    }

    // --- классификация через общий вход (ImportDetector) ---

    @Test fun uppercaseHttpsIsNowSubscription() {
        // До 0.8.7 проверка была регистрозависимой: `HTTPS://` уходил в «не распознано».
        val r = ImportDetector.classify("HTTPS://sub.example.com/sub/abc123token") as ImportDetector.Result.SubscriptionUrl
        assertEquals("https://sub.example.com/sub/abc123token", r.url)
        assertEquals("sub.example.com", r.nameHint)
    }

    @Test fun wrappedAndUppercaseCryptLinkImportsWithSameResult() {
        val l = "hydra://crypt1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI"
        val expected = ImportDetector.classify(l)
        // Регистр меняется ТОЛЬКО у префикса: base64url-полезная нагрузка регистрозависима (см. payloadCaseIsNotTouched).
        listOf("  $l  \n", "<$l>", "\"$l\"", "\uFEFF$l", "HYDRA://CRYPT1/" + l.removePrefix("hydra://crypt1/"), "Hydra://Crypt1/" + l.removePrefix("hydra://crypt1/")).forEach {
            assertEquals(it, expected, ImportDetector.classify(it))
        }
        // Вектор — подписка без имени (HydraCryptLinkTest: encodeDeterministic(url, null, iv)): имя — хост.
        val r = expected as ImportDetector.Result.SubscriptionUrl
        assertEquals("https://sub.your-provider.example/abc123token", r.url)
        assertEquals("sub.your-provider.example", r.nameHint)
    }

    @Test fun payloadCaseIsNotTouched() {
        // Полезная нагрузка crypt1 — регистрозависимый base64url: нормализация её НЕ трогает (схема — да),
        // поэтому «испорченный регистром» вектор остаётся испорченным (честная ошибка HYDRA_LINK), а не «чинится» молча.
        val l = "hydra://crypt1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI"
        val upper = l.uppercase()
        assertEquals("hydra" + upper.removePrefix("HYDRA"), LinkText.normalize(upper))
        assertEquals(ImportDetector.Result.Unsupported(ImportDetector.Reason.HYDRA_LINK), ImportDetector.classify(upper))
    }

    // --- hydraFromArg: аргумент командной строки ПК (Main.kt / LinkHandoff) ---

    @Test fun hydraFromArgAcceptsQuotedAndUppercase() {
        val l = "hydra://crypt1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI"
        assertEquals(l, LinkText.hydraFromArg("\"$l\""))          // "%1" в реестре Windows
        assertEquals(l, LinkText.hydraFromArg(" $l\n"))          // файл LinkHandoff
        // Регистр схемы снимается, хост CRYPT1 — нет (префикс в decode сравнивается без учёта регистра).
        assertEquals("hydra://CRYPT1/" + l.removePrefix("hydra://crypt1/"), LinkText.hydraFromArg("HYDRA://CRYPT1/" + l.removePrefix("hydra://crypt1/")))
        assertNull(LinkText.hydraFromArg("vless://u@h:443"))
        assertNull(LinkText.hydraFromArg("--minimized"))
        assertNull(LinkText.hydraFromArg(""))
    }

    @Test fun isHydra() {
        assertTrue(LinkText.isHydra("HYDRA://CRYPT1/abc"))
        assertTrue(LinkText.isHydra(" \"hydra://node1/abc\" "))
        assertFalse(LinkText.isHydra("vless://u@h:443"))
        assertFalse(LinkText.isHydra("hydravpn-router://192.168.1.1:8088?token=abc"))
        assertFalse(LinkText.isHydra(""))
    }
}
