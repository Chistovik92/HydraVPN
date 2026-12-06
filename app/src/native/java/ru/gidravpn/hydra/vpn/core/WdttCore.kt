package ru.gidravpn.hydra.vpn.core

import android.content.Context
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.WdttArgs
import java.io.File

/**
 * WDTT (BETA) — WireGuard поверх TURN-релеев облака VK. Клиент — Go-бинарь upstream
 * (github.com/SpaceNeuroX/proxy-turn-vk-android, GPL-3.0; в сборке Hydra — только режим VK Teams, без решателя
 * капчи и режимов «Ссылки VK»/«Аккаунт VK», см. scripts/wdtt-hydra.patch и scripts/build-wdtt.sh).
 *
 * Схема — [SocksBridgeCore]: клиент `-mode socks` → локальный SOCKS5 → sing-box → tun. Клиент сам регистрирует
 * гостя VK Teams, создаёт звонок, получает TURN-креды и забирает у своего сервера конфигурацию WireGuard
 * (`-peer` = адрес сервера wdtt-server). Кэш кредов (`-teams-cache`) живёт в filesDir: около 8 часов клиент
 * не регистрирует нового гостя заново. Аккаунт VK и капча не нужны. С живым сервером не проверено.
 */
class WdttCore : SocksBridgeCore() {
    override val name = "WDTT (VK TURN, beta)"
    override val binaryName = WdttArgs.BINARY_NAME
    override val socksPort = 10812
    override val label = "WDTT"
    override val buildScript = "scripts/build-wdtt.sh"
    /** Сервер недоступен — клиент повторяет подключение бесконечно, поэтому срок ожидания задаём сами. */
    override val readyTimeoutMs: Long = 60_000

    override fun prepare(ctx: Context, profile: ServerProfile, secrets: MutableList<File>): List<String> =
        WdttArgs.build(profile, socksPort, cacheFile = File(ctx.filesDir, WdttArgs.CACHE_FILE_NAME).path)
}
