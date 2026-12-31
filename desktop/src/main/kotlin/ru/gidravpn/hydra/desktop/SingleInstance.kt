package ru.gidravpn.hydra.desktop

import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock

/** Файловая блокировка в каталоге данных — один экземпляр на пользователя. */
internal object SingleInstance {
    private var channel: FileChannel? = null
    private var lock: FileLock? = null

    /** Ошибка open/lock для UI; null означает обычный конфликт с уже запущенным экземпляром. */
    var lastError: String? = null
        private set

    internal fun acquire(
        file: File = File(Platform.runDir, if (Platform.pro) "hydra.lock" else "hydralite.lock"),
        openChannel: (File) -> FileChannel = { RandomAccessFile(it, "rw").channel },
        tryLock: (FileChannel) -> FileLock? = { it.tryLock() },
        timeoutMs: Long = 60_000,
        sleep: (Long) -> Unit = { Thread.sleep(it) },
    ): Boolean {
        lastError = null
        var ch: FileChannel? = null
        return try {
            ch = openChannel(file)
            // Ожидание: при перезапуске от администратора старый экземпляр ещё останавливает ядра (до ~10 с, а с зависшей
            // внешней командой дольше), когда стартует новый. 15 с не хватало — новый выходил с «уже запущена», старый уже закрылся.
            var l = tryLock(ch)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (l == null && System.currentTimeMillis() < deadline) {
                sleep(200)
                l = tryLock(ch)
            }
            if (l == null) {
                ch.close()
                return false
            }
            channel = ch
            lock = l
            true
        } catch (e: Exception) {
            // Ни сбой открытия, ни сбой блокировки не разрешают запуск второго набора ядер.
            runCatching { ch?.close() }
            channel = null
            lock = null
            lastError = e.message?.takeIf { it.isNotBlank() } ?: e.toString()
            false
        }
    }

    fun acquire(deepLink: Boolean = false): Boolean = acquire(
        file = File(Platform.runDir, if (Platform.pro) "hydra.lock" else "hydralite.lock"),
        // hydra://-ссылку отдавать нечего ждать: её принимает давно работающий экземпляр. Ожидание оставлено
        // обычному запуску — оно нужно перезапуску от администратора (см. выше).
        timeoutMs = if (deepLink) 0 else RESTART_WAIT_MS,
    )

    private const val RESTART_WAIT_MS = 60_000L

    fun release() {
        runCatching { lock?.release() }
        runCatching { channel?.close() }
        lock = null
        channel = null
    }
}
