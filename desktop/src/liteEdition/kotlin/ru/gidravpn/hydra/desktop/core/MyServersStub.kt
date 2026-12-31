package ru.gidravpn.hydra.desktop.core

import kotlinx.coroutines.CoroutineScope

/** В Hydra Lite «Мои серверы» отсутствуют: менеджер не создаётся и не запускает фоновые задачи. */
class MyServersManagerStub

internal fun createMyServersManager(
    scope: CoroutineScope,
    servers: () -> List<ru.gidravpn.hydra.proservers.MyServer>,
    save: (List<ru.gidravpn.hydra.proservers.MyServer>) -> Unit,
    importConf: (String, String) -> Unit,
): MyServersManagerStub = MyServersManagerStub()
