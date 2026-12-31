package ru.gidravpn.hydra.desktop

import java.io.File

enum class Os { WINDOWS, LINUX, MACOS }

/** Всё, что зависит от ОС и места установки: каталоги данных, ядро, geo-базы. */
object Platform {

    val os: Os = System.getProperty("os.name").lowercase().let {
        when {
            "win" in it -> Os.WINDOWS
            "mac" in it || "darwin" in it -> Os.MACOS
            else -> Os.LINUX
        }
    }

    val version: String = System.getProperty("hydra.version") ?: "dev"

    /**
     * Архитектура процессора в терминах имён файлов релиза: x64, arm64, x86 (32-бит Intel/AMD), armv7 (32-бит ARM).
     * 32-битная JVM на 64-битной ОС даёт x86 — для неё ядра берутся 32-битные, как и сама Hydra.
     */
    val arch: String = archOf(System.getProperty("os.arch") ?: "")

    /** Classic — сборка на Swing для систем, где Compose не работает (32-бит, Windows 7); флаг ставит скрипт запуска. */
    val classic: Boolean = System.getProperty("hydra.classic") == "true"

    /** Издание: Pro (по умолчанию, полный клиент) или Lite (только клиент, без «Моих серверов» и панелей). */
    val pro: Boolean = System.getProperty("hydra.edition", "pro") != "lite"
    val lite: Boolean = !pro

    /** Отображаемое имя издания: Pro сохраняет «Hydra», Lite — «Hydra Lite». */
    val appName: String = if (pro) "Hydra" else "Hydra Lite"

    /** Имя каталога приложения в %APPDATA% и ~/Library/Application Support. */
    val appDir: String = if (pro) "Hydra" else "HydraLite"

    /** Имя системного пакета Linux и Linux-ярлыков. */
    val pkgName: String = if (pro) "hydra-vpn" else "hydra-vpn-lite"

    /** Схема глубоких ссылок в ОС (Windows-реестр, Linux .desktop, macOS Info.plist). */
    val urlScheme: String = if (pro) "hydra" else "hydralite"

    /** Bundle ID macOS и метка LaunchAgents. */
    val bundleId: String = if (pro) "ru.gidravpn.hydra" else "ru.gidravpn.hydralite"

    /** Имя исполняемого файла лаунчера jpackage. */
    val launcherName: String = if (pro) "Hydra" else "HydraLite"

    /** Имя TUN-интерфейса на Windows и Linux. */
    val tunName: String = if (pro) "Hydra" else "HydraLite"
    val tunNameLinux: String = if (pro) "hydra0" else "hydralite0"

    /** Имя VPN-подключения PPTP на Windows. */
    val pptpConnection: String = if (pro) "Hydra PPTP" else "Hydra Lite PPTP"

    fun archOf(osArch: String): String = when (osArch.lowercase()) {
        "aarch64", "arm64" -> "arm64"
        "arm", "armv7", "armv7l", "armv8l", "armhf", "aarch32" -> "armv7"
        "x86", "i386", "i486", "i586", "i686" -> "x86"
        else -> "x64"
    }

    /** Как устройство называется в боте при подключении: «Hydra Windows · имя-компьютера». */
    fun deviceName(): String {
        val host = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME") ?: ""
        val name = when (os) { Os.WINDOWS -> "Windows"; Os.MACOS -> "macOS"; Os.LINUX -> "Linux" }
        return ("$appName $name" + if (host.isNotEmpty()) " · $host" else "").take(40)
    }

    /** %APPDATA%\Hydra(HydraLite), ~/Library/Application Support/Hydra(HydraLite), $XDG_CONFIG_HOME/hydra(-lite). */
    val dataDir: File by lazy {
        val home = System.getProperty("user.home")
        val dir = when (os) {
            Os.WINDOWS -> File(System.getenv("APPDATA") ?: "$home\\AppData\\Roaming", appDir)
            Os.MACOS -> File(home, "Library/Application Support/$appDir")
            Os.LINUX -> File(System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.config", if (pro) "hydra" else "hydra-lite")
        }
        dir.apply { mkdirs(); privateDir(this) }
    }

    /** Конфиги с паролями, pid-файлы, лог ядра — каталог только для владельца. */
    val runDir: File get() = File(dataDir, "run").apply { mkdirs(); privateDir(this) }

    /** chmod 700 (Linux/macOS); на Windows %APPDATA% наследует ACL учётной записи. */
    fun privateDir(dir: File) {
        if (os == Os.WINDOWS) return
        runCatching {
            java.nio.file.Files.setPosixFilePermissions(dir.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
        }
    }

    /** Runtime-файлы (PID и журналы) не должны быть доступны другим пользователям ОС. */
    fun privateFile(file: File) {
        if (os == Os.WINDOWS) return
        runCatching {
            java.nio.file.Files.setPosixFilePermissions(file.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"))
        }
    }

    private fun privateBinDir(): File = File(dataDir, "bin").apply {
        mkdirs()
        privateDir(this)
    }

    /**
     * Каталог ресурсов пакета (Compose кладёт сюда common/ + <os>-<arch>/ из
     * build/hydra-app-resources). В `gradle run` — build/compose/tmp/.../resources.
     */
    private val resourcesDir: File? =
        System.getProperty("compose.application.resources.dir")?.let(::File)?.takeIf { it.isDirectory }

    private fun exe(name: String) = if (os == Os.WINDOWS) "$name.exe" else name

    /** Ядро sing-box из пакета; HYDRA_SING_BOX — ручное переопределение (разработка). */
    fun bundledCore(): File? = bundled("sing-box", "HYDRA_SING_BOX")

    /** Ядро Xray-core из пакета; HYDRA_XRAY — ручное переопределение (разработка). */
    fun bundledXray(): File? = bundled("xray", "HYDRA_XRAY")

    /** Клиент OpenFlux (готовый бинарь из релиза апстрима) и клиент olcRTC (собран из закреплённого коммита) — 0.7.4. */
    fun bundledOpenFlux(): File? = if (goClientsSupported) bundled("openflux", "HYDRA_OPENFLUX") else null
    fun bundledOlcRtc(): File? = if (goClientsSupported) bundled("olcrtc", "HYDRA_OLCRTC") else null
    /** Клиент WDTT (0.8.6, BETA): Go-бинарь upstream с патчем Hydra, только режим VK Teams. */
    fun bundledWdtt(): File? = if (goClientsSupported) bundled("wdtt", "HYDRA_WDTT") else null
    /** Клиент Slipstream (0.8.6): Linux x86_64/arm64 — готовый бинарь релиза апстрима; Windows x64 — сборка Hydra из
     *  исходников того же релиза (0.8.7, scripts/build-slipstream.sh). В остальных сборках файла нет. */
    fun bundledSlipstream(): File? = if (slipstreamBuiltFor(os)) bundled("slipstream-client", "HYDRA_SLIPSTREAM") else null
    /** dnsproxy (0.8.7): DNS-прокси AdGuard с патчем Hydra (--filter-file), «Полный фильтр». В Desktop пока ни один
     *  движок не выбирает этот режим (все идут через sing-box с rule_set) — бинарь лежит в пакете рядом с клиентами. */
    fun bundledDnsproxy(): File? = if (goClientsSupported) bundled("dnsproxy", "HYDRA_DNSPROXY") else null

    /**
     * Системы, в пакеты которых входит клиент Slipstream: Linux (готовые бинари релиза апстрима, x86_64 и arm64) и Windows
     * (x64, сборка из исходников того же релиза — scripts/build-slipstream.sh, downloadSlipstream/buildSlipstream в
     * desktop/build.gradle.kts). macOS: в пакете клиента нет.
     */
    internal fun slipstreamBuiltFor(os: Os): Boolean = os == Os.LINUX || os == Os.WINDOWS

    /** Движок обхода DPI: ByeDPI (`ciadpi`, MIT, 0.7.13) или SpoofDPI (Apache-2.0, 0.8.6); готовый бинарь релиза или сборка из исходников метки. */
    fun bundledByeDpi(): File? = bundled("ciadpi", "HYDRA_BYEDPI")
    fun bundledSpoofDpi(): File? = if (goClientsSupported) bundled("spoofdpi", "HYDRA_SPOOFDPI") else null
    fun bundledDpi(engine: ru.gidravpn.hydra.data.dpi.DpiEngine): File? = if (engine == ru.gidravpn.hydra.data.dpi.DpiEngine.SPOOFDPI) bundledSpoofDpi() else bundledByeDpi()

    /** TrustTunnelClient v1.3.0 (`trusttunnel_client` в архиве → `trusttunnel` в пакете, Apache-2.0). */
    fun bundledTrustTunnel(): File? = bundled("trusttunnel", "HYDRA_TRUSTTUNNEL")

    /**
     * zapret2 (`winws2`, MIT, 0.8.6): перехват на уровне пакетов, лежит в `zapret2/` вместе со своими DLL, драйвером
     * и `lua/`. В архиве релиза WinDivert 2.2.2 — на Windows 7/8.1 он не работает (там нужна 2.2.0), поэтому только
     * Windows 10+. Бинари есть лишь для x64 и x86. Без переопределения через переменную: файл исполняется с правами администратора.
     */
    fun bundledWinWs2(): File? = bundledWinWs(ru.gidravpn.hydra.desktop.core.ZapretEngine.ZAPRET2)

    /**
     * Пакетный движок (0.8.6-b2): zapret2 — `zapret2/winws2.exe`, zapret — `zapret/winws.exe`; лежат в своём каталоге
     * вместе с cygwin1.dll, WinDivert и (у zapret2) `lua/`. В обоих архивах WinDivert 2.2.2 — на Windows 7/8.1 он не
     * работает, поэтому только Windows 10+. Без переопределения через переменную: файл исполняется с правами администратора.
     */
    fun bundledWinWs(engine: ru.gidravpn.hydra.desktop.core.ZapretEngine): File? {
        if (os != Os.WINDOWS) return null
        val major = System.getProperty("os.version").orEmpty().split('.').mapNotNull { it.toIntOrNull() }.firstOrNull() ?: 10
        if (major < 10) return null
        val file = exe(engine.exe)
        val core = resourcesDir?.let { File(it, "${engine.dir}/$file") }?.takeIf { it.isFile } ?: return null
        // Копировать его нельзя: cygwin1.dll и WinDivert.dll ищутся рядом с исполняемым файлом.
        return core.takeIf { it.canExecute() || it.setExecutable(true) }
    }

    /** Скачанные geo-базы (0.7.13): имеют приоритет над вшитыми из [geoDir]. */
    val geoStore: ru.gidravpn.hydra.data.geo.GeoStore by lazy { ru.gidravpn.hydra.data.geo.GeoStore(File(dataDir, "geo")) }

    /**
     * Клиенты olcRTC и OpenFlux собраны современным Go, а он не поддерживает Windows 7 / 8.0 (нужна 8.1+ — NT 6.3).
     * В Hydra Classic для Windows они лежат в архиве (тот же архив и для Windows 10 x86), но на старой системе не предлагаются (0.7.10).
     */
    val goClientsSupported: Boolean by lazy {
        if (os != Os.WINDOWS) return@lazy true
        val v = System.getProperty("os.version").orEmpty().split('.').mapNotNull { it.toIntOrNull() }
        val major = v.getOrNull(0) ?: 10
        val minor = v.getOrNull(1) ?: 0
        major > 6 || (major == 6 && minor >= 3)
    }

    private fun bundled(name: String, env: String): File? {
        // Переопределение через переменную — только для разработки: при запуске от администратора подмена исполняемого файла недопустима.
        if (!ru.gidravpn.hydra.desktop.core.Elevation.admin) System.getenv(env)?.let { File(it) }?.takeIf { it.isFile }?.let { return it }
        val file = exe(name)
        val core = resourcesDir?.let { File(it, file) }?.takeIf { it.isFile } ?: return null
        if (os == Os.WINDOWS || core.canExecute() || core.setExecutable(true)) return core
        // Пакет без бита исполнения на read-only носителе (AppImage/DMG): копия в каталог данных.
        val bin = privateBinDir()
        val copy = File(bin, file)
        if (!copy.isFile || copy.length() != core.length()) core.copyTo(copy, overwrite = true)
        copy.setExecutable(true, true)
        return copy
    }

    /** Настоящий исполняемый файл процесса: лаунчер jpackage, а в `gradle run` и в Classic — java. */
    val processExecutable: String? by lazy { ProcessHandle.current().info().command().orElse(null) }

    /** Classic: сценарий запуска (Hydra.vbs / hydra.sh) — его передаёт скрипт запуска; по нему Hydra перезапускает сама себя. */
    val classicLauncher: File? = System.getProperty("hydra.launcher")?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { classic && it.isFile }

    /** Путь к тому, чем Hydra запускается: лаунчер jpackage, сценарий Classic или java в `gradle run`. */
    val selfExecutable: String? by lazy { classicLauncher?.absolutePath ?: processExecutable }

    /** Каталог с geoip/ и geosite/ (*.srs); null — баз нет, geo-маршрутизация недоступна. */
    fun geoDir(): File? {
        System.getProperty("hydra.geoDir")?.let(::File)?.takeIf { File(it, "geoip").isDirectory }?.let { return it }
        return resourcesDir?.let { File(it, "geo") }?.takeIf { File(it, "geoip").isDirectory }
    }
}
