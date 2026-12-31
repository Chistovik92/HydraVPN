package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.proservers.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AdGuardTlsPinsTest {
    @Test fun legoPinsArePinnedForBothArchitectures() {
        for (arch in listOf("amd64", "arm64")) {
            val sha = ScriptPins.sha256(AdGuardTls.LEGO_REPO, AdGuardTls.LEGO_VERSION,
                "lego_${AdGuardTls.LEGO_VERSION.removePrefix("v")}_linux_$arch.tar.gz")
            assertNotNull(sha, "$arch")
            assertEquals(64, sha.length)
            assertEquals(sha, AdGuardTls.pinnedSha256(arch))
            assertTrue(AdGuardTls.fetchLegoCommand(arch).contains("sha256sum -c") && AdGuardTls.fetchLegoCommand(arch).contains(sha))
        }
    }
}
