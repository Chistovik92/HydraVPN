package ru.gidravpn.hydra.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * Полоса прокрутки справа (0.8.6-b2): появляется плавно, только когда содержимое не помещается.
 * Внутри — список или колонка, привязанные к тому же состоянию прокрутки [state].
 */
@Composable
internal fun ScrollBox(modifier: Modifier = Modifier, state: LazyListState, content: @Composable BoxScope.() -> Unit) {
    ScrollBox(modifier, { state.canScrollForward || state.canScrollBackward }, { rememberScrollbarAdapter(state) }, content)
}

@Composable
internal fun ScrollBox(modifier: Modifier = Modifier, state: androidx.compose.foundation.ScrollState, content: @Composable BoxScope.() -> Unit) {
    ScrollBox(modifier, { state.canScrollForward || state.canScrollBackward }, { rememberScrollbarAdapter(state) }, content)
}

/** Колонка с прокруткой и полосой, которая появляется только при переполнении. */
@Composable
internal fun ScrollableColumn(
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = rememberScrollState()
    ScrollBox(modifier, state) {
        Column(Modifier.fillMaxSize().verticalScroll(state).then(contentModifier), verticalArrangement, horizontalAlignment, content)
    }
}

/** Список с полосой прокрутки, которая появляется только при переполнении. */
@Composable
internal fun ScrollLazyColumn(
    modifier: Modifier = Modifier,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit,
) {
    val state = rememberLazyListState()
    ScrollBox(modifier, state) {
        LazyColumn(modifier, state = state, verticalArrangement = verticalArrangement, content = content)
    }
}

@Composable
private fun ScrollBox(
    modifier: Modifier,
    visible: () -> Boolean,
    adapter: @Composable () -> ScrollbarAdapter,
    content: @Composable BoxScope.() -> Unit,
) {
    // Без propagateMinConstraints: иначе минимальные размеры блока достаются и полосе, и она закрашивает весь блок.
    Box(modifier) {
        content()
        // Цвет полосы — у темы: стандартная серая на тёмном фоне почти не видна.
        val ink = MaterialTheme.colorScheme.onSurface
        CompositionLocalProvider(LocalScrollbarStyle provides ScrollbarStyle(
            minimalHeight = 32.dp, thickness = 8.dp, shape = RoundedCornerShape(4.dp), hoverDurationMillis = 300,
            unhoverColor = ink.copy(alpha = 0.35f), hoverColor = ink.copy(alpha = 0.6f),
        )) {
        // Видимость читается на отрисовке (graphicsLayer): состояние «есть ли прокрутка» меняется при разметке,
        // и композиция об этом не всегда узнаёт (проверено на снимках через ImageComposeScene).
        VerticalScrollbar(
            adapter = adapter(), modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                .graphicsLayer { alpha = if (visible()) 1f else 0f },
        )
        }
    }
}
