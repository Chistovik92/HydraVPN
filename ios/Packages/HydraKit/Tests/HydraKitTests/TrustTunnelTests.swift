import Foundation
import XCTest
@testable import HydraKit

/// TrustTunnel: тот же профиль и TOML [endpoint] + [listener.socks], что на Android/Desktop.
final class TrustTunnelTests: XCTestCase {
    func testHumanLinkAndSingBoxBridge() throws {
        let p = try XCTUnwrap(LinkParser.parseLine(
            "tt://user%40corp:p%40ss%3Aword@[2001:db8::1]:8443?upstream=quic&sni=vpn.example&insecure=1&tls_profile=safari&has_ipv6=0&client_random=ab12&client_random_auth_key=cd34&anti_dpi=yes#Мой%20TrustTunnel"))
        XCTAssertEqual(p.serverProtocol, .trusttunnel)
        XCTAssertEqual(p.serverProtocol?.engine, .socksBridge)
        XCTAssertTrue(p.serverProtocol?.supportedOnIOS == true)
        XCTAssertEqual(p.address, "2001:db8::1")
        XCTAssertEqual(p.port, 8443)
        XCTAssertEqual(p.uuidOrPassword, "user@corp:p@ss:word")
        XCTAssertEqual(p.name, "Мой TrustTunnel")
        XCTAssertEqual(p.transport, "http3")
        XCTAssertEqual(p.security, "insecure")
        XCTAssertEqual(p.sni, "vpn.example")
        XCTAssertEqual(p.extraObject["username"] as? String, "user@corp")
        XCTAssertEqual(p.extraObject["password"] as? String, "p@ss:word")
        XCTAssertEqual(p.extraObject["has_ipv6"] as? Bool, false)
        XCTAssertEqual(p.extraObject["anti_dpi"] as? Bool, true)

        var options = SingBoxConfigBuilder.Options()
        options.socksBridgePort = 10811
        let config = try SingBoxConfigBuilder.build(p, options)
        let proxy = try XCTUnwrap((config["outbounds"] as? [[String: Any]])?.first)
        XCTAssertEqual(proxy["type"] as? String, "socks")
        XCTAssertEqual(proxy["server"] as? String, "127.0.0.1")
        XCTAssertEqual(proxy["server_port"] as? Int, 10811)
        XCTAssertNil(proxy["uuid"])
    }

    func testEndpointTomlLink() throws {
        let link = """
        trusttunnel://[endpoint]
        hostname = "sni.example|remote.example"
        addresses = ["203.0.113.7:443", "[2001:db8::2]:8443"]
        username = "alice"
        password = "secret"
        custom_sni = "override.example"
        upstream_protocol = "http2"
        tls_profile = "firefox"
        skip_verification = false
        has_ipv6 = true
        client_random = "aabb"
        client_random_auth_key = "ccdd"
        anti_dpi = true
        dns_upstreams = ["https://dns.example/dns-query", "tls://dns.example"]
        certificate = "-----BEGIN CERTIFICATE-----\\nabc\\n-----END CERTIFICATE-----"
        name = "Endpoint profile"
        """
        let p = try XCTUnwrap(LinkParser.parseLine(link))
        XCTAssertEqual(p.protocolId, "trusttunnel")
        XCTAssertEqual(p.address, "203.0.113.7")
        XCTAssertEqual(p.port, 443)
        XCTAssertEqual(p.sni, "override.example")
        XCTAssertEqual(p.extraObject["hostname"] as? String, "sni.example|remote.example")
        XCTAssertEqual(p.extraObject["custom_sni"] as? String, "override.example")
        XCTAssertEqual(p.extraObject["dns_upstreams"] as? [String], ["https://dns.example/dns-query", "tls://dns.example"])
        XCTAssertEqual((p.extraObject["certificate"] as? String)?.contains("BEGIN CERTIFICATE"), true)
        XCTAssertEqual(p.extraObject["addresses"] as? [String], ["203.0.113.7:443", "[2001:db8::2]:8443"])
        let config = try XCTUnwrap(TrustTunnelArgs.toConfig(profile: p))
        XCTAssertEqual(config.addresses, ["203.0.113.7:443", "[2001:db8::2]:8443"])
        XCTAssertTrue(TrustTunnelArgs.buildToml(profile: p, socksPort: 10811).contains(
            #"addresses = ["203.0.113.7:443", "[2001:db8::2]:8443"]"#))
        let auto = link.replacingOccurrences(of: #"upstream_protocol = "http2""#,
                                             with: #"upstream_protocol = "auto""#)
        XCTAssertNil(LinkParser.parseLine(auto))
    }

    func testEndpointTomlQuotedCommentsArraysAndSinglePassEscapes() throws {
        let link = #"""
        trusttunnel://[endpoint]
        hostname = "vpn.example" # кавычка " в комментарии не влияет на lexer
        addresses = ["203.0.113.7:443", "[2001:db8::2]:8443"] # multi-address
        username = "user\\n"
        password = "p#ss" # comment
        name = "A \"quote\" and \\ slash"
        dns_upstreams = ["https://dns.example/query?a=1,2", 'tls://dns.example,#1']
        certificate = "-----BEGIN CERTIFICATE-----\nabc\n-----END CERTIFICATE-----"
        """#
        let p = try XCTUnwrap(LinkParser.parseLine(link))
        XCTAssertEqual(p.extraObject["username"] as? String, #"user\n"#)
        XCTAssertEqual(p.extraObject["password"] as? String, "p#ss")
        XCTAssertEqual(p.name, "A \"quote\" and \\ slash")
        XCTAssertEqual(p.extraObject["addresses"] as? [String], ["203.0.113.7:443", "[2001:db8::2]:8443"])
        XCTAssertEqual(p.extraObject["dns_upstreams"] as? [String], [
            "https://dns.example/query?a=1,2", "tls://dns.example,#1",
        ])
        XCTAssertEqual(p.extraObject["certificate"] as? String,
                       "-----BEGIN CERTIFICATE-----\nabc\n-----END CERTIFICATE-----")
        let config = try XCTUnwrap(TrustTunnelArgs.toConfig(profile: p))
        XCTAssertEqual(config.addresses, ["203.0.113.7:443", "[2001:db8::2]:8443"])
    }

    func testEndpointTomlRejectsMalformedQuotedValuesAndArrays() {
        let valid = #"""
        trusttunnel://[endpoint]
        hostname = "vpn.example"
        addresses = ["203.0.113.7:443", "[2001:db8::2]:8443"]
        username = "alice"
        password = "secret"
        """#
        let malformed = [
            #"password = "unterminated"#,
            #"password = 'unterminated"#,
            #"password = "bad\q""#,
            #"password = "bad\u12""#,
            #"password = "secret" trailing"#,
            #"password = "secret" "other""#,
            #"dns_upstreams = ["https://one", "https://two""#,
            #"dns_upstreams = ["https://one" "https://two"]"#,
            #"dns_upstreams = ["https://one", https://two]"#,
            #"dns_upstreams = ["unterminated]"#,
        ]
        for line in malformed {
            XCTAssertNil(LinkParser.parseLine(valid + "\n" + line), line)
        }
    }

    func testOfficialBinaryKnownUri() throws {
        // TrustTunnelClient 232f151e, platform/windows/test/trusttunnel_deeplink_test.cpp KNOWN_URI.
        // Это также покрывает legacy `tt://<base64url>` и DER → PEM.
        let link = "tt://" +
            "AQlsb2NhbGhvc3QFBHRlc3QGBHRlc3QCDjEyNy4wLjAuMTo0NDQzCwRhYWJiAwlsb2NhbGhvc3QIQVMwggFPMIH1oAMCAQICFGi8WMY2yFmt" +
            "W2u_" +
            "18hMQBa0T4VGMAoGCCqGSM49BAMCMBQxEjAQBgNVBAMMCWxvY2FsaG9zdDAeFw0yNjAxMzAwMDAwMDBaFw0yNzAxMzAwMDAwMDBaMBQxEjAQBg" +
            "NVBAMMCWxvY2FsaG9zdDBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABB4ozK9KbqScCCTJ8CvTfW4W0r9OEsn4VcQswd-BbP9z-" +
            "tdyfE5HT4uHLUSZ" +
            "RWUKfZjnRRkHWOwhp9KJhOE-" +
            "LAWjJTAjMCEGA1UdEQQaMBiCCWxvY2FsaG9zdIILKi5sb2NhbGhvc3QwCgYIKoZIzj0EAwIDSQAwRgIhAO6gFBHDsg" +
            "vWjPj39JNchcMF3X2ICgzycBwTyydxqpdiAiEAgybYwECuZopK1g6JX5tK0-5B3Of7n0NuPXRGSU5TtSc"
        let p = try XCTUnwrap(LinkParser.parseLine(link))
        XCTAssertEqual(p.address, "127.0.0.1")
        XCTAssertEqual(p.port, 4443)
        XCTAssertEqual(p.uuidOrPassword, "test:test")
        XCTAssertEqual(p.transport, "http2")
        XCTAssertEqual(p.sni, "localhost")
        XCTAssertEqual(p.extraObject["hostname"] as? String, "localhost")
        XCTAssertEqual(p.extraObject["client_random"] as? String, "aabb")
        let pem = try XCTUnwrap(p.extraObject["certificate"] as? String)
        XCTAssertTrue(pem.hasPrefix("-----BEGIN CERTIFICATE-----\n"))
        XCTAssertTrue(pem.hasSuffix("-----END CERTIFICATE-----\n"))
        XCTAssertEqual(pem.components(separatedBy: "-----BEGIN CERTIFICATE-----").count, 2)
        let config = try XCTUnwrap(TrustTunnelArgs.toConfig(profile: p))
        XCTAssertEqual(config.certificatePem, pem)
    }

    func testOfficialBinaryPreservesAllAddressesInConfig() throws {
        // Кодирование соответствует upstream roundtrip.rs::test_roundtrip_multiple_addresses
        // и test_roundtrip_ipv6_addresses; добавлены version=2, HTTP/3 и display name.
        let link = "tt://?AAECAQ1tdWx0aS52cG4uY29tBQltdWx0aWFkZHIGB3Rlc3QxMjMCCzEuMS4xLjE6NDQzAhJbMjAwMTpkYjg6OjFdOjg0NDMCDDkuOS45Ljk6OTQ0MwkBAgwOTXVsdGkgdXBzdHJlYW0"
        let p = try XCTUnwrap(LinkParser.parseLine(link))
        let expected = ["1.1.1.1:443", "[2001:db8::1]:8443", "9.9.9.9:9443"]
        XCTAssertEqual(p.name, "Multi upstream")
        XCTAssertEqual(p.address, "1.1.1.1")
        XCTAssertEqual(p.port, 443)
        XCTAssertEqual(p.transport, "http3")
        XCTAssertEqual(p.extraObject["addresses"] as? [String], expected)
        let config = try XCTUnwrap(TrustTunnelArgs.toConfig(profile: p))
        XCTAssertEqual(config.addresses, expected)
        XCTAssertEqual(config.upstreamProtocol, .http3)
        XCTAssertTrue(TrustTunnelArgs.buildToml(config: config, socksPort: 10811).contains(
            #"addresses = ["1.1.1.1:443", "[2001:db8::1]:8443", "9.9.9.9:9443"]"#))
    }

    func testOfficialBinaryValidGoldenFixtures() throws {
        // v1.3.1-rc.1: обязательные поля, defaults и обязательный пропуск unknown tag 0x11.
        XCTAssertGreaterThanOrEqual(TrustTunnelDeeplink.maxPayloadBytes, 8 * 1024)
        let valid = [
            // version tag отсутствует и означает v0; length address исправлен: 11, а не 3 из README.
            "tt://?AQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIz",
            "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIz",
            "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzEQMBAgM",
            // upstream decode.rs: tag 0x110 — двухбайтовый varint, а не TLS profile 0x10.
            "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzQRABAA",
            // upstream cert.rs::test_der_to_pem_multiple_certs (два concatenated DER SEQUENCE).
            "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzCAswAwECAzAEBAUGBw",
        ]
        for link in valid {
            let p = try XCTUnwrap(LinkParser.parseLine(link), link)
            XCTAssertEqual(p.extraObject["hostname"] as? String, "vpn.example.com")
            XCTAssertEqual(p.extraObject["addresses"] as? [String], ["1.2.3.4:443"])
            XCTAssertEqual(p.transport, "http2")
            XCTAssertEqual(p.extraObject["has_ipv6"] as? Bool, true)
        }
        let chain = try XCTUnwrap(LinkParser.parseLine(valid[4]).flatMap { $0.extraObject["certificate"] as? String })
        XCTAssertEqual(chain.components(separatedBy: "-----BEGIN CERTIFICATE-----").count, 3)
        XCTAssertEqual(chain.components(separatedBy: "-----END CERTIFICATE-----").count, 3)
    }

    func testOfficialBinaryMaximalConfigAndLastOccurrenceWins() throws {
        let link = "tt://?AAECARZzZWN1cmUudnBuLmV4YW1wbGUuY29tAhAxOTIuMTY4LjEuMTo4NDQzAhFbMjAwMTpkYjg6OjJdOjQ0MwMPY2RuLmV4YW1wbGUub3JnBAEABRB1c2VyQGV4YW1wbGUuY29tBg1wQHNzIXcwcmQjMTIzBwEBCQECCgEBCwlhYWJiL2NjZGQMC01heGltYWwgVlBODUBABzEuMS4xLjEVdGxzOi8vZG5zLmV4YW1wbGUuY29tIWh0dHBzOi8vZG5zLmV4YW1wbGUuY29tL2Rucy1xdWVyeQ8IQUFCQkNDREQQAQI"
        let p = try XCTUnwrap(LinkParser.parseLine(link))
        let addresses = ["192.168.1.1:8443", "[2001:db8::2]:443"]
        let dns = ["1.1.1.1", "tls://dns.example.com", "https://dns.example.com/dns-query"]
        XCTAssertEqual(p.name, "Maximal VPN")
        XCTAssertEqual(p.uuidOrPassword, "user@example.com:p@ss!w0rd#123")
        XCTAssertEqual(p.transport, "http3")
        XCTAssertEqual(p.security, "insecure")
        XCTAssertEqual(p.sni, "cdn.example.org")
        XCTAssertEqual(p.extraObject["addresses"] as? [String], addresses)
        XCTAssertEqual(p.extraObject["dns_upstreams"] as? [String], dns)
        XCTAssertEqual(p.extraObject["has_ipv6"] as? Bool, false)
        XCTAssertEqual(p.extraObject["skip_verification"] as? Bool, true)
        XCTAssertEqual(p.extraObject["anti_dpi"] as? Bool, true)
        XCTAssertEqual(p.extraObject["client_random"] as? String, "aabb/ccdd")
        XCTAssertEqual(p.extraObject["client_random_auth_key"] as? String, "AABBCCDD")
        XCTAssertEqual(p.extraObject["tls_profile"] as? String, "safari")
        let config = try XCTUnwrap(TrustTunnelArgs.toConfig(profile: p))
        XCTAssertEqual(config.addresses, addresses)
        XCTAssertEqual(config.dnsUpstreams, dns)
        XCTAssertEqual(config.clientRandom, "aabb/ccdd")
        XCTAssertEqual(config.tlsProfile, "safari")

        // DEEP_LINK.md: address повторяется и накапливается; у остальных полей побеждает последний tag.
        let duplicate = "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzARBsYXN0LmV4YW1wbGUuY29tBQhsYXN0dXNlcgkBAg"
        let last = try XCTUnwrap(LinkParser.parseLine(duplicate))
        XCTAssertEqual(last.extraObject["hostname"] as? String, "last.example.com")
        XCTAssertEqual(last.extraObject["username"] as? String, "lastuser")
        XCTAssertEqual(last.transport, "http3")
        XCTAssertEqual(last.extraObject["addresses"] as? [String], ["1.2.3.4:443"])
    }

    func testOfficialBinaryInvalidGoldenFixtures() {
        // Соответствуют отрицательным тестам upstream decode.rs, roundtrip.rs и cert.rs.
        let invalid: [(String, String)] = [
            ("unsupported version", "tt://?AAJAYwEDdnBu"),
            ("invalid protocol", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzCQED"),
            ("invalid boolean", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzBAEC"),
            ("invalid TLS profile", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzEAEH"),
            ("withdrawn string TLS profile", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzEAZjaHJvbWU"),
            ("invalid UTF-8", "tt://?AAECAgsxLjIuMy40OjQ0MwUFYWxpY2UGCXNlY3JldDEyMwEB_w"),
            ("missing password", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQ"),
            ("invalid DER", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzCAIxAA"),
            ("invalid client random", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzCwN4eXo"),
            ("invalid auth key", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzDwdub3QtaGV4"),
            ("address without port", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CBzEuMi4zLjQFBWFsaWNlBglzZWNyZXQxMjM"),
            ("zero port", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCTEuMi4zLjQ6MAUFYWxpY2UGCXNlY3JldDEyMw"),
            ("unbracketed IPv6", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CDzIwMDE6ZGI4OjoxOjQ0MwUFYWxpY2UGCXNlY3JldDEyMw"),
            ("empty username", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQAGCXNlY3JldDEyMw"),
            ("HTTP subscription", "tt://?AAECDiNodHRwOi8vdnBuLmV4YW1wbGUuY29tL3N1YnNjcmlwdGlvbg"),
            // Валидный subscription-only v2 декодируется upstream, но не является самодостаточным профилем.
            ("HTTPS subscription-only import", "tt://?AAECDjFodHRwczovL2FsaWNlOnMzY3JldEB2cG4uZXhhbXBsZS5jb20vc3Vic2NyaXB0aW9u"),
            ("truncated varint", "tt://?QA"),
            ("truncated TLV", "tt://?AQoBAgM"),
            ("malformed TLV", "tt://?YWJjZA"),
            // Точный пример из upstream deeplink/README.md: address length=3 обрезает остальной TLV stream.
            ("malformed upstream README example", "tt://?AQ92cG4uZXhhbXBsZS5jb20CAzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIz"),
            ("non-canonical base64url bits", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzEQMBAgN"),
            ("padding is forbidden", "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIz="),
        ]
        for (name, link) in invalid {
            XCTAssertNil(LinkParser.parseLine(link), name)
        }
    }

    func testOfficialBinaryStrictVersionAndCertificateValues() {
        // Upstream decode.rs игнорирует trailing bytes после version varint, а cert.rs
        // превращает пустой DER в "\n". Импорт Hydra fail-closed: оба значения malformed.
        let versionTrailingByte = "tt://?AAICAAEPdnBuLmV4YW1wbGUuY29tAgsxLjIuMy40OjQ0MwUFYWxpY2UGCXNlY3JldDEyMw"
        let emptyDer = "tt://?AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQVhbGljZQYJc2VjcmV0MTIzCAA"
        XCTAssertNil(LinkParser.parseLine(versionTrailingByte))
        XCTAssertNil(LinkParser.parseLine(emptyDer))

        let oversized = String(repeating: "A", count: TrustTunnelDeeplink.maxPayloadBytes * 2)
        XCTAssertNil(TrustTunnelDeeplink.decode(oversized))
    }

    func testUpstreamProtocolIsStrict() throws {
        XCTAssertEqual(TrustTunnelConfig.UpstreamProtocol.parse(nil), .http2)
        XCTAssertEqual(TrustTunnelConfig.UpstreamProtocol.parse(""), .http2)
        XCTAssertEqual(TrustTunnelConfig.UpstreamProtocol.parse("h2"), .http2)
        XCTAssertEqual(TrustTunnelConfig.UpstreamProtocol.parse("http2"), .http2)
        XCTAssertEqual(TrustTunnelConfig.UpstreamProtocol.parse("h3"), .http3)
        XCTAssertEqual(TrustTunnelConfig.UpstreamProtocol.parse("quic"), .http3)
        XCTAssertEqual(TrustTunnelConfig.UpstreamProtocol.parse("http3"), .http3)
        XCTAssertNil(TrustTunnelConfig.UpstreamProtocol.parse("auto"))
        XCTAssertNil(TrustTunnelConfig.UpstreamProtocol.parse("http1"))
        XCTAssertNil(LinkParser.parseLine("tt://alice:secret@vpn.example:443?upstream=auto"))
        XCTAssertNil(LinkParser.parseLine("tt://alice:secret@vpn.example:443?upstream=http1"))

        let invalid = ServerProfile(
            name: "TT", protocolId: "trusttunnel", address: "vpn.example", port: 443,
            uuidOrPassword: "alice:secret", transport: "auto")
        XCTAssertNil(TrustTunnelArgs.toConfig(profile: invalid))
        XCTAssertEqual(TrustTunnelArgs.buildToml(profile: invalid, socksPort: 10811), "")
    }

    func testStrictCredentialsAndAddressValidation() {
        let invalid = [
            "tt://alice:secret@vpn.example",
            "tt://alice:secret@vpn.example:0",
            "tt://alice:secret@vpn.example:65536",
            "tt://alice:secret@vpn.example:http",
            "tt://alice:secret@2001:db8::1:443",
            "tt://alice:secret@[2001:db8::1]",
            "tt://alice:secret@[2001:db8:::1]:443",
            "tt://:secret@vpn.example:443",
            "tt://alice:@vpn.example:443",
            "tt://alice:secret@vpn.example:443?client_random=xyz",
            "tt://alice:secret@vpn.example:443?client_random_auth_key=not-hex",
        ]
        for link in invalid {
            XCTAssertNil(LinkParser.parseLine(link), link)
        }

        let invalidStoredAddress = ServerProfile(
            name: "TT", protocolId: "trusttunnel", address: "vpn.example", port: 443,
            uuidOrPassword: "alice:secret",
            extra: #"{"addresses":["vpn.example:443","vpn.example:0"]}"#)
        XCTAssertNil(TrustTunnelArgs.toConfig(profile: invalidStoredAddress))
        XCTAssertEqual(TrustTunnelArgs.buildToml(profile: invalidStoredAddress, socksPort: 10811), "")

        let invalidStoredCredentials = ServerProfile(
            name: "TT", protocolId: "trusttunnel", address: "vpn.example", port: 443,
            uuidOrPassword: "", extra: #"{"username":"alice","password":""}"#)
        XCTAssertNil(TrustTunnelArgs.toConfig(profile: invalidStoredCredentials))
    }

    func testHumanLinkPreservesPlusAndRejectsMalformedPercentEncoding() throws {
        let p = try XCTUnwrap(LinkParser.parseLine(
            "tt://user%3Aname+suffix:p%2Bss+word@vpn.example:443#Profile+Plus"))
        XCTAssertEqual(p.extraObject["username"] as? String, "user:name+suffix")
        XCTAssertEqual(p.extraObject["password"] as? String, "p+ss+word")
        XCTAssertEqual(p.name, "Profile+Plus")

        for link in [
            "tt://user%ZZ:secret@vpn.example:443",
            "tt://user:secret%@vpn.example:443",
            "tt://user:secret@vpn.example:443?name=bad%ZZ",
        ] {
            XCTAssertNil(LinkParser.parseLine(link), link)
        }
    }

    func testEndpointTomlEnforcesKnownScalarTypes() {
        let valid = """
        tt://[endpoint]
        hostname = "vpn.example"
        addresses = ["127.0.0.1:8443"]
        username = "user"
        password = "secret"
        """
        for field in [
            #"skip_verification = "true""#, "skip_verification = 1",
            "has_ipv6 = 0", #"has_ipv6 = "false""#,
            "anti_dpi = 1", #"anti_dpi = "true""#,
            "tls_profile = 123", "custom_sni = true",
        ] {
            XCTAssertNil(LinkParser.parseLine(valid + "\n" + field), field)
        }
    }

    func testEndpointTomlDropsEmptyAddressAndDnsEntriesLikeUpstream() throws {
        let p = try XCTUnwrap(LinkParser.parseLine(#"""
        tt://[endpoint]
        hostname = "vpn.example"
        addresses = ["", "127.0.0.1:8443", "", "[2001:db8::1]:9443"]
        username = "user"
        password = "secret"
        dns_upstreams = ["", "tls://one.example", ""]
        """#))
        let addresses = ["127.0.0.1:8443", "[2001:db8::1]:9443"]
        XCTAssertEqual(p.extraObject["addresses"] as? [String], addresses)
        XCTAssertEqual(p.extraObject["dns_upstreams"] as? [String], ["tls://one.example"])
        XCTAssertEqual(TrustTunnelArgs.toConfig(profile: p)?.addresses, addresses)
    }

    func testHumanLinkAllowsLiteralAtInQueryAndFragment() throws {
        let fragment = try XCTUnwrap(LinkParser.parseLine(
            "tt://user:secret@vpn.example:443?name=owner@example.com#alice@example.com"))
        XCTAssertEqual(fragment.name, "alice@example.com")
        let query = try XCTUnwrap(LinkParser.parseLine(
            "tt://user:secret@vpn.example:443?name=owner@example.com"))
        XCTAssertEqual(query.name, "owner@example.com")
    }

    func testEndpointTomlRejectsDuplicateKeys() {
        let valid = #"""
        tt://[endpoint]
        hostname = "vpn.example"
        addresses = ["127.0.0.1:8443"]
        username = "user"
        password = "secret"
        """#
        for duplicate in [#"password = "other""#, #"addresses = ["127.0.0.1:9443"]"#] {
            XCTAssertNil(LinkParser.parseLine(valid + "\n" + duplicate), duplicate)
        }
    }

    func testGeneratedTomlEscapesEveryForbiddenControlCharacter() throws {
        let password = "one\u{08}two\u{0C}three\u{01}four\u{7F}"
        let link = #"""
        tt://[endpoint]
        hostname = "vpn.example"
        addresses = ["127.0.0.1:8443"]
        username = "user"
        password = "one\btwo\fthree\u0001four\u007f"
        """#
        let p = try XCTUnwrap(LinkParser.parseLine(link))
        let generated = TrustTunnelArgs.buildToml(profile: p, socksPort: 10811)
        let restored = try XCTUnwrap(LinkParser.parseLine("tt://" + generated))
        XCTAssertEqual(restored.extraObject["password"] as? String, password)
    }

    func testTomlUsesAutoSetupSocksWithoutClientTun() throws {
        var p = try XCTUnwrap(LinkParser.parseLine(
            "tt://alice:p%40ss@vpn.example:443?hostname=sni.example%7Cremote.example&custom_sni=front.example&upstream_protocol=http3#TT"))
        p.fingerprint = "chrome"
        let toml = TrustTunnelArgs.buildToml(profile: p, socksPort: 10811)
        XCTAssertTrue(toml.contains("vpn_mode = \"general\""))
        XCTAssertTrue(toml.contains("killswitch_enabled = true"))
        XCTAssertTrue(toml.contains("[endpoint]"))
        XCTAssertTrue(toml.contains("hostname = \"remote.example\""))
        XCTAssertTrue(toml.contains("custom_sni = \"sni.example\""), "sni|remote_id имеет приоритет над custom_sni")
        XCTAssertTrue(toml.contains("addresses = [\"vpn.example:443\"]"))
        XCTAssertTrue(toml.contains("username = \"alice\""))
        XCTAssertTrue(toml.contains("password = \"p@ss\""))
        XCTAssertTrue(toml.contains("upstream_protocol = \"http3\""))
        XCTAssertTrue(toml.contains("[listener.socks]"))
        XCTAssertTrue(toml.contains("address = \"127.0.0.1:10811\""))
        XCTAssertFalse(toml.contains("[listener.tun]"))
    }

    func testTomlEscapesSecretsAndEmbedsMultilineCertificate() throws {
        let p = ServerProfile(
            name: "TT", protocolId: "trusttunnel", address: "2001:db8::3", port: 443,
            uuidOrPassword: "fallback", sni: "vpn.example", transport: "tcp", security: "tls",
            extra: #"{"username":"a\\b\"c","password":"line1\nline2\t\\","certificate":"-----BEGIN CERTIFICATE-----\nabc\n-----END CERTIFICATE-----\n","dns_upstreams":["1.1.1.1"]}"#)
        let toml = TrustTunnelArgs.buildToml(profile: p, socksPort: 10811)
        XCTAssertTrue(toml.contains("addresses = [\"[2001:db8::3]:443\"]"))
        XCTAssertTrue(toml.contains(#"username = "a\\b\"c""#))
        XCTAssertTrue(toml.contains(#"password = "line1\nline2\t\\""#))
        XCTAssertTrue(toml.contains(#"certificate = "-----BEGIN CERTIFICATE-----\nabc\n-----END CERTIFICATE-----\n""#))
        XCTAssertFalse(toml.contains(#"C:\cert\ca.pem"#))
        XCTAssertEqual(toml.components(separatedBy: .newlines).filter { $0.hasPrefix("certificate = ") }.count, 1)
    }

    func testManualProfile() throws {
        XCTAssertTrue(ManualLink.supported.contains("trusttunnel"))
        let link = try XCTUnwrap(ManualLink.build("trusttunnel", name: "Manual TT", values: [
            "address": "vpn.example", "port": "443", "username": "alice", "password": "secret",
            "sni": "vpn.example", "upstream": "http2",
        ]))
        let p = try XCTUnwrap(LinkParser.parseLine(link))
        XCTAssertEqual(p.protocolId, "trusttunnel")
        XCTAssertEqual(p.extraObject["username"] as? String, "alice")
        XCTAssertEqual(p.extraObject["password"] as? String, "secret")
    }

    func testLifecycleRequiresConnectedStateAndListener() {
        var lifecycle = TrustTunnelLifecycle()
        lifecycle.begin()
        XCTAssertEqual(lifecycle.updateNativeState(rawValue: 2), .none)
        XCTAssertFalse(lifecycle.isRunning)
        XCTAssertEqual(lifecycle.markListenerReady(), .becameReady)
        XCTAssertTrue(lifecycle.isRunning)
        XCTAssertEqual(lifecycle.updateNativeState(rawValue: 0), .unexpectedDisconnect)
        XCTAssertFalse(lifecycle.isRunning)
    }

    func testLifecycleFailsStartAndStopsIdempotently() {
        var earlyListener = TrustTunnelLifecycle()
        earlyListener.begin()
        XCTAssertEqual(earlyListener.markListenerReady(), .none)
        XCTAssertFalse(earlyListener.isRunning)
        XCTAssertEqual(earlyListener.updateNativeState(rawValue: 2), .becameReady)
        XCTAssertTrue(earlyListener.isRunning)

        var failed = TrustTunnelLifecycle()
        failed.begin()
        XCTAssertEqual(failed.updateNativeState(rawValue: 0), .startDisconnected)
        XCTAssertFalse(failed.isRunning)
        XCTAssertFalse(failed.stop())
        XCTAssertEqual(failed.updateNativeState(rawValue: 99), .none, "поздние callback после failure игнорируются")

        var invalid = TrustTunnelLifecycle()
        invalid.begin()
        XCTAssertEqual(invalid.updateNativeState(rawValue: 99), .invalidState)

        var running = TrustTunnelLifecycle()
        running.begin()
        _ = running.updateNativeState(rawValue: 2)
        _ = running.markListenerReady()
        XCTAssertTrue(running.stop())
        XCTAssertFalse(running.stop())
        XCTAssertEqual(running.updateNativeState(rawValue: 0), .none, "disconnect от собственного stop не является ошибкой")
    }
}
