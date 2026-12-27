package ru.gidravpn.hydra.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ru.gidravpn.hydra.update.ReleaseAsset
import ru.gidravpn.hydra.update.ReleaseInfo
import ru.gidravpn.hydra.update.UpdateFeed

class UpdateFeedTest {
    private fun asset(name: String) = ReleaseAsset(name, "https://github.com/Chistovik92/HydraVPN/releases", 1, null)

    @Test
    fun picksAbiApkWithPrereleaseVersion() {
        val expected = asset("Hydra-full-0.8.5-rc1-arm64-v8a.apk")
        val info = ReleaseInfo("0.8.5-rc1", "https://github.com/Chistovik92/HydraVPN", listOf(expected))

        assertEquals(expected, UpdateFeed.pickAndroid(info, stub = false, abis = listOf("arm64-v8a")))
    }

    @Test
    fun picksUniversalApkWithPrereleaseVersion() {
        val expected = asset("Hydra-stub-0.8.5-b2.apk")
        val info = ReleaseInfo("0.8.5-b2", "https://github.com/Chistovik92/HydraVPN", listOf(expected))

        assertEquals(expected, UpdateFeed.pickAndroid(info, stub = true))
    }

    @Test
    fun rejectsApkFromAnotherVersion() {
        val wrongVersion = asset("Hydra-full-0.8.4-arm64-v8a.apk")
        val info = ReleaseInfo("0.8.5", "https://github.com/Chistovik92/HydraVPN", listOf(wrongVersion))

        assertNull(UpdateFeed.pickAndroid(info, stub = false, abis = listOf("arm64-v8a")))
    }

    @Test
    fun liteNeverPicksProApk() {
        val pro = asset("Hydra-full-0.8.7-arm64-v8a.apk")
        val lite = asset("HydraLite-full-0.8.7-arm64-v8a.apk")
        val info = ReleaseInfo("0.8.7", "https://github.com/Chistovik92/HydraVPN", listOf(pro, lite))

        assertEquals(pro, UpdateFeed.pickAndroid(info, stub = false, abis = listOf("arm64-v8a"), pro = true))
        assertEquals(lite, UpdateFeed.pickAndroid(info, stub = false, abis = listOf("arm64-v8a"), pro = false))

        val proOnly = ReleaseInfo("0.8.7", "https://github.com/Chistovik92/HydraVPN", listOf(pro))
        assertNull(UpdateFeed.pickAndroid(proOnly, stub = false, abis = listOf("arm64-v8a"), pro = false))
    }
}
