package ru.gidravpn.hydra.desktop.core

import ru.gidravpn.hydra.i18n.tr
import ru.gidravpn.hydra.i18n.t

import ru.gidravpn.hydra.desktop.Os
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.desktop.packaging.LinuxNames
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Удаление Hydra с компьютера — «Щелчок» (0.8.6-a2). Вызывается из самого приложения (Настройки → О программе →
 * «Щелчок») и из ярлыка «Удалить Hydra» в меню приложений (`Hydra --uninstall`).
 *
 * Что именно удаляется, зависит от того, как Hydra попала на компьютер:
 *  - Windows, установщик MSI/EXE — штатное удаление Windows (`msiexec /x`): Hydra не может удалить работающий файл
 *    сама, поэтому запускает его и завершается;
 *  - Windows, portable-сборка — вспомогательный сценарий PowerShell ждёт выхода Hydra и стирает каталог программы;
 *  - Linux, DEB/RPM — пакетный менеджер (`pkexec`: apt-get / dnf / zypper); tar.gz и AppImage — каталог программы
 *    (образ AppImage) после выхода;
 *  - macOS — Hydra.app в Корзину через Finder (пароль администратора спросит сама система);
 *  - запуск из каталога сборки (gradle) — удалять нечего, об этом и говорится.
 * Данные пользователя (серверы, подписки, настройки, профили обхода DPI) лежат в [Platform.dataDir]. По умолчанию
 * они остаются; режим `--purge` ([PURGE_ARG], выбран в диалоге) стирает каталог данных после выхода Hydra.
 */
object Uninstall {
    const val ARG = "--uninstall"

    /** Удалить вместе с данными пользователя (`Hydra --uninstall --purge`). */
    const val PURGE_ARG = "--purge"

    /** Каталог программы: `<установка>/runtime` — это `java.home` у пакета jpackage. */
    fun appHome(): File? {
        val home = File(System.getProperty("java.home") ?: "").takeIf { it.name == "runtime" }?.parentFile ?: return null
        // Признак пакета jpackage, а не JDK разработчика: рядом лежит каталог app/ с программой.
        return home.takeIf { File(it, "app").isDirectory }
    }

    sealed class Plan {
        /** Короткое описание для окна. */
        abstract val summary: String
        /** true — удаление начинается только после выхода Hydra (свои работающие файлы не стереть). */
        abstract val afterExit: Boolean

        /** Выполняется, пока окно ещё открыто ([afterExit] == false). null — готово, иначе текст ошибки. */
        open fun runNow(): String? = null

        /** Запускается непосредственно перед завершением процесса ([afterExit] == true). null — запущено. */
        open fun runAfterExit(): String? = null

        object None : Plan() {
            override val summary = tr("se5346edd80")
            override val afterExit = false
        }

        internal class Immediate(override val summary: String, private val action: () -> String?) : Plan() {
            override val afterExit = false
            override fun runNow(): String? = action()
        }

        internal class Detached(override val summary: String, private val action: () -> String?) : Plan() {
            override val afterExit = true
            override fun runAfterExit(): String? = action()
        }
    }

    /** Каталог данных для режима «удалить вместе с данными»; null — удалять нечего. */
    fun dataDirToDelete(): File? = Platform.dataDir.takeIf { it.isDirectory }

    /**
     * «Удалить вместе с данными»: `sh` ждёт выхода Hydra (при выходе она ещё сохраняет настройки) и стирает
     * [Platform.dataDir]. Запускается перед завершением процесса, как и остальное удаление «после выхода».
     */
    internal fun purgeDataAfterExit(): String? {
        val dir = dataDirToDelete() ?: return null
        return deleteAfterExitPosix(dir.absolutePath)
    }

    fun plan(): Plan {
        val home = appHome()
        return when {
            Platform.os == Os.WINDOWS -> windows(home)
            Platform.os == Os.LINUX -> linux(home)
            Platform.os == Os.MACOS -> macos(home)
            else -> Plan.None
        }
    }

    // ------------------------------------------------------------------ Windows

    internal fun windows(home: File?): Plan {
        home ?: return Plan.None
        // Ошибка чтения реестра не означает «портативная сборка»: стирать каталог установленной программы нельзя.
        val code = runCatching { windowsProductCode(home) }.getOrElse { return failed(t("sf7a40a8b9e", "Не удалось узнать, как установлена {0} (реестр: {1}). ", Platform.appName, it.message ?: it) +
            t("s7fa40071ca", "Удалите {0} в «Параметры» → «Приложения».", Platform.appName)) }
        return if (code != null) {
            Plan.Detached(t("s047b4ea482", "Установленная {0} удаляется штатным средством Windows.", Platform.appName)) { startMsiExec(code) }
        } else {
            Plan.Detached(t("s6b21f0eb87", "Каталог программы стирается после выхода {0}.", Platform.appName)) { startDeleteAfterExitWindows(home) }
        }
    }

    internal fun failed(text: String): Plan = Plan.Immediate(text) { text }

    /** Код продукта Hydra в реестре: совпадение по каталогу установки, иначе по имени. Бросает, если реестр не прочитан. */
    internal fun windowsProductCode(home: File): String? = run {
        val script = "\$roots = @('HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*', " +
            "'HKLM:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*', " +
            "'HKLM:\\Software\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*'); " +
            "\$home_ = '${home.absolutePath.replace("'", "''").trimEnd('\\')}'; " +
            "Get-ItemProperty \$roots -ErrorAction SilentlyContinue | Where-Object { " +
            "(\$_.DisplayName -eq '${Platform.appName}') -or (\$_.InstallLocation -and \$home_.StartsWith(\$_.InstallLocation.TrimEnd('\\'))) } | " +
            "Select-Object -First 1 -ExpandProperty PSChildName"
        val out = runProcessBounded(30, "powershell", "-NoProfile", "-NonInteractive", "-Command", script)
        // Ненулевой код — реестр не прочитан; это не «программа не установлена».
        check(out.exitCode == 0) { t("s06c794f5c4", "код {0}", out.exitCode) }
        out.output.trim().lines().lastOrNull { it.isNotBlank() }?.trim()?.takeIf { it.isNotEmpty() }
    }

    internal fun startMsiExec(productCode: String): String? = startDetached(listOf("cmd.exe", "/c", "start", "", "msiexec.exe", "/x", productCode, "/passive", "/norestart"))

    /** PowerShell ждёт выхода процесса Hydra и стирает каталог: свои работающие exe и DLL Windows не отдаёт. */
    internal fun startDeleteAfterExitWindows(home: File): String? {
        val script = File(Platform.dataDir, "uninstall-after-exit.ps1")
        script.writeText(
            "\uFEFFparam([int]\$hydraPid, [string]\$dir)\n" +
                "while (Get-Process -Id \$hydraPid -ErrorAction SilentlyContinue) { Start-Sleep -Milliseconds 300 }\n" +
                "Remove-Item -LiteralPath \$dir -Recurse -Force -ErrorAction SilentlyContinue\n"
        )
        val pid = ProcessHandle.current().pid().toString()
        return startDetached(listOf("powershell", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
            "-File", script.absolutePath, "-hydraPid", pid, "-dir", home.absolutePath))
    }

    // ------------------------------------------------------------------ Linux

    internal fun linux(home: File?): Plan {
        val appImage = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        // Пакет DEB/RPM: программа лежит в /opt/hydra-vpn (jpackage: /opt/hydra-vpn/lib/runtime).
        return when {
            // 0.8.6-b2: пакет удаляется после выхода — при открытом окне apt/dnf стирают runtime самой Hydra,
            // и окно с распадом исчезало в первые секунды.
            home != null && home.absolutePath.replace('\\', '/').startsWith(LinuxNames.optRoot) ->
                Plan.Detached(t("s8d86367573", "Пакет {0} удаляется после закрытия окна (система попросит пароль).", LinuxNames.pkg)) { removeLinuxPackageAfterExit() }
            appImage != null -> Plan.Detached(t("sd926547253", "Образ {0}.appimage стирается после выхода.", Platform.launcherName)) { deleteAfterExitPosix(appImage.absolutePath) }
            home != null -> Plan.Detached(t("s6b21f0eb87", "Каталог программы стирается после выхода {0}.", Platform.appName)) { deleteAfterExitPosix(home.absolutePath) }
            else -> Plan.None
        }
    }

    internal fun linuxRemoveCommand(
        debian: Boolean = File("/etc/debian_version").exists(),
        dnf: Boolean = listOf("/usr/bin/dnf", "/bin/dnf").any { File(it).exists() },
        zypper: Boolean = listOf("/usr/bin/zypper", "/bin/zypper").any { File(it).exists() },
    ): String = removeCommand(debian = debian, dnf = dnf, zypper = zypper)

    /** Команда удаления по признакам системы (без обращения к диску — проверяется тестами на любой машине). */
    internal fun removeCommand(debian: Boolean, dnf: Boolean, zypper: Boolean, pkg: String = LinuxNames.pkg): String = when {
        debian -> "apt-get remove -y $pkg"
        dnf -> "dnf remove -y $pkg"
        zypper -> "zypper remove -y $pkg"
        // ALT Linux / Simply Linux: пакеты RPM, менеджер — apt-get (apt-rpm).
        else -> "apt-get remove -y $pkg"
    }

    /** `sh` ждёт выхода процесса Hydra, затем удаляет пакет через pkexec; результат — в `run/uninstall.log` каталога данных. */
    internal fun removeLinuxPackageAfterExit(): String? {
        val command = linuxRemoveCommand()
        val pkexec = listOf("/usr/bin/pkexec", "/bin/pkexec").firstOrNull { File(it).exists() }
            ?: return t("sd1b510a946", "Не найдено pkexec. Удалите пакет вручную: sudo {0}", command)
        val pid = ProcessHandle.current().pid().toString()
        val log = File(Platform.runDir, "uninstall.log").apply { parentFile?.mkdirs() }
        val q = { s: String -> "'" + s.replace("'", "'\\''") + "'" }
        val script = "while kill -0 $pid 2>/dev/null; do sleep 0.3; done; " +
            "echo \"pkexec $command\" > ${q(log.absolutePath)}; ${q(pkexec)} sh -c ${q(command)} >> ${q(log.absolutePath)} 2>&1; " +
            "echo \"exit=$?\" >> ${q(log.absolutePath)}"
        return startDetached(listOf("sh", "-c", script))
    }

    /** `sh` ждёт выхода процесса Hydra, затем стирает путь; работает и после закрытия самого окна. */
    internal fun deleteAfterExitPosix(path: String): String? {
        val pid = ProcessHandle.current().pid().toString()
        val quoted = "'" + path.replace("'", "'\\''") + "'"
        val script = "while kill -0 $pid 2>/dev/null; do sleep 0.3; done; rm -rf -- $quoted"
        return startDetached(listOf("sh", "-c", script))
    }

    // ------------------------------------------------------------------ macOS

    internal fun macos(home: File?): Plan {
        // <Hydra.app>/Contents/runtime → <Hydra.app>
        val bundle = home?.parentFile?.takeIf { it.name.endsWith(".app") } ?: return Plan.None
        return Plan.Immediate(t("see25eff8aa", "{0}.app перемещается в Корзину (пароль администратора спросит система).", Platform.launcherName)) { moveBundleToTrash(bundle) }
    }

    internal fun moveBundleToTrash(bundle: File): String? {
        val p = ProcessBuilder("osascript", "-e", "tell application \"Finder\" to delete POSIX file \"${bundle.absolutePath}\"")
            .redirectErrorStream(true).start()
        if (!p.waitFor(10, TimeUnit.MINUTES)) { p.destroyForcibly(); return tr("s2d97656b18") }
        if (p.exitValue() == 0) return null
        val text = p.inputStream.bufferedReader().use { it.readText() }.trim().take(200)
        return if (File(bundle, "Contents/MacOS").isDirectory) t("sdd04a36277", "Finder не удалила {0}.app: {1}", Platform.launcherName, text) else null
    }

    // ------------------------------------------------------ следы в учётной записи пользователя

    /**
     * Запуск удаления: автозапуск выключается, ярлыки пользователя (рабочий стол, локальное меню приложений)
     * убираются сразу — они указывали бы на удалённую программу. null — чисто.
     */
    internal fun forget(): String? {
        if (Autostart.available) runCatching { Autostart.set(false) }.onFailure { return t("s4458002916", "Не удалось выключить автозапуск: {0}", it.message ?: it) }
        return when (Platform.os) {
            Os.WINDOWS -> runPs(
                "\$sh = New-Object -ComObject WScript.Shell\n" +
                    "\$exe = '${(Platform.processExecutable ?: Platform.selfExecutable ?: "?").replace("'", "''")}'\n" +
                    "foreach (\$d in @([Environment]::GetFolderPath('Desktop'), [Environment]::GetFolderPath('Programs'))) {\n" +
                    "  if (-not (Test-Path \$d)) { continue }\n" +
                    "  Get-ChildItem -Path \$d -Filter *.lnk -Recurse -ErrorAction SilentlyContinue | ForEach-Object {\n" +
                    "    \$l = \$sh.CreateShortcut(\$_.FullName)\n" +
                    "    if (\$l.TargetPath -eq \$exe -or \$l.TargetPath -match '(?i)\\\\${Platform.launcherName}[^\\\\]*\\.exe\$') { Remove-Item -LiteralPath \$_.FullName -Force -ErrorAction SilentlyContinue }\n" +
                    "  }\n" +
                    "}\n"
            )?.let { t("s2c3a07ab68", "Ярлыки не удалось убрать: {0}", it) }
            Os.LINUX -> {
                val home = System.getProperty("user.home")
                val dataHome = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.local/share"
                val files = listOf(File("$dataHome/applications/${LinuxNames.desktop}"), File("$dataHome/applications/${LinuxNames.uninstallDesktop}")) +
                    listOf(File(home, "Desktop"), File(home, tr("s651d54bb32")), File(home, "桌面")).flatMap { d ->
                        d.listFiles { f -> f.extension == "desktop" && (f.name.startsWith(LinuxNames.pkg, ignoreCase = true) || f.name.startsWith("hydra-vpn", ignoreCase = true)) }?.toList().orEmpty()
                    }
                val failed = files.filter { it.exists() && !runCatching { it.delete() }.getOrDefault(false) }
                if (failed.isEmpty()) null else t("s92f6238247", "Не удалось убрать: {0}", failed.joinToString(", ") { it.name })
            }
            else -> null
        }
    }

    private fun runPs(script: String): String? = runCatching {
        val f = File(Platform.dataDir, "uninstall-forget.ps1")
        f.writeText("\uFEFF" + script)
        val out = runProcessBounded(60, "powershell", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", f.absolutePath)
        if (out.exitCode == 0) null else out.output.trim().take(200).ifEmpty { t("s06c794f5c4", "код {0}", out.exitCode) }
    }.getOrElse { it.message ?: it.toString() }.also { if (it != null) System.err.println("Hydra: uninstall: $it") }

    /**
     * Ярлык «Удалить Hydra» рядом с ярлыком Hydra (0.8.6-a2): Windows — `Удалить Hydra.lnk` в папке Hydra меню «Пуск»;
     * Linux — `hydra-vpn-uninstall.desktop` в меню приложений пользователя, если его нет в системном каталоге.
     * macOS — удаления из меню нет (Hydra.app перетаскивается в Корзину).
     */
    fun installLaunchers() {
        val exe = Platform.selfExecutable ?: return
        runCatching {
            when (Platform.os) {
                Os.WINDOWS -> runPs(
                    "\$exe = '${exe.replace("'", "''")}'\n" +
                        "\$dir = Join-Path ([Environment]::GetFolderPath('Programs')) '${Platform.appName}'\n" +
                        "if (-not (Test-Path \$dir)) { \$dir = [Environment]::GetFolderPath('Programs') }\n" +
                        t("s4491c259a7", "\${0} = Join-Path \${1} '${t("s000000000c", "Удалить {0}.lnk", Platform.appName)}'\\n", "lnk", "dir", Platform.appName) +
                        "\$sh = New-Object -ComObject WScript.Shell\n" +
                        "\$s = \$sh.CreateShortcut(\$lnk)\n" +
                        "if (\$s.TargetPath -ne \$exe -or \$s.Arguments -ne '$ARG') { \$s.TargetPath = \$exe; \$s.Arguments = '$ARG'; \$s.IconLocation = \"\$exe,0\"; \$s.Save() }\n"
                )
                Os.LINUX -> if (!File("/usr/share/applications/${LinuxNames.uninstallDesktop}").isFile) {
                    val f = File(
                        System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "${System.getProperty("user.home")}/.local/share",
                        "applications/${LinuxNames.uninstallDesktop}",
                    )
                    f.parentFile?.mkdirs()
                    f.writeText(
                        t("sed98292251", "[Desktop Entry]\\nType=Application\\nName=Удалить {0}\\nComment=Удалить {1} с этого компьютера\\n", Platform.appName, Platform.appName) +
                            "Exec=$exe $ARG\nIcon=${LinuxNames.icon}\nCategories=Network;\nTerminal=false\n"
                    )
                }
                else -> Unit
            }
        }.onFailure { System.err.println("Hydra: uninstall launcher: ${it.message}") }
    }

    /** Дочерний процесс переживает Hydra: стандартные выводы закрыты, ошибки чтения вывода не мешают. */
    private fun startDetached(command: List<String>): String? = runCatching {
        val p = ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        // Дать процессу подняться: если исполнитель не найден, ProcessBuilder бросит исключение выше.
        if (p.waitFor(400, TimeUnit.MILLISECONDS) && p.exitValue() != 0) t("scc2b4b8e9d", "Не удалось запустить удаление (код {0})", p.exitValue()) else null
    }.getOrElse { t("s137ea2cc3a", "Не удалось запустить удаление: {0}", it.message ?: it) }.also { if (it != null) System.err.println("Hydra: uninstall: $it") }
}
