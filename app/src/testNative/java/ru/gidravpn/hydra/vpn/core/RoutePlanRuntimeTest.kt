package ru.gidravpn.hydra.vpn.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.routing.RouteTarget
import ru.gidravpn.hydra.data.routing.withVia
import ru.gidravpn.hydra.data.subscription.SingBoxConfigBuilder

@RunWith(RobolectricTestRunner::class)
class RoutePlanRuntimeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val profile = ServerProfile(
        name = "main", protocolId = "vless", address = "203.0.113.10", port = 443,
        uuidOrPassword = "b831381d-6324-4d53-ad4f-8cda48b30811", security = "tls", sni = "example.com",
    )

    @Test
    fun `missing explicit chain fails closed instead of restoring original config`() {
        val config = SingBoxConfigBuilder.build(profile).toString()
        val error = runCatching {
            RoutePlanRuntime.prepare(context, config, withVia(profile, RouteTarget.node(404))) {}
        }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
    }

    @Test
    fun `unexpected error with explicit chain does not fail open`() {
        val error = runCatching {
            RoutePlanRuntime.prepare(context, "not-json", withVia(profile, RouteTarget.node(1))) {}
        }.exceptionOrNull()
        assertTrue(error != null)
    }
}
