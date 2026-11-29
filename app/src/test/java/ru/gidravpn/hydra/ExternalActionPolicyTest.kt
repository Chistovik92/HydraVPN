package ru.gidravpn.hydra

import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalActionPolicyTest {
    @Test fun externalToggleAndShareRequireConfirmation() {
        assertEquals(ExternalConfirmation.TOGGLE, ExternalActionPolicy.confirmationFor(MainActivity.ACTION_TOGGLE))
        assertEquals(ExternalConfirmation.IMPORT, ExternalActionPolicy.confirmationFor("android.intent.action.SEND"))
    }

    @Test fun navigationAndOrdinaryLaunchDoNotBecomeSensitiveActions() {
        assertEquals(ExternalConfirmation.NONE, ExternalActionPolicy.confirmationFor(null))
        assertEquals(ExternalConfirmation.NONE, ExternalActionPolicy.confirmationFor("android.intent.action.MAIN"))
        assertEquals(ExternalConfirmation.NONE, ExternalActionPolicy.confirmationFor(MainActivity.ACTION_SERVERS))
        assertEquals(ExternalConfirmation.NONE, ExternalActionPolicy.confirmationFor("android.intent.action.VIEW"))
    }
}
