package ru.gidravpn.hydra.vpn.core

import android.os.ParcelFileDescriptor
import ru.gidravpn.hydra.data.model.ServerProfile

interface VpnCore {
    val name: String
    fun setDeathListener(listener: (reason: String) -> Unit) {}
    fun onNetworkChanged() {}
    /**
     * Умеет ли ядро направить DNS приложений в dnsproxy-сайдкар (0.8.7): sing-box — адресом в dns-модуле,
     * PPP — перехватом в TunBridge. amneziawg-go читает tun сам и не умеет — честно «недоступно с этим ядром».
     */
    val dnsProxyCapable: Boolean get() = true
    fun start(
        tun: ParcelFileDescriptor,
        profile: ServerProfile,
        onLog: (String) -> Unit,
        onStats: (TrafficStats) -> Unit,
    )
    fun stop()
}

interface CoreFactory {
    fun create(profile: ServerProfile): VpnCore
}
