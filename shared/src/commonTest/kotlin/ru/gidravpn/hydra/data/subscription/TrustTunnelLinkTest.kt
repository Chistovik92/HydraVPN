package ru.gidravpn.hydra.data.subscription

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.TrustTunnelConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TrustTunnelLinkTest {
    @Test
    fun endpointTomlKeepsQuotedHashesAndDecodesEscapesOnce() {
        val profile = assertNotNull(TrustTunnelLink.parse(
            """tt://[endpoint]
hostname = "vpn.example"
addresses = ["127.0.0.1:8443"]
username = "user#1"
password = "p#ss\\n\"q\\" # real comment
upstream_protocol = "http2"
""",
        ))

        val extra = JSONObject(profile.extra)
        assertEquals("user#1", extra.getString("username"))
        assertEquals("p#ss\\n\"q\\", extra.getString("password"))
        assertEquals("user#1:p#ss\\n\"q\\", profile.uuidOrPassword)
    }

    @Test
    fun endpointTomlSplitsQuotedArraysOnlyOutsideStrings() {
        val profile = assertNotNull(TrustTunnelLink.parse(
            """tt://[endpoint]
hostname = "vpn.example"
addresses = ["127.0.0.1:8443", "[2001:db8::1]:9443"]
username = "user"
password = "secret"
dns_upstreams = ["tls://one.example", "udp://two,three.example"] # comment
upstream_protocol = "http3"
""",
        ))

        assertEquals("127.0.0.1", profile.address)
        assertEquals(8443, profile.port)
        val extra = JSONObject(profile.extra)
        val addresses = extra.getJSONArray("addresses")
        assertEquals(listOf("127.0.0.1:8443", "[2001:db8::1]:9443"), (0 until addresses.length()).map(addresses::getString))
        val dns = extra.getJSONArray("dns_upstreams")
        assertEquals(listOf("tls://one.example", "udp://two,three.example"), (0 until dns.length()).map(dns::getString))

        val config = TrustTunnelArgs.toConfig(profile)
        assertEquals(listOf("127.0.0.1:8443", "[2001:db8::1]:9443"), config.addresses)
        assertEquals(TrustTunnelConfig.UpstreamProtocol.HTTP3, config.upstreamProtocol)
    }

    @Test
    fun malformedTomlStringsAndArraysAreRejected() {
        val malformed = listOf(
            """password = "unterminated""",
            """password = "bad\qescape""",
            """password = "secret" trailing""",
            """addresses = ["127.0.0.1:8443", "broken]""",
            """addresses = ["127.0.0.1:8443" "10.0.0.1:8443"]""",
        )
        for (value in malformed) {
            val link = buildString {
                appendLine("tt://[endpoint]")
                appendLine("hostname = \"vpn.example\"")
                if (!value.startsWith("addresses")) appendLine("addresses = [\"127.0.0.1:8443\"]")
                appendLine("username = \"user\"")
                if (!value.startsWith("password")) appendLine("password = \"secret\"")
                appendLine(value)
                appendLine("upstream_protocol = \"http2\"")
            }
            assertNull(TrustTunnelLink.parse(link), "must reject: $value")
        }
    }

    @Test
    fun unknownUpstreamIsNotSilentlyChangedToHttp2() {
        for (upstream in listOf("auto", "http1")) {
            assertNull(TrustTunnelLink.parse(
                """tt://[endpoint]
hostname = "vpn.example"
addresses = ["127.0.0.1:8443"]
username = "user"
password = "secret"
upstream_protocol = "$upstream"
""",
            ))
            assertNull(TrustTunnelLink.parse("tt://user:secret@vpn.example:443?upstream=$upstream"))
        }
    }

    @Test
    fun uriCredentialsAreSplitBeforeStrictPercentDecoding() {
        val profile = assertNotNull(TrustTunnelLink.parse(
            "tt://user%3Aname+suffix:p%2Bss+word@vpn.example:443",
        ))
        val extra = JSONObject(profile.extra)
        assertEquals("user:name+suffix", extra.getString("username"))
        assertEquals("p+ss+word", extra.getString("password"))

        for (link in listOf(
            "tt://user%ZZ:secret@vpn.example:443",
            "tt://user:secret%@vpn.example:443",
            "tt://user:secret@vpn.example:443?name=bad%ZZ",
        )) {
            assertNull(TrustTunnelLink.parse(link), "must reject malformed percent encoding: $link")
        }
    }

    @Test
    fun officialBinaryFormsNeverFallThroughToHumanReadableUri() {
        val legacy = "tt://AQlsb2NhbGhvc3QFBHRlc3QGBHRlc3QCDjEyNy4wLjAuMTo0NDQz"
        assertNull(TrustTunnelLink.parse(legacy))
        assertNull(TrustTunnelLink.parse("tt://?${legacy.substringAfter("://")}"))
        assertNull(TrustTunnelLink.parse("tt://?not*base64"))
        assertNull(TrustTunnelLink.parse("tt://?"))
    }

    @Test
    fun endpointTomlRequiresEveryAddressToHaveAValidExplicitPort() {
        val malformed = listOf(
            null,
            "[]",
            "[\"\"]",
            "[\"vpn.example\"]",
            "[\"vpn.example:\"]",
            "[\":443\"]",
            "[\"vpn.example:0\"]",
            "[\"vpn.example:65536\"]",
            "[\"vpn.example:bad\"]",
            "[\"[2001:db8::1]\"]",
            "[\"[2001:db8::1]:443junk\"]",
            "[\"2001:db8::1:443\"]",
            "[\"[2001:db8:::1]:443\"]",
            "[\"[localhost]:443\"]",
            "[\" vpn.example:443\"]",
        )
        for (addresses in malformed) {
            val addressLine = addresses?.let { "addresses = $it\n" }.orEmpty()
            assertNull(TrustTunnelLink.parse(
                "tt://[endpoint]\nhostname = \"vpn.example\"\n${addressLine}username = \"user\"\npassword = \"secret\"\n",
            ), "must reject addresses: $addresses")
        }
    }

    @Test
    fun humanReadableUriRequiresAValidExplicitPort() {
        for (hostPort in listOf(
            "", "vpn.example", "vpn.example:", ":443", "vpn.example:0", "vpn.example:65536",
            "vpn.example:bad", "[2001:db8::1]", "[2001:db8::1]:443junk", "2001:db8::1:443",
            "[2001:db8:::1]:443", "[localhost]:443",
        )) {
            assertNull(TrustTunnelLink.parse("tt://user:secret@$hostPort"), "must reject address: $hostPort")
        }
    }

    @Test
    fun endpointTomlEnforcesKnownScalarTypes() {
        for (field in listOf(
            "skip_verification = \"true\"",
            "skip_verification = 1",
            "has_ipv6 = 0",
            "has_ipv6 = \"false\"",
            "anti_dpi = 1",
            "anti_dpi = \"true\"",
            "tls_profile = 123",
            "custom_sni = true",
        )) {
            assertNull(TrustTunnelLink.parse(
                "tt://[endpoint]\nhostname = \"vpn.example\"\naddresses = [\"127.0.0.1:8443\"]\n" +
                    "username = \"user\"\npassword = \"secret\"\n$field\n",
            ), "must reject wrong TOML type: $field")
        }
    }

    @Test
    fun ipv4MappedIpv6LiteralIsAcceptedWithoutNormalization() {
        for (link in listOf(
            "tt://user:secret@[::ffff:192.0.2.128]:443",
            """tt://[endpoint]
hostname = "vpn.example"
addresses = ["[::ffff:192.0.2.128]:443"]
username = "user"
password = "secret"
""",
        )) {
            val profile = assertNotNull(TrustTunnelLink.parse(link), link)
            assertEquals("::ffff:192.0.2.128", profile.address)
            assertEquals(443, profile.port)
        }
    }

    @Test
    fun endpointTomlDropsEmptyAddressAndDnsEntriesLikeUpstream() {
        val profile = assertNotNull(TrustTunnelLink.parse(
            """tt://[endpoint]
hostname = "vpn.example"
addresses = ["", "127.0.0.1:8443", "", "[2001:db8::1]:9443"]
username = "user"
password = "secret"
dns_upstreams = ["", "tls://one.example", ""]
""",
        ))

        val extra = JSONObject(profile.extra)
        val addresses = extra.getJSONArray("addresses")
        assertEquals(listOf("127.0.0.1:8443", "[2001:db8::1]:9443"), (0 until addresses.length()).map(addresses::getString))
        val dns = extra.getJSONArray("dns_upstreams")
        assertEquals(listOf("tls://one.example"), (0 until dns.length()).map(dns::getString))
        assertEquals(listOf("127.0.0.1:8443", "[2001:db8::1]:9443"), TrustTunnelArgs.toConfig(profile).addresses)
    }

    @Test
    fun uriAllowsLiteralAtInQueryAndFragment() {
        val fragment = assertNotNull(TrustTunnelLink.parse(
            "tt://user:secret@vpn.example:443?name=owner@example.com#alice@example.com",
        ))
        assertEquals("alice@example.com", fragment.name)
        val query = assertNotNull(TrustTunnelLink.parse(
            "tt://user:secret@vpn.example:443?name=owner@example.com",
        ))
        assertEquals("owner@example.com", query.name)
    }

    @Test
    fun generatedTomlEscapesEveryForbiddenControlCharacter() {
        val password = "one\btwo\u000cthree\u0001four\u007f"
        val profile = assertNotNull(TrustTunnelLink.parse(
            """tt://[endpoint]
hostname = "vpn.example"
addresses = ["127.0.0.1:8443"]
username = "user"
password = "one\btwo\fthree\u0001four\u007f"
""",
        ))

        val generated = TrustTunnelArgs.buildToml(profile, 10811)
        val restored = assertNotNull(TrustTunnelLink.parse("tt://$generated"))
        assertEquals(password, JSONObject(restored.extra).getString("password"))
    }
}
