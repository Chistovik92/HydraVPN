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
    val CONNECTION: String get() = if (Platform.pro) "Hydra PPTP" else "Hydra Lite PPTP"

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
        disconnect(runCommand = { timeout: Long, cmd: List<String> -> run(timeout, *cmd.toTypedArray()) }, pause = Thread::sleep)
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

    internal fun disconnect(runCommand: (Long, List<String>) -> CommandResult, pause: (Long) -> Unit = Thread::sleep) {
        val failures = mutableListOf<String>()
        try {
            val out = runCommand(30, listOf("rasdial", CONNECTION, "/disconnect"))
            check(out.exitCode == 0) { rasError(out.text) }
        } catch (e: Exception) {
            failures += "PPTP RAS: ${e.message ?: e}"
        }

        // 0.8.6-a2: удаление идёт до трёх попыток, и результат подтверждается состоянием, а не кодом выхода.
        // Раньше одна неудача Remove-VpnConnection (код 1, пустой вывод — RASMan ещё снимал сессию после rasdial)
        // навсегда ставила приложение в «очистку прежнего запуска», хотя профиль к этому моменту мог уже исчезнуть.
        var removalError = ""
        try {
            var removed = false
            for (attempt in 0 until REMOVE_ATTEMPTS) {
                if (attempt > 0) pause(RETRY_PAUSE_MS)
                // Профиль мог исчезнуть между проверками; удалять уже нечего.
                if (!readConnectionState(runCommand).exists) { removed = true; break }
                val allUser = attempt == REMOVE_ATTEMPTS - 1
                // Последняя попытка — то же имя в общем phonebook (созданного запуском от администратора).
                val scope = if (allUser) " -AllUserConnection" else ""
                val script = "\$c = Get-VpnConnection -Name '$CONNECTION'$scope -ErrorAction SilentlyContinue; " +
                    "if (\$null -ne \$c) { Remove-VpnConnection -Name '$CONNECTION' -Force -ErrorAction Stop$scope }"
                val out = runCommand(15, listOf("powershell", "-NoProfile", "-NonInteractive", "-Command", script))
                removalError = if (out.exitCode != 0) out.text.trim().ifBlank { "Remove-VpnConnection завершился с кодом ${out.exitCode}" }
                else "Remove-VpnConnection вернул успех, а профиль остался"
                // Код выхода 0 — не доказательство: подтверждением служит только отсутствие профиля.
                if (out.exitCode == 0 && !readConnectionState(runCommand).exists) { removed = true; break }
            }
            if (!removed) failures += "удаление PPTP: $removalError"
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
        // Профиль подтверждённо отсутствует: ошибка самой команды удаления уже ничего не значит, повтор не нужен.
        // Ошибка rasdial не скрывается — сессия RAS могла остаться поднятой.
        if (state?.exists == false) {
            failures.removeIf { it.startsWith("удаление PPTP") }
            if (failures.isEmpty()) return
        }
        if (failures.isEmpty()) failures += "PPTP: RAS-подключение не удалено"
        throw IllegalStateException(failures.joinToString("; "))
    }

    private const val REMOVE_ATTEMPTS = 3
    private const val RETRY_PAUSE_MS = 800L

    /** Подключение всё ещё поднято (для слежения за обрывом). */
    fun isConnected(): Boolean = available && runCatching {
        readConnectionState { timeout, cmd -> run(timeout, *cmd.toTypedArray()) }.connected
    }.getOrDefault(false)

    private fun readConnectionState(runCommand: (Long, List<String>) -> CommandResult): ConnectionState {
        // Без Get-VpnConnection (Windows 7) подключения «Hydra PPTP» быть не может: Hydra создаёт его тем же модулем.
        // Без этой проверки каждая попытка прочитать состояние заканчивалась ошибкой «команда не найдена».
        val script = "if (-not (Get-Command Get-VpnConnection -ErrorAction SilentlyContinue)) { '$NO_VPN_CMDLETS'; exit 0 }; " +
            "\$c = Get-VpnConnection -Name '$CONNECTION' -ErrorAction SilentlyContinue; " +
            // Общий phonebook: подключение, созданное запуском от администратора.
            "if (\$null -eq \$c) { \$c = Get-VpnConnection -Name '$CONNECTION' -AllUserConnection -ErrorAction SilentlyContinue }; " +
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
