package ru.gidravpn.hydra.desktop.core

import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary
import ru.gidravpn.hydra.desktop.ConnectionMode
import ru.gidravpn.hydra.desktop.Os
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.Store
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread


/**
 * Клиент «исполняемый файл → локальный SOCKS5» (olcRTC, OpenFlux; 0.7.4). Запускается ДО sing-box: когда SOCKS5 готов
 * (клиент сначала устанавливает сессию с транспортом — это может занять десятки секунд), sing-box поднимается мостом
 * к нему. [secrets] — файлы с ключами, их удаляет [CoreRunner.stop].
 */
class Sidecar(
    val name: String,
    val exe: File,
    val args: List<String>,
    val socksPort: Int,
    val readyTimeoutMs: Long = 45_000,
    val secrets: List<File> = emptyList(),
    /** Проверка готовности вместо ожидания порта: `(порт, таймаут, жив ли процесс) -> готов` (клиент Slipstream, 0.8.6). */
    val readyCheck: ((Int, Long, () -> Boolean) -> Boolean)? = null,
    /** Какой журнал клиента показывать (null — строку не показывать); по умолчанию показывается всё. */
    val logLine: ((String) -> String?)? = null,
    /** Дополнительные переменные окружения процесса (0.8.7: клиент Slipstream — SLIPSTREAM_LISTEN_ADDRESS). */
    val env: Map<String, String> = emptyMap(),
)
/** Нужен перезапуск Hydra от имени администратора (TUN на Windows). */
class NeedsElevation : IllegalStateException("Режим TUN на Windows требует запуска Hydra от имени администратора")

/** PID сам по себе недостаточен для crash recovery: в pid-файле сохраняется и момент запуска конкретного процесса. */
internal data class ProcessLaunchIdentity(val pid: Long, val startMillis: Long?) {
    fun serialize(): String = "$pid ${startMillis?.toString() ?: "unknown"}"
}

internal fun parseProcessLaunchIdentity(text: String): ProcessLaunchIdentity? {
    val parts = text.trim().split(Regex("\\s+"))
    val pid = parts.firstOrNull()?.toLongOrNull() ?: return null
    val start = parts.getOrNull(1)?.toLongOrNull()
    return ProcessLaunchIdentity(pid, start)
}

/**
 * Процессы ядер. sing-box — всегда (tun/прокси, DNS, маршрутизация); Xray-core — когда
 * профиль обслуживает движок Xray: он поднимается первым как обычный процесс
 * пользователя (ему нужен только socks на 127.0.0.1), sing-box становится мостом к нему.
 *
 * Права sing-box для TUN:
 *  - Windows — сам Hydra запущен от администратора ([Elevation]), ядро наследует токен;
 *  - Linux — копия ядра в каталоге данных с capabilities (однократно через pkexec setcap);
 *  - macOS — ядро запускается от root через osascript (системный запрос пароля).
 * В режиме PROXY ядро всегда обычный процесс пользователя.
 *
 * Колбэки несут номер сеанса: выход ядра прошлого подключения не должен ронять текущее.
 */
internal interface CoreRuntime {
    val isAlive: Boolean
    val hasOwnedProcesses: Boolean
    val hasOwnedListeners: Boolean
    fun attachInProcess(c: AutoCloseable)
    fun start(session: Int, configJson: String, mode: ConnectionMode, xrayConfig: String?, xraySocksPort: Int, sidecar: Sidecar?, extraSidecars: List<Sidecar>)
    fun stop(): CoreRunner.StopResult
    fun abortStart()
}

internal class CoreRunner(
    private val onLog: (String) -> Unit,
    private val onExit: (session: Int, code: Int, core: String) -> Unit,
) : CoreRuntime {
    private interface Handle {
        val alive: Boolean
        fun stop()
    }

    /**
     * Полный результат teardown: ни одна ошибка cleanup не теряется, все шаги всё равно выполняются.
     * [staleOnly]: не удалась только проверка остатков прошлого запуска — ресурсы этого экземпляра закрыты.
     */
    data class StopResult(val failures: List<String>, val staleOnly: Boolean = false) {
        val isComplete: Boolean get() = failures.isEmpty()
        val errorMessage: String? get() = failures.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    @Volatile private var singBox: Handle? = null
    @Volatile private var xray: Handle? = null
    @Volatile private var sidecarSecrets: List<File> = emptyList()
    /** Переменные окружения для следующего запуска sidecar (0.8.7: SLIPSTREAM_LISTEN_ADDRESS); действует только внутри [spawn] этого sidecar. */
    @Volatile private var sidecarEnv: Map<String, String> = emptyMap()
    /** Дополнительные клиенты (0.7.13): ByeDPI и узлы маршрутизации на OpenFlux/olcRTC — каждому свой процесс и порт. */
    private val extra = mutableListOf<Handle>()

    /** Каждый запущенный этим экземпляром процесс (0.8.0-rc2): даже если ссылка на него потерялась при перезапусках, [stop] его добьёт. */
    /** Ссылки сохраняются до подтверждённой смерти, даже если singBox/xray уже очищены после сбоя stop. */
    private val ownedHandles = java.util.concurrent.ConcurrentHashMap.newKeySet<Handle>()

    private val spawned = java.util.concurrent.ConcurrentHashMap.newKeySet<Process>()

    /** Службы внутри самого Hydra (TG WS, 0.7.14): живут столько же, сколько ядра; остановка — в [stop]. */
    private val inProcess = mutableListOf<AutoCloseable>()
    @Synchronized override fun attachInProcess(c: AutoCloseable) { inProcess += c }

    /** Все запущенные ядра живы. */
    override val isAlive: Boolean get() = singBox?.alive == true && (xray == null || xray?.alive == true)

    /** Есть ли ещё живой процесс этого runner (включая root на macOS и остатки прежнего запуска по pid/path). */
    override val hasOwnedProcesses: Boolean get() = spawned.any { it.isAlive } || ownedHandles.any { it.alive }

    /** Неуспешно закрытый локальный слушатель остаётся в списке для повторного teardown. */
    @get:Synchronized override val hasOwnedListeners: Boolean get() = inProcess.isNotEmpty()

    @Synchronized
    override fun start(session: Int, configJson: String, mode: ConnectionMode, xrayConfig: String?, xraySocksPort: Int, sidecar: Sidecar?, extraSidecars: List<Sidecar>) {
        ownedHandles.removeIf { !it.alive }
        check(!hasOwnedProcesses) { "Прежнее ядро ещё не остановлено — повторите отключение" }
        aborting = false
        check(inProcess.all { it !is ru.gidravpn.hydra.data.tgws.TgWsProxy || it.running }) {
            "Локальный TG WS-прокси не запущен — подключение остановлено"
        }
        val core = Platform.bundledCore()
            ?: error("Не найдено ядро sing-box в пакете приложения — переустановите Hydra")
        val dir = Platform.runDir

        xray = null
        if (xrayConfig != null) {
            val xr = Platform.bundledXray()
                ?: error("Не найдено ядро Xray в пакете приложения — переустановите Hydra или выключите движок Xray")
            val xcfg = File(dir, "xray.json")
            Store.writePrivateAtomic(xcfg, xrayConfig)
            val h = spawn(session, "xray", listOf(xr.absolutePath, "run", "-c", xcfg.absolutePath), XRAY_PID, dir) { "[xray] $it" }
            xray = h
            // sing-box, стартовавший раньше Xray, первые соединения отдал бы в закрытый порт.
            if (!waitPort(xraySocksPort, h)) {
                failStart("Xray не запустился — подробности в журнале")
            }
        }

        if (sidecar != null) {
            val lastLine = java.util.concurrent.atomic.AtomicReference("")   // пишет поток журнала клиента
            sidecarEnv = sidecar.env
            val h = spawn(session, sidecar.name, listOf(sidecar.exe.absolutePath) + sidecar.args, SIDECAR_PID, dir) { line ->
                if (line.isNotBlank()) lastLine.set(line.trim())
                val l = if (sidecar.logLine != null) sidecar.logLine.invoke(line) else line
                l?.let { "[${sidecar.name}] $it" }
            }
            sidecarEnv = emptyMap()
            xray = h
            sidecarSecrets = sidecar.secrets
            // Клиент сначала устанавливает сессию с транспортом, и лишь потом открывает SOCKS5 — ждём долго.
            // 0.8.6: клиенту с [Sidecar.readyCheck] открытый порт ничего не говорит — проверяем сам туннель.
            // «Отключить» во время запуска прерывает ожидание сразу, как и в waitPort.
            val ready = sidecar.readyCheck?.invoke(sidecar.socksPort, sidecar.readyTimeoutMs) { h.alive && !aborting }
                ?: waitPort(sidecar.socksPort, h, sidecar.readyTimeoutMs)
            if (!ready) {
                // 0.7.10: причина — последней строкой самого клиента (ключ, комната, транспорт), а не только «не поднялся».
                val why = lastLine.get().takeIf { it.isNotEmpty() }?.let { ": ${it.take(200)}" } ?: " — проверьте параметры и журнал"
                failStart("${sidecar.name}: не подключился за ${sidecar.readyTimeoutMs / 1000} с$why")
            }
        }

        // Дополнительные клиенты — до sing-box: правила маршрутизации сразу могут вести в их порты.
        extraSidecars.forEachIndexed { i, sc ->
            val lastLine = java.util.concurrent.atomic.AtomicReference("")
            val h = spawn(session, sc.name, listOf(sc.exe.absolutePath) + sc.args, "sidecar-$i.pid", dir) {
                if (it.isNotBlank()) lastLine.set(it.trim())
                "[${sc.name}] $it"
            }
            extra += h
            sidecarSecrets = sidecarSecrets + sc.secrets
            if (!waitPort(sc.socksPort, h, sc.readyTimeoutMs)) {
                val why = lastLine.get().takeIf { it.isNotEmpty() }?.let { ": ${it.take(200)}" } ?: " — проверьте параметры и журнал"
                failStart("${sc.name}: не запустился за ${sc.readyTimeoutMs / 1000} с$why")
            }
        }

        val config = File(dir, "config.json")
        Store.writePrivateAtomic(config, configJson)
        val cmd = { bin: File -> listOf(bin.absolutePath, "run", "-c", config.absolutePath, "-D", dir.absolutePath) }
        try {
            singBox = when {
                mode == ConnectionMode.PROXY -> spawn(session, "sing-box", cmd(core), CORE_PID, dir)
                Platform.os == Os.WINDOWS -> {
                    if (!Elevation.isAdmin()) throw NeedsElevation()
                    spawn(session, "sing-box", cmd(core), CORE_PID, dir)
                }
                Platform.os == Os.LINUX -> spawn(session, "sing-box", cmd(LinuxCaps.prepare(core, onLog)), CORE_PID, dir)
                else -> startMacRoot(session, core, config, dir)
            }
        } catch (e: Exception) {
            val cleanup = cleanupError(stop())
            if (cleanup != null) throw IllegalStateException("${e.message ?: e}; отключение не завершено: $cleanup", e)
            throw e
        }
    }

    private fun cleanupError(result: StopResult): String? =
        result.errorMessage ?: if (hasOwnedProcesses || hasOwnedListeners) "owned-ресурс ещё жив" else null

    private fun failStart(message: String): Nothing {
        val cleanup = cleanupError(stop())
        error(if (cleanup == null) message else "$message; отключение не завершено: $cleanup")
    }

    /** Сначала sing-box (снимает маршруты tun), потом Xray. */
    @Synchronized
    override fun stop(): StopResult {
        // Ссылки очищаем заранее, но ownedHandles/spawned сохраняют живые процессы для повторной попытки.
        val sb = singBox; singBox = null
        val xr = xray; xray = null
        val extras = extra.toList(); extra.clear()
        val secrets = sidecarSecrets
        val processes = spawned.toList()
        val steps = mutableListOf<Pair<String, () -> Unit>>()
        steps += "сброс сети Hydra" to { AppNet.clear() }
        steps += "sing-box" to { sb?.stop() }
        steps += "Xray/клиент" to { xr?.stop() }
        extras.forEachIndexed { i, h -> steps += "дополнительный клиент ${i + 1}" to { h.stop() } }
        val listed = listOfNotNull(sb, xr) + extras
        // После неудачного stop поля выше уже пусты; ownedHandles сохраняет privileged/root handle для повтора.
        ownedHandles.filter { it !in listed }.forEachIndexed { i, h ->
            steps += "оставшийся owned-процесс ${i + 1}" to { h.stop() }
        }
        steps += "локальные сервисы" to {
            val result = stopInProcess()
            check(result.isComplete) { result.errorMessage ?: "неизвестная ошибка закрытия" }
        }
        secrets.forEach { f -> steps += "удаление ${f.name}" to {
            if (f.exists() && !f.delete()) error("файл не удалён")
            sidecarSecrets = sidecarSecrets - f
        } }
        listOf("config.json", "xray.json").forEach { name ->
            steps += "удаление $name" to { val f = File(Platform.runDir, name); if (f.exists() && !f.delete()) error("файл не удалён") }
        }
        steps += "owned-процессы" to {
            val result = stopSpawnedProcesses(processes)
            check(result.isComplete) { result.errorMessage ?: "неизвестная ошибка остановки" }
        }
        // Никакого mass-kill по пути: независимо запущенный экземпляр того же бинарника не принадлежит этому runner.        // Crash recovery допустим только по pid-файлу с подтверждённой per-launch identity.
        var staleFailed = false
        steps += "проверка stale PID" to {
            try { killStale() } catch (e: Exception) { staleFailed = true; throw e }
        }
        steps += "проверка завершения owned-процессов" to {
            verifyStopped(spawned.toList())
            val aliveHandles = ownedHandles.filter { it.alive }
            check(aliveHandles.isEmpty()) { "живые дескрипторы: ${aliveHandles.size}" }
        }
        val result = runCleanupSteps(steps)
        ownedHandles.removeIf { !it.alive }
        // Проверка stale PID даёт ровно одну запись об ошибке (killStale собирает все pid-файлы в один check).
        return result.copy(staleOnly = staleFailed && result.failures.size == 1)
    }

    /** Останавливает только owned in-process слушатели; незакрытые остаются зарегистрированными для retry. */
    @Synchronized
    internal fun stopInProcess(): StopResult {
        val services = inProcess.toList()
        return runCleanupSteps(services.mapIndexed { i, c -> "локальный сервис ${i + 1}" to {
            c.close()
            inProcess.remove(c)
        } })
    }

    /** Обычный teardown ограничен переданными дескрипторами; executable других процессов даже не перечисляется. */
    internal fun stopSpawnedProcesses(processes: Collection<Process>): StopResult = runCleanupSteps(processes.map { p ->
        "процесс PID ${p.pid()}" to { killTree(p); if (!p.isAlive) spawned.remove(p) }
    })

    /** «Отключить» во время запуска: ожидание готовности дочернего клиента (до 45 с) прерывается сразу, а не держит монитор. */
    @Volatile private var aborting = false
    override fun abortStart() { aborting = true }

    private fun waitPort(port: Int, h: Handle, timeoutMs: Long = 8000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!h.alive || aborting) return false
            val open = runCatching {
                Socket(Proxy.NO_PROXY).use { it.connect(InetSocketAddress("127.0.0.1", port), 300) }
            }.isSuccess
            if (open) return true
            Thread.sleep(100)
        }
        return false
    }

    companion object {
        private const val CORE_PID = "core.pid"
        private const val XRAY_PID = "xray.pid"
        private const val SIDECAR_PID = "sidecar.pid"
        private val EXTRA_SIDECAR_PID = Regex("sidecar-\\d+\\.pid")

        internal fun stalePidNames(dir: File): List<String> =
            listOf(CORE_PID, XRAY_PID, SIDECAR_PID) + dir.list().orEmpty().filter { EXTRA_SIDECAR_PID.matches(it) }.sorted()

        /**
         * На Windows дочерний процесс переживает падение родителя: ядро прошлого
         * запуска держало бы порты. Гасим его, если pid всё ещё принадлежит нашему ядру.
         */
        fun killStale() {
            val names = stalePidNames(Platform.runDir)
            val failures = mutableListOf<String>()
            names.forEach { name ->
                try { killStale(name) } catch (e: Exception) { failures += "$name: ${e.message ?: e}" }
            }
            // Остатки прошлого запуска, если Hydra упала: конфиги с паролями серверов и ключи клиентов узлов.
            try { cleanupStaleSecrets(Platform.runDir) } catch (e: Exception) { failures += "stale secrets: ${e.message ?: e}" }
            check(failures.isEmpty()) { failures.joinToString("; ") }
        }

        /** Остатки приватных конфигов после падения; имена других файлов в run-каталоге не затрагиваются. */
        fun cleanupStaleSecrets(dir: File) {
            val secrets = dir.listFiles()?.filter {
                it.name == "config.json" || it.name == "xray.json" ||
                    (it.name.startsWith("openflux-") && it.name.endsWith(".key")) ||
                    (it.name.startsWith("olcrtc-client-") && it.name.endsWith(".yaml")) ||
                    (it.name.startsWith("trusttunnel-") && (it.name.endsWith(".toml") || it.name.endsWith(".toml.tmp")))
            }.orEmpty()
            val result = cleanupSecretFiles(secrets)
            check(result.isComplete) { result.errorMessage ?: "неизвестная ошибка удаления stale secrets" }
        }

        /** Удаление приватных файлов — наблюдаемый cleanup-шаг: false от File.delete не теряется. */
        internal fun cleanupSecretFiles(files: List<File>): StopResult = runCleanupSteps(files.map { f ->
            "удаление ${f.name}" to { if (f.exists() && !f.delete()) error("файл не удалён") }
        })

        /** Завершает процесс вместе с потомками; успех означает фактическую смерть, а не отправку kill. */
        fun killTree(p: Process) {
            val h = p.toHandle()
            val descendants = mutableListOf<ProcessHandle>()
            h.descendants().forEach { descendants += it }
            descendants.forEach { d -> runCatching { d.destroyForcibly() } }
            if (h.isAlive) {
                h.destroy()
                p.waitFor(2, TimeUnit.SECONDS)
            }
            if (h.isAlive) {
                h.destroyForcibly()
                check(p.waitFor(3, TimeUnit.SECONDS) && !p.isAlive) { "PID ${p.pid()} не завершился после force kill" }
            }
            descendants.forEach { d ->
                if (d.isAlive) runCatching { d.onExit().get(3, TimeUnit.SECONDS) }
                check(!d.isAlive) { "Дочерний PID ${d.pid()} не завершился после force kill" }
            }
        }

        private fun stopHandle(h: ProcessHandle, expectedStartMillis: Long? = null) {
            if (!h.isAlive) return
            if (expectedStartMillis != null) check(hasStartIdentity(h, expectedStartMillis)) {
                "PID ${h.pid()} сменил start identity; kill не выполнялся"
            }
            h.destroy()
            if (!awaitExit(h, 2)) {
                if (expectedStartMillis != null) check(hasStartIdentity(h, expectedStartMillis)) {
                    "PID ${h.pid()} сменил start identity до force kill; SIGKILL не выполнялся"
                }
                h.destroyForcibly()
                check(awaitExit(h, 3)) { "PID ${h.pid()} не завершился после force kill" }
            }
        }

        private fun awaitExit(h: ProcessHandle, seconds: Long): Boolean {
            if (!h.isAlive) return true
            runCatching { h.onExit().get(seconds, TimeUnit.SECONDS) }
            return !h.isAlive
        }

        /** Сравнение идентичности процесса по полному пути, а не по короткому имени (PID мог уже занять другой core). */
        internal fun isOwnedProcess(handle: ProcessHandle, files: Collection<File>): Boolean {
            val paths = files.mapNotNull { runCatching { it.canonicalPath.lowercase() }.getOrNull() }.toSet()
            return paths.isNotEmpty() && handle.pid() != ProcessHandle.current().pid() &&
                handle.info().command().map { c -> runCatching { File(c).canonicalPath.lowercase() in paths }.getOrDefault(false) }.orElse(false)
        }

        /** Живой PID считается owned только вместе с совпадением полного executable: число могло достаться другому процессу. */
        internal fun isOwnedAliveProcess(pid: Long, core: File): Boolean =
            ProcessHandle.of(pid).map { it.isAlive && isOwnedProcess(it, listOf(core)) }.orElse(false)

        internal fun hasStartIdentity(handle: ProcessHandle, expectedStartMillis: Long): Boolean {
            if (!handle.isAlive) return false
            val start = handle.info().startInstant()
            return start.isPresent && start.get().toEpochMilli() == expectedStartMillis
        }

        internal fun verifyStopped(processes: Collection<Process>) {
            val alive = processes.filter { it.isAlive }
            check(alive.isEmpty()) { "Owned-процессы ещё живы: ${alive.joinToString { it.pid().toString() }}" }
        }

        internal fun runCleanupSteps(steps: List<Pair<String, () -> Unit>>): StopResult {
            val failures = mutableListOf<String>()
            steps.forEach { (label, step) ->
                try { step() } catch (e: Exception) {
                    failures += "$label: ${e.message?.takeIf { it.isNotBlank() } ?: e.toString()}"
                }
            }
            return StopResult(failures)
        }

        private fun ownCoreBinaries(): List<File> = listOfNotNull(
            Platform.bundledCore(), Platform.bundledXray(), Platform.bundledOpenFlux(),
            Platform.bundledOlcRtc(), Platform.bundledByeDpi(), Platform.bundledSpoofDpi(), Platform.bundledTrustTunnel(), Platform.bundledWdtt(), Platform.bundledSlipstream(),
            File(Platform.dataDir, "bin/sing-box").takeIf { it.isFile },
        )

        internal fun stopMacRootProcess(pid: Long, core: File, expectedStartMillis: Long? = null) {
            val initial = ProcessHandle.of(pid).orElse(null) ?: return
            if (!initial.isAlive) return
            check(isOwnedProcess(initial, listOf(core))) { "PID $pid не подтверждён как ${core.absolutePath}; kill не выполнялся" }
            check(expectedStartMillis != null && hasStartIdentity(initial, expectedStartMillis)) {
                "PID $pid имеет другую или неизвестную start identity; kill не выполнялся"
            }
            runOsascript("do shell script \"kill -TERM $pid\" with administrator privileges")
            if (awaitExit(initial, 5)) return

            // PID мог быть переиспользован: перед SIGKILL заново проверяем executable и per-launch identity.
            val current = ProcessHandle.of(pid).orElse(null) ?: return
            if (!current.isAlive) return
            check(isOwnedProcess(current, listOf(core))) { "PID $pid сменил executable до force kill; SIGKILL не выполнялся" }
            check(hasStartIdentity(current, expectedStartMillis)) {
                "PID $pid сменил start identity до force kill; SIGKILL не выполнялся"
            }
            runOsascript("do shell script \"kill -KILL $pid\" with administrator privileges")
            check(awaitExit(current, 3)) { "root sing-box PID $pid не завершился после SIGKILL" }
        }

        private fun removePidFile(pidFile: File, identity: ProcessLaunchIdentity) {
            runCatching {
                if (parseProcessLaunchIdentity(pidFile.readText()) == identity) pidFile.delete()
            }
        }

        private fun runOsascript(script: String): String {
            val result = runProcessBounded(120, "osascript", "-e", script)
            if (result.exitCode != 0) {
                error(if ("-128" in result.output) "Запрос прав администратора отменён" else result.output.trim())
            }
            return result.output
        }

        internal fun stopOwnedStaleProcess(
            pidName: String,
            pid: Long,
            handle: ProcessHandle,
            os: Os,
            core: File?,
            privileged: (Long, File) -> Unit,
            ordinary: (ProcessHandle) -> Unit,
        ) {
            if (os == Os.MACOS && pidName == CORE_PID) privileged(pid, core ?: error("sing-box не найден"))
            else ordinary(handle)
        }

        /** Единственный вход crash/stale recovery: любое несовпадение identity запрещает оба kill-пути. */
        internal fun stopVerifiedStaleProcess(
            pidName: String,
            identity: ProcessLaunchIdentity,
            handle: ProcessHandle,
            os: Os,
            core: File?,
            privileged: (Long, File) -> Unit,
            ordinary: (ProcessHandle) -> Unit,
        ) {
            val expectedStart = identity.startMillis
            check(handle.pid() == identity.pid && handle.isAlive) { "stale PID ${identity.pid} уже не существует" }
            check(isOwnedProcess(handle, listOfNotNull(core))) { "PID ${identity.pid} не совпадает с owned executable" }
            check(expectedStart != null && hasStartIdentity(handle, expectedStart)) {
                "PID ${identity.pid} имеет другую или неизвестную start identity; kill запрещён"
            }
            stopOwnedStaleProcess(pidName, identity.pid, handle, os, core, privileged, ordinary)
        }

        /**
         * Файл удаляется только после подтверждённой смерти, если PID уже не существует или доказуемо занят другим
         * процессом. Иной случай (повреждённая/чужая identity при том же моменте старта) оставляет запись для retry
         * и не вызывает ни один kill-путь.
         */
        internal fun recoverStaleProcess(
            pidName: String,
            pidFile: File,
            handle: ProcessHandle?,
            os: Os,
            core: File?,
            privileged: (Long, File) -> Unit,
            ordinary: (ProcessHandle) -> Unit,
        ) {
            if (!pidFile.exists()) return
            val identity = parseProcessLaunchIdentity(pidFile.readText())
                ?: error("$pidName: повреждённая launch identity; kill запрещён, запись сохранена")
            if (handle == null || !handle.isAlive) {
                check(!pidFile.exists() || pidFile.delete()) { "не удалось удалить завершённый $pidName" }
                return
            }
            // 0.8.5-rc1: PID уже занят другим процессом — записанный процесс завершился, убивать нечего. Раньше такая
            // запись оставалась «для retry», но retry не мог ей помочь: каждая проверка падала, и приложение больше
            // не подключалось, не отключалось и не выходило, пока чужой процесс не завершится сам.
            if (isReusedPid(handle, identity)) {
                check(!pidFile.exists() || pidFile.delete()) { "не удалось удалить устаревший $pidName" }
                return
            }
            stopVerifiedStaleProcess(pidName, identity, handle, os, core, privileged, ordinary)
            check(!handle.isAlive) { "PID ${identity.pid} ещё жив" }
            check(!pidFile.exists() || pidFile.delete()) { "не удалось удалить подтверждённо завершённый $pidName" }
        }

        /**
         * Доказательство на уровне ОС, что процесс из pid-файла уже не существует: этот PID принадлежит процессу с
         * другим моментом старта. Расхождение меньше [START_IDENTITY_TOLERANCE_MS] не считается доказательством:
         * Linux вычисляет момент старта от времени загрузки, которое может смещаться на секунды, и живое ядро прошлого
         * запуска не должно быть списано со счетов как «чужой PID». Для kill это сравнение не используется — там только
         * точное совпадение ([hasStartIdentity]).
         */
        internal fun isReusedPid(handle: ProcessHandle, identity: ProcessLaunchIdentity): Boolean {
            val recorded = identity.startMillis ?: return false
            val live = handle.info().startInstant().map { it.toEpochMilli() }.orElse(null) ?: return false
            return kotlin.math.abs(live - recorded) > START_IDENTITY_TOLERANCE_MS
        }

        private const val START_IDENTITY_TOLERANCE_MS = 5_000L

        private fun killStale(pidName: String) {
            val pidFile = File(Platform.runDir, pidName)
            if (!pidFile.exists()) return
            val identity = parseProcessLaunchIdentity(pidFile.readText())
                ?: error("$pidName: повреждённая launch identity; kill запрещён, запись сохранена")
            val h = ProcessHandle.of(identity.pid).orElse(null)
            val binaries = ownCoreBinaries()
            val executable = h?.takeIf { it.isAlive }?.let { handle ->
                binaries.firstOrNull { isOwnedProcess(handle, listOf(it)) }
            }
            recoverStaleProcess(
                pidName = pidName,
                pidFile = pidFile,
                handle = h,
                os = Platform.os,
                core = executable,
                privileged = { pid, exe -> stopMacRootProcess(pid, exe, identity.startMillis) },
                ordinary = { handle -> stopHandle(handle, identity.startMillis) },
            )
        }
    }

    private fun spawn(session: Int, name: String, cmd: List<String>, pidName: String, dir: File, tag: (String) -> String? = { it }): Handle {
        val pb = ProcessBuilder(cmd).redirectErrorStream(true).directory(dir)
        pb.environment().putAll(sidecarEnv)   // 0.8.7: окружение sidecar (SLIPSTREAM_LISTEN_ADDRESS), см. startSidecar
        // Своих geo-баз Xray не даём (маршрутизация — в sing-box), но ищет он их здесь.
        pb.environment()["XRAY_LOCATION_ASSET"] = dir.absolutePath
        val p = pb.start()
        spawned += p
        val start = p.toHandle().info().startInstant()
        val identity = ProcessLaunchIdentity(p.pid(), if (start.isPresent) start.get().toEpochMilli() else null)
        val pidFile = File(dir, pidName)
        try {
            Store.writePrivateAtomic(pidFile, identity.serialize())
        } catch (e: Exception) {
            val cleanup = runCatching {
                killTree(p)
                verifyStopped(listOf(p))
            }
            if (!p.isAlive) spawned.remove(p)
            if (cleanup.isFailure) {
                throw IllegalStateException("$pidName не записан и $name PID ${p.pid()} не остановлен: ${cleanup.exceptionOrNull()?.message}", e)
            }
            throw e
        }
        thread(isDaemon = true, name = "$name-log") {
            runCatching { p.inputStream.bufferedReader().forEachLine { tag(it)?.let(onLog) } }
            val code = runCatching { p.waitFor() }.getOrDefault(-1)
            removePidFile(pidFile, identity)
            spawned.remove(p)
            onExit(session, code, name)
        }
        val handle = object : Handle {
            override val alive get() = p.isAlive
            override fun stop() {
                if (!p.isAlive) return
                p.destroy()   // SIGTERM на Linux/macOS — sing-box снимает маршруты сам
                if (!p.waitFor(5, TimeUnit.SECONDS)) {
                    p.destroyForcibly()
                    check(p.waitFor(3, TimeUnit.SECONDS) && !p.isAlive) { "$name PID ${p.pid()} не завершился после force kill" }
                }
                check(!p.isAlive) { "$name PID ${p.pid()} ещё жив" }
            }
        }
        ownedHandles += handle
        return handle
    }

    /** macOS: root-процесс через osascript; лог — в файл, который читаем «хвостом». */
    private inner class MacRootHandle(
        val session: Int,
        val pid: Long,
        val startMillis: Long?,
        val log: File,
        val core: File,
        val pidFile: File,
    ) : Handle {
        @Volatile private var stopped = false
        override val alive: Boolean get() {
            if (stopped) return false
            // При mismatch executable/start identity живой PID остаётся неизвестным owned-риском:
            // stop() обязан завершиться fail-closed, а не признать ресурс исчезнувшим.
            return ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
        }

        init {
            thread(isDaemon = true, name = "sing-box-log") {
                var pos = 0L
                while (true) {
                    if (log.length() > pos) {
                        log.inputStream().use { s ->
                            s.skip(pos)
                            val bytes = s.readBytes()
                            pos += bytes.size
                            bytes.decodeToString().lines().filter { it.isNotBlank() }.forEach(onLog)
                        }
                    }
                    if (!alive) {
                        removePidFile(pidFile, ProcessLaunchIdentity(pid, startMillis))
                        onExit(session, 0, "sing-box")
                        break
                    }
                    Thread.sleep(500)
                }
            }
        }

        override fun stop() {
            if (stopped) return
            if (alive) {
                check(startMillis != null) { "root sing-box PID $pid не имеет start identity; kill запрещён" }
                stopMacRootProcess(pid, core, startMillis)
            }
            stopped = true   // только после фактического завершения; иначе повторный disconnect снова попробует kill
            removePidFile(pidFile, ProcessLaunchIdentity(pid, startMillis))
        }
    }

    private fun startMacRoot(session: Int, core: File, config: File, dir: File): Handle {
        val log = File(dir, "sing-box.log").apply { writeText(""); Platform.privateFile(this) }
        fun q(f: File) = "'" + f.absolutePath.replace("'", "'\\''") + "'"
        val shell = "${q(core)} run -c ${q(config)} -D ${q(dir)} > ${q(log)} 2>&1 & echo \$!"
        val out = runOsascript("do shell script \"${shell.replace("\\", "\\\\").replace("\"", "\\\"")}\" with administrator privileges")
        val pid = out.trim().toLongOrNull() ?: error("Не удалось запустить ядро с правами администратора: ${out.trim()}")
        val start = ProcessHandle.of(pid).flatMap { it.info().startInstant() }
        val identity = ProcessLaunchIdentity(pid, if (start.isPresent) start.get().toEpochMilli() else null)
        val pidFile = File(dir, CORE_PID)
        val handle = MacRootHandle(session, pid, identity.startMillis, log, core, pidFile)
        ownedHandles += handle
        try {
            Store.writePrivateAtomic(pidFile, identity.serialize())
        } catch (e: Exception) {
            val cleanup = runCatching { handle.stop() }
            if (cleanup.isFailure) {
                throw IllegalStateException("core.pid не записан и root sing-box PID $pid не остановлен: ${cleanup.exceptionOrNull()?.message}", e)
            }
            throw e
        }
        return handle
    }
}

/** Права администратора на Windows. */
object Elevation {
    @Suppress("FunctionName")
    private interface Shell32Admin : StdCallLibrary {
        fun IsUserAnAdmin(): Boolean
    }

    fun isAdmin(): Boolean = Platform.os == Os.WINDOWS && runCatching {
        Native.load("shell32", Shell32Admin::class.java).IsUserAnAdmin()
    }.getOrDefault(false)

    /** Результат [isAdmin] на время работы процесса (права не меняются), для интерфейса. */
    val admin: Boolean by lazy { isAdmin() }

    /**
     * Целиком Hydra перезапускается от администратора только в Windows. На Linux и macOS права нужны одному ядру
     * в режиме TUN и запрашиваются точечно (pkexec setcap, osascript); весь интерфейс под root сломал бы системный
     * прокси (gsettings не достучится до сессии пользователя) и оставил бы в каталоге данных файлы root.
     */
    val canRelaunch: Boolean get() = Platform.os == Os.WINDOWS

    /** Запускает эту же программу с запросом UAC. true — запрос ушёл, текущий экземпляр можно закрыть. */
    /** Аргумент нового экземпляра: подключиться сразу (прежнее соединение было активно). */
    const val RECONNECT_ARG = "--reconnect"

    fun relaunchAsAdmin(reconnect: Boolean = false): Boolean {
        if (!canRelaunch) return false
        return runCatching { relaunch(reconnect) }.getOrDefault(false)
    }

    private fun relaunch(reconnect: Boolean): Boolean {
        val info = ProcessHandle.current().info()
        // Classic (java -cp … по сценарию Hydra.vbs): повторно запускается сценарий, а не голая java без аргументов.
        val launcher = Platform.classicLauncher
        val cmd = if (launcher != null) "wscript.exe" else info.command().orElse(null) ?: return false
        val base = if (launcher != null) arrayOf(launcher.absolutePath) else info.arguments().orElse(emptyArray())
        val args = if (reconnect && RECONNECT_ARG !in base) base + RECONNECT_ARG else base
        fun ps(s: String) = "'" + s.replace("'", "''") + "'"
        val argList = if (args.isEmpty()) "" else " -ArgumentList " + args.joinToString(",") { ps(if (' ' in it) "\"$it\"" else it) }
        val script = "Start-Process -FilePath ${ps(cmd)}$argList -Verb RunAs"
        return runProcessBounded(60, "powershell", "-NoProfile", "-NonInteractive", "-Command", script).exitCode == 0
    }
}

/**
 * Linux: TUN и маршруты требуют CAP_NET_ADMIN. Вместо запуска ядра от root —
 * копия ядра в ~/.config/hydra/bin с file capabilities (ставятся один раз через
 * pkexec/polkit). Запись в файл сбрасывает capabilities, поэтому подменить копию
 * без повторного запроса пароля нельзя.
 */
private object LinuxCaps {
    private const val CAPS = "cap_net_admin,cap_net_raw,cap_net_bind_service+ep"

    fun prepare(bundled: File, log: (String) -> Unit): File {
        // Каталог только для владельца: копию с CAP_NET_ADMIN не запустят другие пользователи.
        val bin = File(Platform.dataDir, "bin").apply { mkdirs(); Platform.privateDir(this) }
        val copy = File(bin, "sing-box")
        if (!copy.isFile || copy.length() != bundled.length() || Files.mismatch(copy.toPath(), bundled.toPath()) != -1L) {
            bundled.copyTo(copy, overwrite = true)
            copy.setExecutable(true, true)
        }
        if (hasCaps(copy)) return copy

        val setcap = listOf("/usr/sbin/setcap", "/sbin/setcap", "/usr/bin/setcap").firstOrNull { File(it).canExecute() }
            ?: error("Не найден setcap (пакет libcap2-bin / libcap). Установите его или выполните:\nsudo setcap $CAPS ${copy.absolutePath}")
        val pkexec = listOf("/usr/bin/pkexec", "/bin/pkexec").firstOrNull { File(it).canExecute() }
            ?: error("Не найден pkexec (polkit). Выполните вручную:\nsudo $setcap $CAPS ${copy.absolutePath}")
        log("Hydra: запрашиваю права на TUN (pkexec setcap)…")
        val result = runProcessBounded(180, pkexec, setcap, CAPS, copy.absolutePath)
        check(result.exitCode == 0) {
            if (result.exitCode == 126) "Запрос прав отменён" else "setcap не удался: ${result.output.trim()}"
        }
        check(hasCaps(copy)) {
            "Capabilities не применились (раздел смонтирован с nosuid?). Выполните:\nsudo $setcap $CAPS ${copy.absolutePath}"
        }
        return copy
    }

    private fun hasCaps(f: File): Boolean {
        val getcap = listOf("/usr/sbin/getcap", "/sbin/getcap", "/usr/bin/getcap").firstOrNull { File(it).canExecute() } ?: return false
        val result = runCatching { runProcessBounded(10, getcap, f.absolutePath) }.getOrNull() ?: return false
        return "cap_net_admin" in result.output
    }
}
