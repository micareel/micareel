package com.lagradost.cloudstream4

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
private fun scrollbarStyle(): ScrollbarStyle = LocalScrollbarStyle.current.copy(
    minimalHeight = 40.dp,
    thickness = 10.dp,
    shape = RoundedCornerShape(5.dp),
    unhoverColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f),
    hoverColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
)

/** The bars hide themselves when everything fits on the screen. */
@Composable
internal fun BoxScope.VerticalBar(state: ScrollState) =
    VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp), style = scrollbarStyle())

/** [LazyColumn] with a scroll bar at the right edge. */
@Composable
internal fun ScrollColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(end = 16.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit,
) {
    Box(modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(), state = state, contentPadding = contentPadding,
            verticalArrangement = verticalArrangement, content = content,
        )
        VerticalScrollbar(
            rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp), style = scrollbarStyle(),
        )
    }
}

/** [LazyVerticalGrid] with a scroll bar at the right edge. */
@Composable
internal fun ScrollGrid(
    columns: GridCells,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    contentPadding: PaddingValues = PaddingValues(end = 16.dp, bottom = 16.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyGridScope.() -> Unit,
) {
    Box(modifier) {
        LazyVerticalGrid(
            columns = columns, modifier = Modifier.fillMaxWidth(), state = state, contentPadding = contentPadding,
            horizontalArrangement = horizontalArrangement, verticalArrangement = verticalArrangement, content = content,
        )
        VerticalScrollbar(
            rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp), style = scrollbarStyle(),
        )
    }
}

/** [LazyRow] with a scroll bar below, because an ordinary mouse wheel only moves up and down. */
@Composable
internal fun ScrollRow(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    content: LazyListScope.() -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LazyRow(
            state = state, horizontalArrangement = horizontalArrangement, verticalAlignment = verticalAlignment, content = content,
        )
        if (state.canScrollForward || state.canScrollBackward) {
            HorizontalScrollbar(rememberScrollbarAdapter(state), Modifier.fillMaxWidth(), style = scrollbarStyle())
        }
    }
}
