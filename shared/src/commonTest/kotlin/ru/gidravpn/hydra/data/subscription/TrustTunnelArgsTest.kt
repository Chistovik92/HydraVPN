package ru.gidravpn.hydra.data.subscription

import ru.gidravpn.hydra.data.model.TrustTunnelConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrustTunnelArgsTest {
    @Test
    fun certificateIsInlinePemContentWithEscapedNewlines() {
        val pem = "-----BEGIN CERTIFICATE-----\nabc\\def\"ghi\r\n-----END CERTIFICATE-----\n"
        val config = TrustTunnelConfig(
            hostname = "vpn.example",
            addresses = listOf("127.0.0.1:18443"),
            username = "hydra",
            password = "secret",
            certificatePem = pem,
        )

        val toml = TrustTunnelArgs.buildToml(config, 10811)

        assertTrue(toml.contains("certificate = \"-----BEGIN CERTIFICATE-----\\nabc\\\\def\\\"ghi\\r\\n-----END CERTIFICATE-----\\n\""))
        assertEquals(1, toml.lineSequence().count { it.startsWith("certificate = ") })
        assertFalse(toml.contains("certificatePath"))
        assertTrue(toml.contains("killswitch_enabled = true"))
        assertTrue(toml.contains("[listener.socks]\naddress = \"127.0.0.1:10811\""))
        assertFalse(toml.contains("[listener.tun]"))
    }
}
