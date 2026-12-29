package ru.gidravpn.hydra.vpn.dns

import ru.gidravpn.hydra.data.model.AdBlockMode
import ru.gidravpn.hydra.data.model.ServerProfile

/**
 * Решение «нужен ли dnsproxy-сайдкар этому подключению» — чистая функция, проверяется тестами.
 * Сайдкар нужен только в режиме [AdBlockMode.DNSPROXY], при включённой блокировке, в сборке с бинарём
 * и для движка, чей DNS реально удаётся направить в сайдкар ([DnsProxySupport.canServe] либо sing-box-мост,
 * чей конфиг получает адрес сайдкара, либо PPP с перехватом в TunBridge).
 */
object DnsProxyDecision {

    data class Input(
        val enabled: Boolean,
        val mode: AdBlockMode,
        val binaryPresent: Boolean,
        val engine: ru.gidravpn.hydra.data.model.Engine?,
        /** Ядро, реально созданное фабрикой для профиля (WireGuard может уйти в amneziawg-go по EngineToggles). */
        val servedByAwg: Boolean = false,
    )

    /**
     * Для PPP-движков sing-box нет — DNS направляется перехватом в TunBridge; для прочих — адрес
     * сайдкара попадает в dns-модуль конфига sing-box. amneziawg-go не умеет ни то, ни другое.
     */
    fun startSidecar(input: Input): Boolean {
        if (!input.enabled || input.mode != AdBlockMode.DNSPROXY) return false
        if (!input.binaryPresent || input.servedByAwg) return false
        val engine = input.engine ?: return false
        return engine in ru.gidravpn.hydra.data.model.AdGuardDnsFilter.DNSPROXY_ENGINES
    }

    /** То же, для профиля: движок берётся из протокола. */
    fun forProfile(enabled: Boolean, mode: AdBlockMode, binaryPresent: Boolean, profile: ServerProfile, servedByAwg: Boolean): Boolean =
        startSidecar(Input(enabled, mode, binaryPresent, profile.protocol?.engine, servedByAwg))

    /** true, если DNS этого движка уходит в сайдкар через TunBridge (адрес в tun — DNSPROXY_TUN_DNS). */
    fun viaTunBridge(engine: ru.gidravpn.hydra.data.model.Engine?): Boolean =
        engine == ru.gidravpn.hydra.data.model.Engine.USERSPACE
}
