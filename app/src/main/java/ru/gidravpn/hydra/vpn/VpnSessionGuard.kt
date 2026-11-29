package ru.gidravpn.hydra.vpn

/**
 * Поколения явных подключений и остановок VPN. Токен reconnect не меняется;
 * disconnect делает все ранее выданные токены неактивными.
 */
internal class VpnSessionGuard {
    @Volatile private var generation = 0L
    @Volatile private var stopped = false

    @Synchronized fun connect(): Long {
        stopped = false
        return ++generation
    }

    @Synchronized fun disconnect(): Long {
        stopped = true
        return ++generation
    }

    /** Можно ли завершать connect или обрабатывать death/reconnect этой сессии. */
    @Synchronized fun isCurrent(token: Long): Boolean = !stopped && generation == token

    /** Не появилось ли после токена новое действие; используется для хвоста stop. */
    @Synchronized fun isLatest(token: Long): Boolean = generation == token

    /** Атомарно с проверкой выполняет не suspending side effect живой сессии. */
    @Synchronized fun runIfCurrent(token: Long, action: () -> Unit): Boolean {
        if (stopped || generation != token) return false
        action()
        return true
    }

    /** Новый connect/disconnect не может вклиниться между проверкой хвоста stop и его side effects. */
    @Synchronized fun runIfLatest(token: Long, action: () -> Unit): Boolean {
        if (generation != token) return false
        action()
        return true
    }
}
