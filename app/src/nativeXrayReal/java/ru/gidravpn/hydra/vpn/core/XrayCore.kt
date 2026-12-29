package ru.gidravpn.hydra.vpn.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import ru.gidravpn.hydra.AppCtx
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.SplitTunnel
import ru.gidravpn.hydra.data.repository.SplitTunnelRepository
import ru.gidravpn.hydra.data.subscription.SingBoxConfigBuilder
import ru.gidravpn.hydra.vpn.SocketGuard
import ru.gidravpn.hydra.vpn.VpnState
import ru.gidravpn.hydra.vpn.core.xray.IXrayEngine
import ru.gidravpn.hydra.vpn.core.xray.IXraySocketProtector
import ru.gidravpn.hydra.vpn.core.xray.XrayEngineService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Xray-core (`libXray.aar`) + sing-box как tun2socks-мост.
 *
 * Xray-core запускается не здесь, а в отдельном процессе (`:xray`,
 * [XrayEngineService]) — libbox (sing-box, этот процесс) и libXray не могут
 * делить один процесс: у каждого gomobile-сборки свой Go-рантайм, и Go не
 * поддерживает два независимых рантайма в одном процессе (см. docs/BUILD.md,
 * раздел 2.2). Общение — через AIDL ([IXrayEngine]/[IXraySocketProtector]),
 * только строки/[ParcelFileDescriptor] через границу.
 *
 * Сам Xray сам tun не обслуживает (docs/PROTOCOLS.md, раздел «Xray»): он
 * поднимается headless с локальным socks5-inbound (`127.0.0.1:$socksPort`,
 * см. [XrayConfigBuilder]), а TUN/статистику/split tunneling берёт на себя
 * уже проверенный на устройстве [SingBoxCore] — конфиг строит
 * [SingBoxConfigBuilder.buildXrayBridge] (единственный outbound — socks на
 * тот же порт).
 */
class XrayCore : VpnCore {
    override val name = "Xray-core"

    private val socksPort = 10808
    private var bridge: SingBoxCore? = null
    private var engine: IXrayEngine? = null
    private var connection: ServiceConnection? = null
    @Volatile private var xrayRunning = false
    @Volatile private var deathListener: ((String) -> Unit)? = null

    override fun setDeathListener(listener: (reason: String) -> Unit) { deathListener = listener }

    override fun start(
        tun: ParcelFileDescriptor,
        profile: ServerProfile,
        onLog: (String) -> Unit,
        onStats: (TrafficStats) -> Unit,
    ) {
        // bindService к :xray доставляет onServiceConnected через Handler
        // главного потока — если ждать его здесь же на главном потоке, будет
        // взаимная блокировка (никогда не дождёмся собственного колбэка).
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "XrayCore.start() не должен вызываться на главном потоке"
        }
        val ctx = AppCtx.appContext ?: error("AppCtx не инициализирован")
        val opts = resolveRouting(ctx)

        val xrayConfig = XrayConfigBuilder.build(profile, socksPort, dnsUrl = opts.dns?.toXrayAddress())
        onLog("Xray: конфиг сгенерирован (${xrayConfig.length} байт)")

        // Процесс :xray без клиентов прошивка (замечено на OnePlus) убивает быстро —
        // в т.ч. между unbind прошлой неудачной попытки и вызовом в этой. Мёртвый
        // binder даёт DeadObjectException без сообщения («Ошибка: null» в логе) —
        // один раз переподключаемся к свежему процессу.
        val runResponse = try {
            runEngine(ctx, xrayConfig)
        } catch (e: android.os.DeadObjectException) {
            onLog("Xray: процесс :xray перезапущен системой, переподключение")
            runCatching { connection?.let { ctx.unbindService(it) } }
            runEngine(ctx, xrayConfig)
        }
        if (!runResponse.optBoolean("success")) {
            error("Xray: ${runResponse.optString("error", "runXray failed")}")
        }
        xrayRunning = true
        onLog("Xray: ядро запущено в процессе :xray (127.0.0.1:$socksPort)")

        val split = runBlocking { SplitTunnelRepository(ctx).settings.firstOrNull() } ?: SplitTunnel()
        val bridgeConfig = SingBoxConfigBuilder.buildXrayBridge(
            socksPort, split, dns = opts.dns, geoRouting = opts.geoRouting, mtu = opts.mtu,
            hotspot = resolveHotspot(ctx), ipv6 = opts.ipv6, adBlockDomains = opts.adBlockDomains,
            dnsProxyPort = opts.dnsProxyPort,
        ).toString(2)
        onLog("Xray: sing-box-мост, конфиг сгенерирован (${bridgeConfig.length} байт)")
        // Факт «правило в конфиге сессии» — для экрана блокировки; мост стартует по готовой строке, opts туда не передаются.
        VpnState.adBlockActive.value = opts.adBlockDomains?.isNotEmpty() == true || opts.dnsProxyPort != null

        val b = SingBoxCore()
        bridge = b
        // Смерть sing-box-моста — смерть туннеля и для Xray (7a).
        b.setDeathListener { reason -> deathListener?.invoke(reason) }
        b.runConfig(tun, bridgeConfig, onLog, onStats)
    }

    override fun stop() {
        bridge?.stop()
        bridge = null
        if (xrayRunning) runCatching { engine?.stopXray() }
        xrayRunning = false
        runCatching { connection?.let { AppCtx.appContext?.unbindService(it) } }
        engine = null
        connection = null
    }

    private fun runEngine(ctx: Context, xrayConfig: String): JSONObject {
        val svc = bindEngine(ctx)
        svc.setProtector(object : IXraySocketProtector.Stub() {
            override fun protect(pfd: ParcelFileDescriptor?): Boolean {
                val ok = pfd?.let { SocketGuard.protect(it.fd) } ?: false
                runCatching { pfd?.close() }
                return ok
            }
        })
        return JSONObject(svc.runXray(xrayConfig) ?: error("Xray: runXray вернул null"))
    }

    private fun bindEngine(ctx: Context): IXrayEngine {
        val latch = CountDownLatch(1)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                engine = IXrayEngine.Stub.asInterface(binder)
                latch.countDown()
            }
            /**
             * Процесс `:xray` умер (прошивка прибила его за фоновую активность
             * или упало само ядро). Фаза 7a: для этого моста это однозначная
             * смерть туннеля — трафик через socks5-inbound больше не пойдёт,
             * хотя sing-box-мост и tun формально ещё живы. `xrayRunning`
             * служит защёлкой: stop() снимает его до unbind, так что штатное
             * отключение смертью не объявляется.
             */
            override fun onServiceDisconnected(name: ComponentName?) {
                engine = null
                if (xrayRunning) {
                    xrayRunning = false
                    deathListener?.invoke("Xray: процесс :xray остановлен системой")
                }
            }
        }
        connection = conn
        ctx.bindService(Intent(ctx, XrayEngineService::class.java), conn, Context.BIND_AUTO_CREATE)
        check(latch.await(10, TimeUnit.SECONDS)) { "Xray: процесс :xray не ответил за 10с" }
        return engine ?: error("Xray: bindService не вернул IXrayEngine")
    }
}
