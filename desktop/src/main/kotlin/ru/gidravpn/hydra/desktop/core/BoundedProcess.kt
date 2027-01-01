package ru.gidravpn.hydra.desktop.core

import ru.gidravpn.hydra.i18n.t

import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal data class BoundedProcessResult(val exitCode: Int, val output: String)

/**
 * Читает объединённый stdout/stderr асинхронно, поэтому открытый pipe не обходит таймаут процесса.
 * Reader остаётся daemon и после принудительного завершения ждётся лишь ограниченное время.
 */
internal fun awaitProcessBounded(process: Process, timeoutSec: Long, name: String): BoundedProcessResult {
    val output = StringBuilder()
    val reader = thread(isDaemon = true, name = "$name-output") {
        runCatching {
            process.inputStream.bufferedReader().forEachLine { line ->
                synchronized(output) { output.appendLine(line) }
            }
        }
    }
    if (!process.waitFor(timeoutSec, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        process.waitFor(3, TimeUnit.SECONDS)
        reader.join(1_000)
        error(t("s8d5fff263e", "{0}: превышено время ожидания", name))
    }
    reader.join(1_000)
    return BoundedProcessResult(process.exitValue(), synchronized(output) { output.toString() })
}

internal fun runProcessBounded(timeoutSec: Long, vararg command: String): BoundedProcessResult {
    val process = ProcessBuilder(*command).redirectErrorStream(true).start()
    return awaitProcessBounded(process, timeoutSec, command.first())
}
