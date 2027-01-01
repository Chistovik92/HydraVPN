package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.TrustTunnelArgs
import ru.gidravpn.hydra.desktop.core.CoreRunner
import ru.gidravpn.hydra.desktop.core.Sidecar
import java.io.File

/** `trusttunnel_client --config <toml>` → loopback SOCKS5; sing-box остаётся владельцем tun/DNS/маршрутов. */
internal object TrustTunnelDesktop {
    fun sidecar(
        profile: ServerProfile,
        socksPort: Int,
        exe: File = Platform.bundledTrustTunnel()
            ?: error(tr("s69f06212c8")),
        runDir: File = Platform.runDir,
    ): Sidecar {
        val config = TrustTunnelArgs.toConfig(profile)
        val toml = File(runDir, "trusttunnel-$socksPort.toml")
        try {
            // v1.3.0 config.cpp передаёт строку certificate прямо в BIO_new_mem_buf: это PEM-содержимое, не путь.
            // buildToml использует basic string и экранирует переводы строк самого PEM.
            Store.writePrivateAtomic(toml, TrustTunnelArgs.buildToml(config, socksPort))
        } catch (e: Exception) {
            // runner ещё не получил Sidecar и поэтому не знает об этом секрете.
            val tmp = File(toml.parentFile, toml.name + ".tmp")
            val cleanup = CoreRunner.cleanupSecretFiles(listOf(tmp))
            if (!cleanup.isComplete) {
                throw IllegalStateException(t("s3080dcdb99", "{0}; отключение не завершено: {1}", e.message ?: e, cleanup.errorMessage), e)
            }
            throw e
        }
        return Sidecar("TrustTunnel", exe, TrustTunnelArgs.processArgs(toml.absolutePath), socksPort,
            readyTimeoutMs = 60_000, secrets = listOf(toml))
    }
}
