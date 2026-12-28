package ru.gidravpn.hydra.vpn.core

import android.content.Context
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.SlipstreamArgs
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket

/**
 * Slipstream (BETA, 0.8.7) — скрытый канал поверх DNS на QUIC multipath. Апстрим — github.com/EndPositive/slipstream
 * v0.1.1 (Apache-2.0), клиент собран под Android из исходников метки (scripts/build-slipstream-mobile.sh) с патчем
 * scripts/slipstream-hydra-mobile.patch и запускается подпроцессом из nativeLibraryDir — как OpenFlux и ByeDPI ([SocksBridgeCore]).
 *
 * Клиент — прозрачный TCP-форвардер: sing-box говорит SOCKS5 через него с SOCKS5-сервером за туннелем («Мои серверы»).
 * Поэтому готовность проверяется не открытым портом (он открыт с первого мгновения, даже без сервера), а ответом
 * SOCKS5 на тот конце — как на ПК (`slipstreamTunnelReady` в desktop).
 *
 * Слушатель клиента привязан к 127.0.0.1 (`--tcp-listen-address`, добавлен патчем): на ПК перед клиентом стоит
 * петлевой форвардер, здесь он не нужен, и порт туннеля не виден из LAN.
 *
 * Криптография — picotls minicrypto (без OpenSSL и fusion, см. скрипт сборки); сборка апстрима для Linux отличается.
 * Сертификат сервера клиент не проверяет, авторизации нет.
 */
class SlipstreamCore : SocksBridgeCore() {
    override val name = "Slipstream (beta)"
    override val binaryName = "libslipstream.so"
    override val socksPort = 10813
    override val label = "Slipstream"
    override val buildScript = "scripts/build-slipstream-mobile.sh android"
    // Ответ идёт через туннель (несколько обменов DNS), рукопожатие QUIC — тоже не мгновенно: как на ПК.
    override val readyTimeoutMs = SLIPSTREAM_READY_TIMEOUT_MS

    override fun prepare(ctx: Context, profile: ServerProfile, secrets: MutableList<File>): List<String> = buildArgs(profile)

    /** Аргументы клиента: общие с ПК ([SlipstreamArgs.build]) + слушатель только на 127.0.0.1 (флаг из патча). */
    internal fun buildArgs(profile: ServerProfile): List<String> =
        SlipstreamArgs.build(profile, socksPort) + "--tcp-listen-address=127.0.0.1"

    override fun isReady(alive: () -> Boolean): Boolean = tunnelReady(socksPort, PROBE_READ_TIMEOUT_MS, alive)

    override fun logLine(line: String): String? = line.takeIf(::usefulLine)

    companion object {
        const val SLIPSTREAM_READY_TIMEOUT_MS = 60_000L
        private const val PROBE_READ_TIMEOUT_MS = 8_000

        /** Что стоит показывать: отладку потоков (`[id:fd] …`) и приветствия соединений убираем (как на ПК). */
        internal fun usefulLine(line: String): Boolean =
            line.isNotBlank() && !line.startsWith("[") && !line.startsWith("Accepted connection")

        /**
         * Туннель готов, когда SOCKS5 за ним ответил на приветствие (`05 01 00` → `05 xx`). Ниже порта слушателя
         * клиента SOCKS5 нет — каждое соединение переносится на сервер, поэтому [readTimeoutMs] щедрый.
         */
        internal fun tunnelReady(port: Int, readTimeoutMs: Int, alive: () -> Boolean): Boolean =
            alive() && socks5Greets(port, readTimeoutMs)

        private fun socks5Greets(port: Int, readTimeoutMs: Int): Boolean = runCatching {
            Socket(Proxy.NO_PROXY).use { s ->
                s.soTimeout = readTimeoutMs
                s.connect(InetSocketAddress("127.0.0.1", port), readTimeoutMs)
                s.getOutputStream().write(byteArrayOf(5, 1, 0))
                val reply = ByteArray(2)
                var n = 0
                while (n < 2) {
                    val r = s.getInputStream().read(reply, n, 2 - n)
                    if (r < 0) break
                    n += r
                }
                n == 2 && reply[0] == 5.toByte()
            }
        }.getOrDefault(false)
    }
}
