package ru.gidravpn.hydra.desktop.core

import org.json.JSONObject
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.desktop.Os
import ru.gidravpn.hydra.desktop.Platform

/**
 * PPTP на Windows через встроенный клиент RAS (0.7.19): Hydra создаёт VPN-подключение «Hydra PPTP» (`Add-VpnConnection`),
 * поднимает его `rasdial` и снимает при отключении. GRE обрабатывает сама Windows - raw-сокеты Hydra не нужны.
 *
 * Ограничения: это системное VPN-подключение, весь трафик ОС идёт через него, правила маршрутизации и ядра Hydra не
 * участвуют. Пароль передаётся `rasdial` аргументом - его на мгновение видят другие процессы того же пользователя.
 * PPTP небезопасен (MS-CHAPv2, MPPE/RC4); шифрование «Required» - соединение без него не поднимется.
 * На Linux и macOS встроенного клиента нет (macOS убрала PPTP в 10.12), поэтому [available] только для Windows.
 */
object WindowsPptp {
    const val CONNECTION = "Hydra PPTP"

    /** Ответ скрипта состояния в системе без командлетов VPN (Windows 7): подключения Hydra там быть не может. */
    private const val NO_VPN_CMDLETS = "NoVpnCmdlets"

    val available: Boolean get() = Platform.os == Os.WINDOWS

    @Volatile var active = false
        private set

    internal data class CommandResult(val exitCode: Int, val text: String)
    private data class ConnectionState(val exists: Boolean, val connected: Boolean)

    /** Создаёт подключение и поднимает его. Ошибка - понятный текст для интерфейса. */
    fun connect(p: ServerProfile): Result<Unit> = runCatching {
        check(available) { "PPTP на ПК поддержан только в Windows (встроенный клиент RAS)" }
        val extra = runCatching { JSONObject(p.extra) }.getOrDefault(JSONObject())
        val user = extra.optString("username")
        check(user.isNotBlank() && p.uuidOrPassword.isNotBlank()) { "PPTP: нужны имя и пароль (pptp://user:pass@host)" }
        val level = if (extra.optString("mppe").equals("off", true)) "Optional" else "Required"
        val server = p.address.takeIf { it.matches(Regex("^[A-Za-z0-9.:-]{1,253}$")) } ?: error("PPTP: недопустимый адрес сервера")

        // Старое подключение с тем же именем заменяется: параметры могут измениться.
        run(15, "powershell", "-NoProfile", "-NonInteractive", "-Command",
            "Remove-VpnConnection -Name '$CONNECTION' -Force -ErrorAction SilentlyContinue; " +
                "Add-VpnConnection -Name '$CONNECTION' -ServerAddress '$server' -TunnelType Pptp -EncryptionLevel $level " +
                "-AuthenticationMethod MSChapv2 -RememberCredential:\$false -Force")
        val out = run(60, "rasdial", CONNECTION, user, p.uuidOrPassword)
        check(out.exitCode == 0) { "PPTP: ${rasError(out.text)}" }
        active = true
    }

    /**
     * Разрывает подключение и удаляет его (пароль нигде не остаётся). Обе операции выполняются независимо,
     * а любая ошибка доступна AppController для fail-closed retry. [active] снимается только после подтверждённого удаления.
     */
    fun disconnect() {
        if (!available) return
        disconnect { timeout, cmd -> run(timeout, *cmd.toTypedArray()) }
    }

    /**
     * Очистка после прежнего запуска (0.8.5-rc1): сначала — состояние. Если RAS-подключения нет (Hydra с ним не
     * работала, профиль уже удалён либо в системе нет командлетов VPN), rasdial и Remove-VpnConnection не нужны.
     * Раньше при старте всегда выполнялись все три команды, и любая их ошибка — например, PowerShell не успел
     * запуститься за отведённые секунды — выводила приложение в «очистку прежнего запуска» с советом перезапуститься
     * от администратора, хотя PPTP пользователь не использовал. Не прочитанное состояние доказательством не считается:
     * тогда выполняется полный [disconnect].
     */
    fun cleanupAfterPreviousRun() {
        if (!available) return
        cleanupAfterPreviousRun({ timeout, cmd -> run(timeout, *cmd.toTypedArray()) }) { disconnect() }
    }

    internal fun cleanupAfterPreviousRun(runCommand: (Long, List<String>) -> CommandResult, full: () -> Unit) {
        // Первый запуск PowerShell после загрузки системы бывает дольше таймаута проверки — одна повторная попытка.
        val state = runCatching { readConnectionState(runCommand) }
            .recoverCatching { readConnectionState(runCommand) }
            .getOrNull()
        if (state != null && !state.exists) {
            active = false
            return
        }
        full()
    }

    internal fun disconnect(runCommand: (Long, List<String>) -> CommandResult) {
        val failures = mutableListOf<String>()
        try {
            val out = runCommand(30, listOf("rasdial", CONNECTION, "/disconnect"))
            check(out.exitCode == 0) { rasError(out.text) }
        } catch (e: Exception) {
            failures += "PPTP RAS: ${e.message ?: e}"
        }
        try {
            // Отсутствие профиля идемпотентно, но ошибка самого удаления уже не скрывается SilentlyContinue.
            val script = "\$c = Get-VpnConnection -Name '$CONNECTION' -ErrorAction SilentlyContinue; " +
                "if (\$null -ne \$c) { Remove-VpnConnection -Name '$CONNECTION' -Force -ErrorAction Stop }"
            val out = runCommand(15, listOf("powershell", "-NoProfile", "-NonInteractive", "-Command", script))
            check(out.exitCode == 0) { out.text.trim().ifBlank { "Remove-VpnConnection завершился с кодом ${out.exitCode}" } }
        } catch (e: Exception) {
            failures += "удаление PPTP: ${e.message ?: e}"
        }

        val state = try {
            readConnectionState(runCommand)
        } catch (e: Exception) {
            failures += "проверка PPTP: ${e.message ?: e}"
            null
        }
        // Unknown и существующий профиль требуют повтора; только Absent доказывает, что owned RAS-ресурса больше нет.
        active = state?.exists != false
        if (state?.exists == true && failures.isEmpty()) failures += "PPTP: RAS-подключение не удалено"
        if (failures.isNotEmpty()) throw IllegalStateException(failures.joinToString("; "))
    }

    /** Подключение всё ещё поднято (для слежения за обрывом). */
    fun isConnected(): Boolean = available && runCatching {
        readConnectionState { timeout, cmd -> run(timeout, *cmd.toTypedArray()) }.connected
    }.getOrDefault(false)

    private fun readConnectionState(runCommand: (Long, List<String>) -> CommandResult): ConnectionState {
        // Без Get-VpnConnection (Windows 7) подключения «Hydra PPTP» быть не может: Hydra создаёт его тем же модулем.
        // Без этой проверки каждая попытка прочитать состояние заканчивалась ошибкой «команда не найдена».
        val script = "if (-not (Get-Command Get-VpnConnection -ErrorAction SilentlyContinue)) { '$NO_VPN_CMDLETS'; exit 0 }; " +
            "\$c = Get-VpnConnection -Name '$CONNECTION' -ErrorAction SilentlyContinue; " +
            "if (\$null -eq \$c) { 'Absent' } else { [string]\$c.ConnectionStatus }"
        val out = runCommand(10, listOf("powershell", "-NoProfile", "-NonInteractive", "-Command", script))
        check(out.exitCode == 0) { out.text.trim().ifBlank { "Get-VpnConnection завершился с кодом ${out.exitCode}" } }
        val status = out.text.trim().lines().lastOrNull { it.isNotBlank() }?.trim().orEmpty()
        val absent = status.equals("Absent", ignoreCase = true) || status.equals(NO_VPN_CMDLETS, ignoreCase = true)
        return ConnectionState(exists = !absent, connected = status.equals("Connected", ignoreCase = true))
    }

    private fun run(timeoutSec: Long, vararg cmd: String): CommandResult {
        val result = runProcessBounded(timeoutSec, *cmd)
        return CommandResult(result.exitCode, result.output)
    }

    /** Коды RAS, которые встречаются чаще всего. */
    private fun rasError(text: String): String {
        val code = Regex("\\b(\\d{3,4})\\b").find(text)?.groupValues?.get(1)?.toIntOrNull()
        return when (code) {
            691 -> "сервер отклонил имя или пароль (ошибка 691)"
            800 -> "не удалось связаться с сервером PPTP (ошибка 800): порт 1723 или GRE заблокированы"
            619 -> "порт закрыт (ошибка 619): часто блокируется GRE (протокол 47) у провайдера или роутера"
            741, 742 -> "сервер не поддерживает требуемое шифрование (ошибка $code)"
            else -> text.trim().lines().lastOrNull { it.isNotBlank() }?.take(200) ?: "ошибка rasdial"
        }
    }
}
