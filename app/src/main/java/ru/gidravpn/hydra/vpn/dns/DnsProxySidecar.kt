package ru.gidravpn.hydra.vpn.dns

import android.content.Context
import ru.gidravpn.hydra.data.model.DnsEndpoint
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * dnsproxy-сайдкар («Полный фильтр (dnsproxy)», 0.8.7): Go-бинарь `libdnsproxy.so` из nativeLibraryDir
 * (scripts/build-dnsproxy-mobile.sh, с scripts/dnsproxy-hydra.patch), запущенный подпроцессом под UID
 * приложения — та же схема, что libopenflux.so/libslipstream.so ([ru.gidravpn.hydra.vpn.core.SocksBridgeCore]).
 *
 * Слушает только 127.0.0.1 на свободном порту, фильтрует запросы списком AdGuard DNS Filter
 * (`--filter-file`, см. [DnsFilterFile]) и пересылает остальное в DNS-пресет пользователя.
 * К tun его пакеты не идут: [DnsPackets] в TunBridge пересылает туда запросы с петли и возвращает ответы.
 *
 * Жизненный цикл: [start] пишет файл списка, выделяет порт, запускает процесс и ждёт первый DNS-ответ
 * ([DnsProxyPolicy.READY_TIMEOUT_MS]). Упавший процесс перезапускается не более
 * [DnsProxyPolicy.MAX_RESTARTS] раз; дальше [DnsProxyState.FAILED], туннель продолжает работать
 * без фильтра (DNS идёт напрямую в PPP). [stop] гарантирует, что процесса нет: destroy, затем
 * destroyForcibly, и никакой поток больше его не перезапустит.
 */
class DnsProxySidecar(
    private val ctx: Context,
    private val upstream: DnsEndpoint?,
    private val onLog: (String) -> Unit,
) : AutoCloseable {

    private val running = AtomicBoolean(false)
    @Volatile private var process: Process? = null
    @Volatile private var filterFile: File? = null
    // Порт текущего (пере)запуска; публикуется в DnsProxyRuntime только в состоянии READY.
    @Volatile private var currentPort: Int? = null
    private val lifecycle = DnsProxyLifecycle()

    /** Порт, на котором сайдкар слушает (после [start]); null, пока не запущен. */
    val port: Int? get() = DnsProxyRuntime.port

    /**
     * Запускает сайдкар и ждёт готовности. Не бросает исключений: любая ошибка переводит в
     * [DnsProxyState.FAILED] и логируется — фильтр не должен мешать подключиться.
     */
    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val p = freeLoopbackPort()
            currentPort = p
            DnsProxyRuntime.reset()
            lifecycle.off(); publish()
            val file = writeFilterFile()
            val args = DnsProxyArgs.build(p, file.absolutePath, upstream)
            // Debug-сборки: второй --filter-file из files/dnsproxy-extra-filter.txt, если файл положить на устройство
            // (adb push + run-as cp) — для живых проверок на тестовых доменах, не трогая ассет на 211 тыс. строк.
            if (ru.gidravpn.hydra.BuildConfig.DEBUG) extraFilterFile()?.let { args.addAll(listOf("--filter-file", it.absolutePath)); onLog("dnsproxy: дополнительный список ${it.name}") }
            // Debug-сборки: --verbose — dnsproxy пишет каждый запрос, его видно в логе приложения.
            if (ru.gidravpn.hydra.BuildConfig.DEBUG) args.add("--verbose")
            launch(args)
            if (!awaitReady(p)) {
                onLog("dnsproxy: не ответил за ${DnsProxyPolicy.READY_TIMEOUT_MS / 1000} с — фильтр отключён")
                lifecycle.failed(); publish(); kill()
            }
        } catch (t: Throwable) {
            onLog("dnsproxy: не запущен — ${t.message ?: t.javaClass.simpleName}")
            lifecycle.failed(); publish(); kill()
        }
    }

    private fun launch(args: List<String>) {
        val exe = File(ctx.applicationInfo.nativeLibraryDir, BINARY)
        check(exe.exists()) { "в сборке нет $BINARY — соберите его (scripts/build-dnsproxy-mobile.sh)" }
        lifecycle.starting(); publish()
        val lastLines = ArrayDeque<String>()
        val proc = ProcessBuilder(listOf(exe.path) + args)
            .directory(ctx.filesDir).redirectErrorStream(true)
            .apply { environment()["TMPDIR"] = ctx.cacheDir.path; environment()["HOME"] = ctx.filesDir.path }
            .start()
        process = proc
        thread(name = "dnsproxy-log", isDaemon = true) {
            runCatching {
                proc.inputStream.bufferedReader().forEachLine { line ->
                    synchronized(lastLines) { lastLines.addLast(line); if (lastLines.size > 6) lastLines.removeFirst() }
                    // Строка «filter files loaded … rules=N» — единственное, что стоит показывать пользователю
                    // (в debug-сборках в лог идут все строки — для диагностики на устройстве).
                    if ("filter files loaded" in line || ru.gidravpn.hydra.BuildConfig.DEBUG) onLog("dnsproxy: $line")
                }
            }
        }
        thread(name = "dnsproxy-wait", isDaemon = true) {
            val code = runCatching { proc.waitFor() }.getOrDefault(-1)
            if (running.get() && process === proc) onExit(args, code, synchronized(lastLines) { lastLines.joinToString(" | ") })
        }
        onLog("dnsproxy: запущен на 127.0.0.1:$currentPort, апстрим ${DnsProxyArgs.upstream(upstream) ?: "системный"}")
    }

    /** Процесс вышел, пока сайдкар считается нужным: перезапуск по политике либо FAILED. */
    private fun onExit(args: List<String>, code: Int, tail: String) {
        if (!running.get()) return
        publish()
        if (lifecycle.crashed()) {
            val delay = DnsProxyPolicy.restartDelay(lifecycle.crashes)
            onLog("dnsproxy: завершился (код $code), перезапуск ${lifecycle.crashes}/${DnsProxyPolicy.MAX_RESTARTS} через ${delay / 1000} с")
            publish()
            thread(name = "dnsproxy-restart", isDaemon = true) {
                Thread.sleep(delay)
                if (!running.get()) return@thread
                val p = currentPort ?: return@thread
                runCatching { launch(args); awaitReady(p) }
                    .onFailure { lifecycle.failed(); publish(); kill() }
                    .onSuccess { ok -> if (!ok) { lifecycle.failed(); publish(); kill() } }
            }
        } else {
            onLog("dnsproxy: перезапуски исчерпаны ($tail) — фильтр отключён до переподключения")
            publish()
        }
    }

    private fun awaitReady(port: Int): Boolean {
        val trace: (String) -> Unit = if (ru.gidravpn.hydra.BuildConfig.DEBUG) { { onLog("dnsproxy-проба: $it") } } else { {} }
        val ok = DnsProbe.await(port, System.currentTimeMillis() + DnsProxyPolicy.READY_TIMEOUT_MS, { process?.isAlive == true }, trace = trace)
        if (ok) {
            lifecycle.ready(); publish()
            onLog("dnsproxy: фильтр готов, правил — ${DnsProxyRuntime.rules}")
        }
        return ok
    }

    /** Файл списка во внутреннем каталоге; перечитывается при каждом старте (список обновляется только с приложением). */
    private fun writeFilterFile(): File {
        val text = ctx.assets.open(ru.gidravpn.hydra.data.model.AdGuardDnsFilter.ASSET).bufferedReader().use { it.readText() }
        val gen = DnsFilterFile.generate(text)
        val f = File(ctx.filesDir, FILTER_FILE_NAME)
        // Пишем рядом и переименовываем: dnsproxy может читать файл в момент перезапуска.
        val tmp = File(ctx.filesDir, "$FILTER_FILE_NAME.tmp")
        tmp.writeText(gen.text)
        check(tmp.renameTo(f)) { "не удалось записать $FILTER_FILE_NAME" }
        DnsProxyRuntime.rules = gen.domains
        onLog("dnsproxy: список — ${gen.domains} правил" + if (gen.skipped > 0) ", пропущено ${gen.skipped}" else "")
        filterFile = f
        return f
    }

    /** Debug-сборки: необязательный второй список (см. [start]); в release и без файла — null. */
    private fun extraFilterFile(): File? {
        if (!ru.gidravpn.hydra.BuildConfig.DEBUG) return null
        return File(ctx.filesDir, EXTRA_FILTER_FILE_NAME).takeIf { it.isFile && it.length() > 0 }
    }

    // Перечитывание списка по SIGUSR1 (есть в патче dnsproxy) здесь не нужно: список меняется только вместе
    // с приложением, а сайдкар пересоздаётся на каждом подключении. Пид дочернего процесса Android
    // публично не отдаёт (java.lang.Process без pid()), поэтому и не отправляем.

    override fun close() = stop()

    fun stop() {
        if (!running.getAndSet(false)) return
        kill()
        lifecycle.off(); publish()
        filterFile?.let { runCatching { it.delete() } }
        filterFile = null
    }

    private fun kill() {
        process?.let { p ->
            runCatching { p.destroy() }
            runCatching { if (p.isAlive) thread(isDaemon = true) { Thread.sleep(1_500); runCatching { if (p.isAlive) p.destroyForcibly() } } }
        }
        process = null
        currentPort = null
    }

    private fun publish() {
        DnsProxyRuntime.state = lifecycle.state
        DnsProxyRuntime.port = if (lifecycle.state == DnsProxyState.READY) currentPort else null
    }

    companion object {
        const val BINARY = "libdnsproxy.so"
        const val FILTER_FILE_NAME = "dnsproxy-filter.txt"
        const val EXTRA_FILTER_FILE_NAME = "dnsproxy-extra-filter.txt"

        /** Свободный порт на петле: занимаем и освобождаем — dnsproxy успеет привязаться первым (петля, свой UID). */
        // Резервируем именно IPv4-порт: dnsproxy слушает 127.0.0.1 (--listen), порт на ::1 ничего не гарантирует.
        fun freeLoopbackPort(): Int = ServerSocket(0, 1, InetAddress.getByName(DnsPackets.LOOPBACK_V4)).use { it.localPort }
    }
}
