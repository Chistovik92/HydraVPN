package ru.gidravpn.hydra.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тумблер Slipstream (0.8.7): ядро включено только в сборке с клиентом и пока пользователь его не выключил.
 * Тест идёт в обоих flavor (stub и native) — логика одна, различие только в [EngineRepository.slipstreamAvailable].
 */
class SlipstreamToggleTest {

    @Test fun enabledByDefaultWhereClientIsBuilt() {
        assertTrue(EngineRepository.resolveSlipstream(available = true, stored = null))
        assertTrue(EngineRepository.resolveSlipstream(available = true, stored = true))
    }

    @Test fun userCanSwitchItOff() {
        assertFalse(EngineRepository.resolveSlipstream(available = true, stored = false))
    }

    @Test fun withoutClientAlwaysOffEvenIfSwitchedOn() {
        // stub-сборка или native без app/libs/slipstream: сохранённое «вкл.» не включает несуществующее ядро
        assertFalse(EngineRepository.resolveSlipstream(available = false, stored = null))
        assertFalse(EngineRepository.resolveSlipstream(available = false, stored = true))
    }

    @Test fun repositoryFlagMatchesBuildConfig() {
        assertEquals(ru.gidravpn.hydra.BuildConfig.SLIPSTREAM_AVAILABLE, EngineRepository.slipstreamAvailable)
        // В stub клиента нет по построению.
        if (!ru.gidravpn.hydra.BuildConfig.XRAY_AVAILABLE && ru.gidravpn.hydra.BuildConfig.VERSION_NAME.endsWith("-stub")) {
            assertFalse(EngineRepository.slipstreamAvailable)
        }
    }

    @Test fun switchedOffEngineMeansNoCoreForSlipstreamProfile() {
        val profile = ru.gidravpn.hydra.data.model.ServerProfile(
            name = "slp", protocolId = "slipstream", address = "192.0.2.53", port = 53, uuidOrPassword = "tunnel.example.com",
        )
        val off = ru.gidravpn.hydra.data.model.EngineToggles(slipstream = false)
        assertTrue(off.isDisabled(profile.protocol, true))
        assertEquals(
            ru.gidravpn.hydra.data.model.EngineToggles.Kind.SLIPSTREAM,
            ru.gidravpn.hydra.data.model.EngineToggles().engineFor(profile, true),
        )
    }
}
