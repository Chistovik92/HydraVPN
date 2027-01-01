package ru.gidravpn.hydra.desktop.core

import ru.gidravpn.hydra.i18n.t

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Пакетный движок обхода DPI (zapret2 `winws2`, 0.8.6; zapret `winws`, 0.8.6-b2): перехват на уровне пакетов. Своего
 * слушателя у него нет, поэтому это не [Sidecar] — готовность подтверждает строка [Zapret2Args.READY] в выводе, а иначе
 * процесс убирается и ошибкой считают хвост лога.
 *
 * Процесс — обычный дочерний, без своего Job: после открытия WinDivert winws2 сам понижает привилегии и сажает себя
 * в Job с UI-ограничениями (darkmagic.c `JobSandbox`), а процесс уже внутри чужого Job туда не попадёт
 * («Cannot init Windows sandbox»). Вывод обязательно вычитается: stdout/stderr блокирующие.
 */
internal class WinWs2Runner(
    private val exe: File,
    private val onLog: (String) -> Unit,
    /** Процесс, работавший после готовности, завершился сам (не через [stop]). Аргумент — хвост вывода. */
    private val onExit: (String) -> Unit,
    /** Имя в сообщениях: `winws2` или `winws`. */
    private val name: String = exe.nameWithoutExtension,
) {
    private val tailLock = Any()
    private val tail = ArrayDeque<String>()

    @Volatile private var process: Process? = null
    @Volatile private var ready = false
    @Volatile private var stopping = false

    /** Процесс запущен и подтвердил захват пакетов. */
    val running: Boolean get() = ready && process?.isAlive == true

    /**
     * Запускает и ждёт готовности не дольше [timeoutMs]. null — работает; иначе процесс уже остановлен,
     * а в тексте — причина (последние строки вывода).
     */
    fun start(args: List<String>, timeoutMs: Long = START_TIMEOUT_MS): String? {
        check(process == null || process?.isAlive == false) { t("sad1e415edf", "{0} уже запущен", name) }
        val p = try {
            // Рабочий каталог — папка движка: `--lua-init=@lua/…` и файлы фейков раскрываются относительно него.
            ProcessBuilder(listOf(exe.absolutePath) + args).redirectErrorStream(true)
                .directory(requireNotNull(exe.absoluteFile.parentFile)).start()
        } catch (e: IOException) {
            return t("se6dea1936a", "{0} не запущен: {1}", name, e.message ?: e)
        }
        synchronized(tailLock) { tail.clear() }
        ready = false
        stopping = false
        process = p
        thread(isDaemon = true, name = "$name-log") {
            try {
                // Сообщения движка — латиница; байты, которые не декодируются, читаются заменой, а не обрывают поток.
                p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        record(line)
                        if (line.contains(Zapret2Args.READY)) ready = true
                    }
                }
            } catch (_: IOException) {
                // Поток закрылся вместе с процессом.
            } finally {
                val code = runCatching { p.waitFor() }.getOrDefault(-1)
                val worked = ready
                ready = false
                if (worked && !stopping) onExit(t("s8e405ee6f2", "{0} завершился (код {1}). {2}", name, code, summary()))
            }
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!ready && p.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(25)
        if (ready && p.isAlive) return null
        val reason = if (p.isAlive) t("s1d9779a62a", "{0} не начал перехват за {1} с", name, timeoutMs / 1000) else t("s1204a9e7c9", "{0} не запустился", name)
        stopping = true   // ошибку выдаёт start, а не поток чтения
        kill(p)
        return "$reason. ${summary()}"
    }

    /** Останавливает процесс и ждёт подтверждения; true — процесса больше нет. */
    fun stop(): Boolean {
        val p = process ?: return true
        stopping = true
        val dead = kill(p)
        if (dead) process = null
        return dead
    }

    /** Последние строки вывода — для текста ошибки. */
    fun summary(): String = synchronized(tailLock) {
        tail.filter { it.isNotBlank() }.takeLast(4).joinToString(" | ") { it.trim().take(300) }
    }

    private fun record(line: String) {
        synchronized(tailLock) {
            tail.addLast(line)
            while (tail.size > TAIL_LINES) tail.removeFirst()
        }
        onLog(line.take(2000))
    }

    private fun kill(p: Process): Boolean {
        if (p.isAlive) {
            p.destroy()
            if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
            if (!p.waitFor(3, TimeUnit.SECONDS)) return false
        }
        return !p.isAlive
    }

    companion object {
        const val START_TIMEOUT_MS = 10_000L
        private const val TAIL_LINES = 200

        /**
         * Завершает все процессы, запущенные из [exe] (остаток прошлого запуска: Hydra не ведёт pid-файл winws2,
         * опознаёт по полному пути). true — ни одного не осталось. Нужны права администратора: остаток запущен от него.
         */
        fun killStale(exe: File): Boolean {
            val stale = ProcessHandle.allProcesses().filter { CoreRunner.isOwnedProcess(it, listOf(exe)) }.toList()
            stale.forEach { runCatching { it.destroyForcibly() } }
            val deadline = System.currentTimeMillis() + 5_000
            while (stale.any { it.isAlive } && System.currentTimeMillis() < deadline) Thread.sleep(100)
            return stale.none { it.isAlive }
        }
    }
}
