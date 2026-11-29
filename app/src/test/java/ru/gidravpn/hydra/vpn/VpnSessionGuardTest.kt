package ru.gidravpn.hydra.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnSessionGuardTest {
    @Test fun disconnectInvalidatesCompletedOrCancelledConnect() {
        val sessions = VpnSessionGuard()
        val connect = sessions.connect()
        val disconnect = sessions.disconnect()

        assertFalse(sessions.isCurrent(connect))
        assertTrue(sessions.isLatest(disconnect))
        assertFalse(sessions.isLatest(connect))
    }

    @Test fun staleDeathCallbackCannotTouchNewSession() {
        val sessions = VpnSessionGuard()
        val old = sessions.connect()
        val current = sessions.connect()

        assertFalse(sessions.isCurrent(old))
        assertTrue(sessions.isCurrent(current))
    }

    @Test fun reconnectRemainsValidOnlyForLiveSession() {
        val sessions = VpnSessionGuard()
        val current = sessions.connect()

        assertTrue(sessions.isCurrent(current))
        sessions.disconnect()
        assertFalse(sessions.isCurrent(current))
    }

    @Test fun oldStopTailCannotFinishNewConnection() {
        val sessions = VpnSessionGuard()
        sessions.connect()
        val oldStop = sessions.disconnect()
        val current = sessions.connect()

        assertFalse(sessions.isLatest(oldStop))
        assertTrue(sessions.isCurrent(current))
    }

    @Test fun staleCallbacksCannotExecuteSideEffects() {
        val sessions = VpnSessionGuard()
        val old = sessions.connect()
        val current = sessions.connect()
        var calls = 0

        assertFalse(sessions.runIfCurrent(old) { calls++ })
        assertEquals(0, calls)
        assertTrue(sessions.runIfCurrent(current) { calls++ })
        assertEquals(1, calls)
    }

    @Test fun staleStopTailCannotExecuteSideEffects() {
        val sessions = VpnSessionGuard()
        val oldStop = sessions.disconnect()
        sessions.connect()
        var calls = 0

        assertFalse(sessions.runIfLatest(oldStop) { calls++ })
        assertEquals(0, calls)
    }
}
