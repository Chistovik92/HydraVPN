package ru.gidravpn.hydra.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.Subscription

class BackupCodecTest {

    private val sample = Backup(
        appVersion = "0.6.13",
        createdAt = 1_789_000_000_000,
        prefs = mapOf(
            "vpn_settings" to mapOf("kill_switch" to true, "last_server_id" to 7L),
            "routing_settings" to mapOf("dns_custom_address" to "https://dns.example/dns-query/tok", "geo_countries" to "by,ru"),
            "theme_settings" to mapOf("x_int" to 3, "x_float" to 1.5f, "x_set" to setOf("a", "b")),
        ),
        servers = listOf(
            ServerProfile(
                id = 7, name = "Мой VLESS", protocolId = "vless", address = "203.0.113.10", port = 443,
                uuidOrPassword = "test-only-server-credential-7f3a9c", security = "reality", extra = """{"reality_pbk":"k"}""", subscriptionId = 2,
            ),
            ServerProfile(id = 9, name = "SS", protocolId = "ss", address = "198.51.100.1", port = 8388),
        ),
        subscriptions = listOf(Subscription(id = 2, name = "Панель", url = "https://panel.example/sub/abc", botPanel = "https://radar.example/p/abc")),
    )

    @Test fun roundTripKeepsEverythingIncludingTypes() {
        val back = BackupCodec.decode(BackupCodec.encode(sample, TEST_PASSWORD), TEST_PASSWORD)
        assertEquals(sample, back)
        // Типы важны: DataStore различает Long и Int, Float и Double.
        assertTrue(back.prefs["vpn_settings"]!!["last_server_id"] is Long)
        assertTrue(back.prefs["theme_settings"]!!["x_int"] is Int)
        assertTrue(back.prefs["theme_settings"]!!["x_float"] is Float)
        assertNull(back.servers[1].subscriptionId)
    }

    @Test fun exportDoesNotExposeSecretsAndRequiresTheRightPassword() {
        val encoded = BackupCodec.encode(sample, TEST_PASSWORD)

        assertFalse("Backup exposes a server credential", encoded.contains(sample.servers[0].uuidOrPassword))
        assertFalse("Backup exposes a subscription token", encoded.contains(sample.subscriptions[0].url))
        assertTrue("Encrypted backup format marker is missing", encoded.contains("AES/GCM/NoPadding"))
        assertEquals(sample, BackupCodec.decode(encoded, TEST_PASSWORD))
        assertMessage("Неверный пароль") { BackupCodec.decode(encoded, "wrong-test-password") }
    }

    @Test fun legacyPlaintextBackupStillImportsWithoutPassword() {
        val legacy = """{"format":"hydra-backup","version":1,"appVersion":"0.8.4","createdAt":1,"servers":[
            {"id":1,"name":"n","protocolId":"vless","address":"a","port":1,"uuidOrPassword":"legacy-secret"}],"subscriptions":[]}"""

        assertEquals("legacy-secret", BackupCodec.decode(legacy).servers.single().uuidOrPassword)
    }

    @Test fun missingOptionalServerFieldsGetDefaults() {
        val json = """{"format":"hydra-backup","version":1,"servers":[
            {"id":1,"name":"n","protocolId":"vless","address":"a","port":1}],"subscriptions":[]}"""
        val s = BackupCodec.decode(json).servers.single()
        assertEquals(ServerProfile(id = 1, name = "n", protocolId = "vless", address = "a", port = 1), s)
    }

    // 0.8.7 (аудит): botPanel переносится копией; файл без массивов серверов/подписок — повреждённый, а не «пусто»
    @Test fun botPanelSurvivesRoundTrip() {
        assertEquals("https://radar.example/p/abc", BackupCodec.decode(BackupCodec.encode(sample, TEST_PASSWORD), TEST_PASSWORD).subscriptions.single().botPanel)
    }

    @Test fun fileWithoutServerAndSubscriptionArraysIsRejected() {
        assertMessage("повреждена") { BackupCodec.decode("""{"format":"hydra-backup","version":1,"prefs":{}}""") }
        assertMessage("повреждена") { BackupCodec.decode("""{"format":"hydra-backup","version":1,"servers":[]}""") }
    }

    @Test fun rejectsForeignFiles() {
        assertMessage("не JSON") { BackupCodec.decode("hello") }
        assertMessage("не является резервной копией") { BackupCodec.decode("""{"servers":[]}""") }
        assertMessage("более новой версией") { BackupCodec.decode("""{"format":"hydra-backup","version":99}""") }
        assertMessage("повреждена") {
            BackupCodec.decode("""{"format":"hydra-backup","version":1,"servers":[{"name":"x"}]}""")
        }
    }

    private companion object {
        const val TEST_PASSWORD = "test-only-backup-password"
    }

    private fun assertMessage(part: String, block: () -> Unit) {
        try {
            block(); fail("ожидалось BackupFormatException с '$part'")
        } catch (e: BackupFormatException) {
            assertTrue("'${e.message}' должно содержать '$part'", e.message!!.contains(part))
        }
    }
}
