package ru.gidravpn.hydra.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.gidravpn.hydra.data.model.AdBlockStatus
import ru.gidravpn.hydra.data.model.ServerProfile

/**
 * Аудит Android 0.8.7: кнопка «Подключить» на экране «Блокировка рекламы», когда сервер не выбран.
 *
 * До исправления кнопка звала `vm.toggle()`: без сервера `startTunnel()` лишь писал в журнал
 * «Ошибка: сервер не выбран» и возвращался — нажатие выглядело как «кнопка не работает». Главная
 * страница в этой ситуации ведёт на список серверов (`onGoServers`); экран блокировки должен делать то же.
 */
class AdBlockConnectActionTest {

    private fun profile(id: Long = 1L) = ServerProfile(id = id, name = "s", protocolId = "vless", address = "192.0.2.1", port = 443)

    @Test fun withServerSelectedTheButtonConnects() {
        assertEquals(AdBlockConnectAction.CONNECT, adBlockConnectAction(status = AdBlockStatus.NOT_CONNECTED, server = profile()))
    }

    @Test fun withoutServerTheButtonLeadsToTheServerList() {
        assertEquals(AdBlockConnectAction.GO_SERVERS, adBlockConnectAction(status = AdBlockStatus.NOT_CONNECTED, server = null))
    }

    @Test fun buttonIsNotShownUnlessIdleWithBlockingEnabled() {
        // Во всех прочих состояниях кнопки нет — решение «ничего не делать».
        AdBlockStatus.entries.filter { it != AdBlockStatus.NOT_CONNECTED }.forEach {
            assertEquals("$it", AdBlockConnectAction.NONE, adBlockConnectAction(status = it, server = profile()))
            assertEquals("$it", AdBlockConnectAction.NONE, adBlockConnectAction(status = it, server = null))
        }
    }
}
