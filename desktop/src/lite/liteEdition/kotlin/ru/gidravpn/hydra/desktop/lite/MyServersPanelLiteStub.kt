package ru.gidravpn.hydra.desktop.lite

import kotlinx.coroutines.CoroutineScope
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.UiState
import javax.swing.JPanel

/** Заглушка «Моих серверов» для Classic Lite: вкладка не создаётся и код панелей не компилируется. */
internal class MyServersPanelLiteStub(
    @Suppress("UNUSED_PARAMETER") c: AppController,
    @Suppress("UNUSED_PARAMETER") scope: CoroutineScope,
) : JPanel(), Renderable {
    override fun render(ui: UiState) = Unit
}

/** Имя класса совпадает с Pro-панелью, чтобы LiteWindow не зависел от издания. */
internal typealias MyServersPanel = MyServersPanelLiteStub
