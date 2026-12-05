package zed.rainxch.core.presentation.components.television

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import zed.rainxch.core.presentation.locals.LocalTelevisionLayout

@Composable
fun Modifier.televisionFocusArea(): Modifier {
    if (!LocalTelevisionLayout.current) return this
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { requester.requestFocus(FocusDirection.Enter) }
    }
    return focusRequester(requester).focusRestorer().focusGroup()
}
