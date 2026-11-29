package ru.gidravpn.hydra

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HTTP-подписки пользователя поддерживаются через единый явный Network Security Config. */
class NetworkSecurityPolicyTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val config = File("src/main/res/xml/network_security_config.xml").readText()

    @Test fun cleartextPolicyIsDeclaredOnlyInNetworkSecurityConfig() {
        assertTrue(
            "Release must reference the network security config",
            manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""),
        )
        assertFalse(
            "Remove the redundant application-wide usesCleartextTraffic override",
            Regex("android:usesCleartextTraffic\\s*=").containsMatchIn(manifest),
        )
        // Домены пользовательских HTTP-подписок и панелей заранее неизвестны: статический
        // allowlist здесь невозможен. Не отключаем поддерживаемую функцию молча.
        assertTrue(
            "User-provided HTTP subscriptions must remain supported",
            config.contains("<base-config cleartextTrafficPermitted=\"true\" />"),
        )
    }
}
