package ru.gidravpn.hydra.desktop.ui

import androidx.compose.runtime.Composable
import ru.gidravpn.hydra.desktop.AppController
import ru.gidravpn.hydra.desktop.UiState

/** В Hydra Lite («Мои серверы» отсутствуют): экран не открывается, заглушка нужна только для компиляции общего HydraApp. */
@Composable
fun MyServersScreen(c: AppController, ui: UiState) = Unit
