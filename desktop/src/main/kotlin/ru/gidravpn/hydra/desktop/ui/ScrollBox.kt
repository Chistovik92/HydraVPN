package ru.gidravpn.hydra.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/**
 * Полоса прокрутки справа (0.8.6-b2): появляется плавно, только когда содержимое не помещается.
 * Внутри — список или колонка, привязанные к тому же состоянию прокрутки [state].
 */
@Composable
internal fun ScrollBox(modifier: Modifier = Modifier, state: LazyListState, content: @Composable BoxScope.() -> Unit) {
    ScrollBox(modifier, state.canScrollForward || state.canScrollBackward, { rememberScrollbarAdapter(state) }, content)
}

@Composable
internal fun ScrollBox(modifier: Modifier = Modifier, state: ScrollState, content: @Composable BoxScope.() -> Unit) {
    ScrollBox(modifier, state.canScrollForward || state.canScrollBackward, { rememberScrollbarAdapter(state) }, content)
}

@Composable
private fun ScrollBox(
    modifier: Modifier,
    visible: Boolean,
    adapter: @Composable () -> ScrollbarAdapter,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier) {
        content()
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.CenterEnd)) {
            VerticalScrollbar(adapter = adapter(), modifier = Modifier.fillMaxHeight())
        }
    }
}
