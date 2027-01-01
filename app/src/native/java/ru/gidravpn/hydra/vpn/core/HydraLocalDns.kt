package ru.gidravpn.hydra.vpn.core

import android.net.DnsResolver
import android.net.Network
import android.os.Build
import android.os.CancellationSignal
import android.system.ErrnoException
import io.nekohasekai.libbox.ExchangeContext
import io.nekohasekai.libbox.LocalDNSTransport
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * DNS-сервер `type: local` sing-box на Android резолвит ТОЛЬКО через этот
 * интерфейс платформы («there is no other way to obtain upstream DNS servers»,
 * sing-box docs) — с `localDNSTransport() = null` пресет «Системный резолвер»
 * просто не отвечал бы. Повторяет LocalResolver из SagerNet/sing-box-for-android.
 *
 * [network] — реальная подложенная сеть (монитор интерфейса, иначе текущая физическая —
 * HydraPlatformInterface). null — физической сети нет; тогда сеть процесса по умолчанию,
 * и это может быть собственный туннель (с 0.8.0-rc3 приложение бывает внутри него).
 *
 * sing-ffi v0.1.0-beta.10 (hiddify-sing-box 9b9a3c2): exchange/lookup принимают
 * ExchangeContext и сообщают результат через rawSuccess/success/errorCode/errnoCode.
 */
internal class HydraLocalDns(private val network: () -> Network?) : LocalDNSTransport {

    private val executor = Executors.newCachedThreadPool()

    override fun raw(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    override fun exchange(ctx: ExchangeContext?, message: ByteArray) {
        if (ctx == null) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            runCatching { ctx.errorCode(RCODE_NOT_IMPLEMENTED) }
            return
        }
        try {
            val done = CountDownLatch(1)
            val signal = CancellationSignal()
            val result = arrayOf<ByteArray?>(null)
            val codes = intArrayOf(0, 0) // [rcode, errno]
            var failure: Exception? = null
            DnsResolver.getInstance().rawQuery(
                network(), message, DnsResolver.FLAG_NO_RETRY, executor, signal,
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(answer: ByteArray, rcode: Int) {
                        result[0] = answer
                        codes[0] = rcode
                        done.countDown()
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        val cause = error.cause
                        if (cause is ErrnoException) codes[1] = cause.errno else failure = error
                        done.countDown()
                    }
                },
            )
            awaitOrThrow(done, signal)
            if (failure != null) {
                runCatching { ctx.errorCode(RCODE_SERVFAIL) }
                return
            }
            val answer = result[0]
            when {
                answer == null && codes[1] != 0 -> runCatching { ctx.errnoCode(codes[1]) }
                answer == null || codes[0] != 0 -> runCatching { ctx.errorCode(codes[0]) }
                else -> runCatching { ctx.rawSuccess(answer) }
            }
        } catch (e: Exception) {
            runCatching { ctx.errorCode(RCODE_SERVFAIL) }
        }
    }

    override fun lookup(ctx: ExchangeContext?, network: String, domain: String) {
        if (ctx == null) return
        // Вызывается только при raw() == false, т.е. на Android 8–9.
        // Б0 (0.8.2-b): через выбранную физическую сеть, а не сеть процесса (она может быть нашим туннелем).
        try {
            val addresses = (this.network()?.getAllByName(domain) ?: InetAddress.getAllByName(domain)).filter {
                when {
                    network.endsWith("4") -> it is Inet4Address
                    network.endsWith("6") -> it is Inet6Address
                    else -> true
                }
            }
            if (addresses.isEmpty()) {
                runCatching { ctx.errorCode(RCODE_NXDOMAIN) }
                return
            }
            runCatching { ctx.success(addresses.joinToString(",") { it.hostAddress.orEmpty() }) }
        } catch (e: Exception) {
            runCatching { ctx.errorCode(RCODE_SERVFAIL) }
        }
    }

    private fun awaitOrThrow(done: CountDownLatch, signal: CancellationSignal) {
        if (!done.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            signal.cancel()
            throw java.io.IOException("local DNS: нет ответа за ${TIMEOUT_SECONDS}с")
        }
    }

    private companion object {
        const val RCODE_SERVFAIL = 2
        const val RCODE_NXDOMAIN = 3
        const val RCODE_NOT_IMPLEMENTED = 4
        const val TIMEOUT_SECONDS = 10L
    }
}
