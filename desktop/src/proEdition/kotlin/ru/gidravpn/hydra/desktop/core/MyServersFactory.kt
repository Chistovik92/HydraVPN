package ru.gidravpn.hydra.desktop.core

import kotlinx.coroutines.CoroutineScope
import ru.gidravpn.hydra.desktop.Platform
import ru.gidravpn.hydra.proservers.AwgBundleLoader
import ru.gidravpn.hydra.proservers.MemoryVault
import ru.gidravpn.hydra.proservers.MyServer
import ru.gidravpn.hydra.proservers.MyServersManager
import java.io.File

/** В Hydra Pro создаётся настоящий менеджер «Моих серверов». */
internal fun createMyServersManager(
    scope: CoroutineScope,
    servers: () -> List<MyServer>,
    save: (List<MyServer>) -> Unit,
    importConf: (String, String) -> Unit,
): MyServersManager = MyServersManager(
    scope,
    servers = servers,
    save = save,
    bundleFor = { arch ->
        System.getenv("HYDRA_AWG_BUNDLE")?.let { AwgBundleLoader.fromDir(arch, File(it)) }
            ?: AwgBundleLoader.download(Platform.version, arch)
    },
    vault = runCatching { DesktopVault.create(File(Platform.dataDir, "hydra.json").absoluteFile.parentFile) }
        .getOrElse { MemoryVault() },
    importConf = importConf,
)
