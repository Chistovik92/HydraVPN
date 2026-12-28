package ru.gidravpn.hydra.vpn

import ru.gidravpn.hydra.data.model.HotspotSettings
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.EngineToggles
import ru.gidravpn.hydra.data.model.Protocol
import java.net.InetSocketAddress
import java.net.ServerSocket

/** Проверки LAN-раздачи до establish()/sidecars: включённая, но неработоспособная раздача не должна молча исчезать. */
internal object HotspotRuntime {
    /** Фиксированные loopback-порты ядер и sidecars; wildcard-listener на них перехватит или сорвёт их запуск. */
    val RESERVED_PORTS = setOf(10808, 10809, 10810, 10811, 10812, 10813, 10870, 10880, 10881, 10882, 10883)

    fun validate(settings: HotspotSettings): HotspotSettings? {
        if (!settings.enabled) return null
        require(settings.isUsable) {
            "LAN-раздача включена, но порт, логин или пароль настроены неверно"
        }
        require(settings.port !in RESERVED_PORTS) {
            "Порт LAN-раздачи ${settings.port} зарезервирован для локального ядра или sidecar"
        }
        return settings
    }

    /** Только движки, чей sing-box/socks-bridge действительно создаёт hotspot-inbound. */
    fun supports(profile: ServerProfile, toggles: EngineToggles): Boolean = when (profile.protocol) {
        Protocol.SSTP, Protocol.L2TP, Protocol.PPTP, Protocol.AMNEZIAWG, null -> false
        Protocol.WIREGUARD -> toggles.engineFor(profile, true) != EngineToggles.Kind.AWG
        // Slipstream (0.8.7) — SOCKS5-мост через SocksBridgeCore, как OpenFlux: hotspot-inbound у sing-box работает
        else -> true
    }

    /** Готовая SOCKS5-ссылка: разделители и UTF-8 в логине/пароле не должны ломать userinfo URI. */
    fun proxyUrl(settings: HotspotSettings, host: String): String =
        "socks5://${encodeUserInfo(settings.username)}:${encodeUserInfo(settings.password)}@$host:${settings.port}"

    private fun encodeUserInfo(value: String): String {
        val hex = "0123456789ABCDEF"
        val out = StringBuilder(value.length)
        value.toByteArray(Charsets.UTF_8).forEach { byte ->
            val c = byte.toInt() and 0xff
            val unreserved = c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code ||
                c in '0'.code..'9'.code || c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code
            if (unreserved) out.append(c.toChar())
            else out.append('%').append(hex[c ushr 4]).append(hex[c and 15])
        }
        return out.toString()
    }

    /** Пробный wildcard-bind сокращает окно ошибки до создания TUN и побочных процессов; окончательный bind остаётся у sing-box. */
    fun preflight(settings: HotspotSettings): HotspotSettings? {
        val valid = validate(settings) ?: return null
        try {
            ServerSocket().use { socket ->
                socket.reuseAddress = false
                socket.bind(InetSocketAddress("0.0.0.0", valid.port), 1)
            }
        } catch (e: Exception) {
            throw IllegalStateException("Порт LAN-раздачи ${valid.port} недоступен: ${e.message ?: e.javaClass.simpleName}", e)
        }
        return valid
    }
}
