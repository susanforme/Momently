package app.momently

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal expect fun Modifier.platformScrollbar(state: ScrollableState, vertical: Boolean): Modifier

@Composable
internal fun Modifier.stitchVerticalScroll(state: ScrollState) =
    platformScrollbar(state, vertical = true).verticalScroll(state)

@Composable
internal fun Modifier.stitchHorizontalScroll(state: ScrollState) =
    platformScrollbar(state, vertical = false).horizontalScroll(state)

@Composable
internal fun StitchLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(modifier.platformScrollbar(state, vertical = true), state, contentPadding,
        verticalArrangement = verticalArrangement, content = content)
}

@Composable
internal fun StitchLazyRow(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    content: LazyListScope.() -> Unit,
) {
    LazyRow(modifier.platformScrollbar(state, vertical = false), state,
        horizontalArrangement = horizontalArrangement, content = content)
}

@Composable
internal fun StitchLazyVerticalGrid(
    columns: GridCells,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    content: LazyGridScope.() -> Unit,
) {
    LazyVerticalGrid(columns, modifier.platformScrollbar(state, vertical = true), state, contentPadding,
        verticalArrangement = verticalArrangement, horizontalArrangement = horizontalArrangement, content = content)
}
