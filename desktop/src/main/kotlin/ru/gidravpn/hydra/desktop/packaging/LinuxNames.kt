package ru.gidravpn.hydra.desktop.packaging

import ru.gidravpn.hydra.desktop.Platform

/** Имена системных пакетов, ярлыков и деинсталлятора для текущего издания. */
object LinuxNames {
    val pkg get() = Platform.pkgName
    val launcher get() = Platform.launcherName
    val desktop get() = "$pkg.desktop"
    val uninstallDesktop get() = "$pkg-uninstall.desktop"
    val icon get() = "$pkg.png"
    val optRoot get() = "/opt/$pkg"
    val exec get() = "$optRoot/bin/$launcher"
    val jpackageDesktop get() = "$pkg-$launcher.desktop"
    val jpackageIcon get() = "$launcher.png"
    val appName get() = Platform.appName
}
