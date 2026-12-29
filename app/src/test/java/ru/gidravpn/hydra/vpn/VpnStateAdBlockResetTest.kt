package ru.gidravpn.hydra.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.gidravpn.hydra.vpn.core.TrafficStats

/**
 * Аудит Android 0.8.7: экран «Блокировка рекламы» при переподключении (случаи 3 и 5 таблицы
 * `docs/versions/0.8.7.md` — «Экран блокировки и туннель»).
 *
 * Переключение тумблера при подключённом туннеле идёт через `reapplySplitIfConnected()` → `startTunnelWith()`
 * → `HydraVpnService.doConnectLocked(reconnecting = true)`, где прежнее ядро останавливается
 * (`core?.stop()`), а tun до подъёма нового остаётся «чёрной дырой». До исправления `adBlockActive`
 * сбрасывался только в `resetSpeed()` (окончательная остановка), поэтому на всё время переподключения —
 * от `core?.stop()` до сборки нового конфига — экран показывал «Работает: правила есть в конфиге
 * подключённого туннеля» при уже остановленном ядре. Экран обязан показывать «правил ещё нет».
 */
class VpnStateAdBlockResetTest {

    @Test fun stoppingTheCoreClearsTheAdBlockFact() {
        VpnState.adBlockActive.value = true
        VpnState.onCoreStopped()
        assertFalse(VpnState.adBlockActive.value)
    }

    @Test fun stoppingTheCoreDoesNotTouchLiveTrafficCounters() {
        // В отличие от resetSpeed() (окончательная остановка) — счётчики и скорость живой сессии не трогаем:
        // tun всё ещё держится, пользователь видит трафик, а не скачок к нулю.
        VpnState.onTraffic(TrafficStats(downBytes = 1_000, upBytes = 500))
        val statsBefore = VpnState.stats.value
        val speedBefore = VpnState.speed.value
        VpnState.adBlockActive.value = true

        VpnState.onCoreStopped()

        assertEquals(statsBefore, VpnState.stats.value)
        assertEquals(speedBefore, VpnState.speed.value)
        assertFalse(VpnState.adBlockActive.value)
    }

    @Test fun newCoreSetsTheFactAgainAfterReconnect() {
        // Полный цикл: работало → ядро остановлено (переподключение) → новое ядро собрало конфиг с правилом.
        VpnState.adBlockActive.value = true
        VpnState.onCoreStopped()
        assertFalse("во время переподключения правил нет", VpnState.adBlockActive.value)
        VpnState.adBlockActive.value = true   // SingBoxCore/SocksBridgeCore после сборки конфига
        assertTrue(VpnState.adBlockActive.value)
    }

    @Test fun fullStopStillClearsEverything() {
        VpnState.adBlockActive.value = true
        VpnState.resetSpeed()
        assertFalse(VpnState.adBlockActive.value)
    }
}
