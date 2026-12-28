import XCTest
@testable import HydraKit

/// Единая нормализация ссылок (0.8.7, `LinkText`) — те же векторы, что `LinkTextTest.kt` на Android и ПК:
/// ссылка из чата/QR открывается одинаково на всех платформах. Векторы синтетические.
/// AES-GCM — CryptoKit: на Linux/Windows кодек crypt1 — заглушка, проверка импорта там пропускается.
final class LinkTextTests: XCTestCase {
    private let crypt = "hydra://crypt1/AAECAwQFBgcICQoLXvSqhkQ4OMak3NAMxV8zhGccCiBpeMMej6bm734-2dL6t_puyw3yDDPthpSuGbapvQxloCKNuVVCRzsYqwQilUhjIaP5yna2IFTQ0HI"
    private var cryptBody: String { String(crypt.dropFirst("hydra://crypt1/".count)) }

    func testTrimsStripsBomAndWrapping() {
        XCTAssertEqual(LinkText.normalize("  vless://u@h:443 \n"), "vless://u@h:443")
        XCTAssertEqual(LinkText.normalize("\u{FEFF}vless://u@h:443"), "vless://u@h:443")
        XCTAssertEqual(LinkText.normalize(" \u{FEFF} vless://u@h:443\r\n"), "vless://u@h:443")
        for w in ["<\(crypt)>", "«\(crypt)»", "\"\(crypt)\"", "'\(crypt)'", "  <\(crypt)>  ", "\"<\(crypt)>\"", "« \"\(crypt)\" »"] {
            XCTAssertEqual(LinkText.normalize(w), crypt, w)
        }
    }

    func testLowercasesSchemeOnly() {
        XCTAssertEqual(LinkText.normalize("HYDRA://CRYPT1/" + cryptBody), "hydra://CRYPT1/" + cryptBody)
        XCTAssertEqual(LinkText.normalize("VLESS://Uuid@Host.Example:443#Name"), "vless://Uuid@Host.Example:443#Name")
        XCTAssertEqual(LinkText.normalize("HTTPS://Sub.Example.com/AbC"), "https://Sub.Example.com/AbC")
    }

    func testPayloadCaseIsNotTouched() {
        let upper = crypt.uppercased()
        XCTAssertEqual(LinkText.normalize(upper), "hydra" + upper.dropFirst("HYDRA".count))
        XCTAssertTrue(LinkText.isHydra(upper))
        #if canImport(CryptoKit)
        XCTAssertNil(HydraCryptLink.decode(upper))
        #endif
    }

    func testSupportedSchemesAreUntouchedBeyondSchemeCase() {
        let links = [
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
        ]
        for l in links { XCTAssertEqual(LinkText.normalize(l), l) }
        for l in links {
            let upperScheme = l.components(separatedBy: "://")[0].uppercased() + "://" + l.components(separatedBy: "://").dropFirst().joined(separator: "://")
            let dirty = "  \u{FEFF}<\(upperScheme)>  \n"
            XCTAssertEqual(LinkText.normalize(dirty), l, dirty)
        }
    }

    func testGarbageIsNotMangled() {
        XCTAssertEqual(LinkText.normalize("  hello world  "), "hello world")
        XCTAssertEqual(LinkText.normalize("   \n "), "")
        XCTAssertEqual(LinkText.normalize("[Interface]\nPrivateKey = abc=\nAddress = 10.8.1.2/32"), "[Interface]\nPrivateKey = abc=\nAddress = 10.8.1.2/32")
        XCTAssertEqual(LinkText.normalize("{\"outbounds\": []}"), "{\"outbounds\": []}")
        XCTAssertEqual(LinkText.normalize("<vless://u@h:443"), "<vless://u@h:443")
        XCTAssertEqual(LinkText.normalize("vless://u@h:443>"), "vless://u@h:443>")
        XCTAssertEqual(LinkText.normalize("see https://a.com"), "see https://a.com")
        XCTAssertEqual(LinkText.normalize("See HTTPS://a.com"), "See HTTPS://a.com")
        XCTAssertEqual(LinkText.normalize("сервер:порт://"), "сервер:порт://")
        XCTAssertNil(LinkText.schemeOf("See HTTPS://a.com"))
    }

    func testHydraFromExternalSource() {
        XCTAssertEqual(LinkText.hydra(from: "\"\(crypt)\""), crypt)
        XCTAssertEqual(LinkText.hydra(from: " \(crypt)\n"), crypt)
        XCTAssertEqual(LinkText.hydra(from: "HYDRA://CRYPT1/" + cryptBody), "hydra://CRYPT1/" + cryptBody)
        XCTAssertNil(LinkText.hydra(from: "vless://u@h:443"))
        XCTAssertNil(LinkText.hydra(from: ""))
    }

    func testIsHydra() {
        XCTAssertTrue(LinkText.isHydra("HYDRA://CRYPT1/abc"))
        XCTAssertTrue(LinkText.isHydra(" \"hydra://node1/abc\" "))
        XCTAssertFalse(LinkText.isHydra("vless://u@h:443"))
        XCTAssertFalse(LinkText.isHydra("hydravpn-router://192.168.1.1:8088?token=abc"))
        XCTAssertFalse(LinkText.isHydra(""))
    }

    // MARK: - через общий вход (ImportDetector.classify)

    func testUppercaseHttpsIsSubscription() {
        // До 0.8.7 проверка была регистрозависимой: `HTTPS://` уходил в `.unknown`.
        XCTAssertEqual(ImportDetector.classify("HTTPS://sub.example.com/sub/abc123token"),
                       .subscriptionURL(url: "https://sub.example.com/sub/abc123token", nameHint: "sub.example.com"))
    }

    func testWrappedCryptLinkImportsSameAsClean() throws {
        #if canImport(CryptoKit)
        let expected = ImportDetector.classify(crypt)
        XCTAssertEqual(expected, .subscriptionURL(url: "https://sub.your-provider.example/abc123token", nameHint: "sub.your-provider.example"))
        for it in ["  \(crypt)  \n", "<\(crypt)>", "\"\(crypt)\"", "\u{FEFF}\(crypt)", "HYDRA://CRYPT1/" + cryptBody] {
            XCTAssertEqual(ImportDetector.classify(it), expected, it)
        }
        #else
        throw XCTSkip("AES-GCM (CryptoKit) на этой платформе нет — кодек crypt1 — заглушка")
        #endif
    }
}
