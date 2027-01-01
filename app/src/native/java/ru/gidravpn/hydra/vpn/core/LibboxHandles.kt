package ru.gidravpn.hydra.vpn.core

import io.nekohasekai.libbox.NetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.WIFIState
import io.nekohasekai.libbox.newNetworkInterface
import io.nekohasekai.libbox.newNetworkInterfaceIterator
import io.nekohasekai.libbox.newStringIterator
import io.nekohasekai.libbox.newSystemProxyStatus
import io.nekohasekai.libbox.newWIFIState

/**
 * Обёртки над сгенерированным sing-ffi v0.1.0-beta.10 FFI (`libbox.aar`).
 *
 * Конструкторы и итераторы экспортированы из `experimental/libbox` с сохранением
 * всех legacy JNI ID `0..447` (новые: `448` = NewNetworkInterfaceIterator,
 * `449` = NewStringIterator), поэтому `Native.call` из сгенерированного
 * `LibboxKt` совместим с предыдущими версиями по всем существующим методам.
 */
internal fun systemProxyStatusOf(available: Boolean, enabled: Boolean): SystemProxyStatus =
    newSystemProxyStatus().apply {
        this.available = available
        this.enabled = enabled
    }

internal fun emptyWifiState(): WIFIState = newWIFIState().apply {
    ssid = ""
    bssid = ""
}

/** Создать `NetworkInterface` через `newNetworkInterface()` (JNI ID 424) и заполнить поля. */
internal fun networkInterfaceOf(
    index: Int,
    mtu: Int,
    name: String,
    addresses: List<String>,
    flags: Int,
    type: Int,
    dnsServer: List<String>,
    dnsSearchDomain: List<String>,
    gateway: List<String>,
    metered: Boolean,
): NetworkInterface = newNetworkInterface().apply {
    this.index = index                    // 405
    this.mtu = mtu                        // 407
    this.name = name                      // 409
    this.addresses = addresses            // 411
    this.flags = flags                    // 413
    this.type = type                      // 415
    this.dnsServer = dnsServer            // 417
    this.dnsSearchDomain = dnsSearchDomain // 419
    this.gateway = gateway                // 421
    this.metered = metered                // 423
}

/** Собрать итератор из Java-интерфейсов для `PlatformInterface.getInterfaces()`. */
internal fun networkInterfaceIteratorOf(items: List<NetworkInterface>): NetworkInterfaceIterator? =
    newNetworkInterfaceIterator(items)

/** Итератор по строкам (не используется: `systemCertificates()` возвращает null). */
internal fun stringIteratorOf(values: List<String>): StringIterator? = newStringIterator(values)
