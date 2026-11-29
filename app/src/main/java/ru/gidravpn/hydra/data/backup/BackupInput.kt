package ru.gidravpn.hydra.data.backup

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Верхняя граница файла восстановления; проверяется до разбора и до записей в хранилища. */
private const val DEFAULT_MAX_BYTES = 8 * 1024 * 1024

/**
 * Читает не больше [maxBytes], делая ещё один контрольный байт только для
 * обнаружения превышения. Бесконечный SAF/InputStream не раздувает память.
 */
internal fun readBackupBytes(
    input: InputStream,
    maxBytes: Int = DEFAULT_MAX_BYTES,
): ByteArray {
    require(maxBytes >= 0) { "Лимит резервной копии не может быть отрицательным" }
    val out = ByteArrayOutputStream(minOf(maxBytes, 8 * 1024))
    val buffer = ByteArray(minOf(maxOf(maxBytes, 1), 8 * 1024))
    while (true) {
        val remaining = maxBytes - out.size()
        val requested = if (remaining >= buffer.size) buffer.size else remaining + 1
        val count = input.read(buffer, 0, requested)
        if (count < 0) return out.toByteArray()
        if (count == 0) continue
        if (count > remaining) throw BackupFormatException("Резервная копия слишком большая (больше $maxBytes байт)")
        out.write(buffer, 0, count)
    }
}
