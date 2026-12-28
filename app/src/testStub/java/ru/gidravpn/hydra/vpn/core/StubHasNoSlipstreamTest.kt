package ru.gidravpn.hydra.vpn.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Flavor `stub`: клиента Slipstream в сборке нет — тумблер скрыт, ядро выключено, в фабрике его нет (0.8.7). */
class StubHasNoSlipstreamTest {
    @Test fun slipstreamIsNotAvailableInStub() {
        assertFalse(ru.gidravpn.hydra.BuildConfig.SLIPSTREAM_AVAILABLE)
        assertFalse(ru.gidravpn.hydra.data.repository.EngineRepository.slipstreamAvailable)
    }

    @Test fun stubFactoryOnlySimulates() {
        val profile = ru.gidravpn.hydra.data.model.ServerProfile(
            name = "slp", protocolId = "slipstream", address = "192.0.2.53", port = 53, uuidOrPassword = "tunnel.example.com",
        )
        // Класса SlipstreamCore в stub нет по построению (исходники native); фабрика возвращает только заглушку.
        val core = CoreFactoryProvider.factory.create(profile)
        assertTrue(core is NoopCore)
        assertFalse(core::class.java.simpleName.contains("Slipstream"))
    }
}
