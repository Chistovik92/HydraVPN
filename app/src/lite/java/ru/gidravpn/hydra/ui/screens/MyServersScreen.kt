package ru.gidravpn.hydra.ui.screens

import androidx.compose.runtime.Composable
import ru.gidravpn.hydra.ui.MainViewModel

/** В Hydra («Мои серверы» отсутствуют) экран не открывается; заглушка нужна только для компиляции общего HydraRoot. */
@Composable
fun MyServersScreen(vm: MainViewModel, onBack: () -> Unit) = Unit
