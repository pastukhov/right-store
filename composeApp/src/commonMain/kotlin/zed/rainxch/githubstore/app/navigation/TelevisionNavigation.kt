package zed.rainxch.githubstore.app.navigation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import zed.rainxch.core.presentation.components.icon.KomiIcon
import zed.rainxch.core.presentation.components.text.KomiText
import zed.rainxch.core.presentation.components.text.KomiTextRole
import zed.rainxch.core.presentation.locals.LocalPersonality

@Composable
internal fun TelevisionNavigation(current: GithubStoreGraph, onNavigate: (GithubStoreGraph) -> Unit) {
    val items = remember { BottomNavigationUtils.items() }
    val first = remember { FocusRequester() }
    val colors = LocalPersonality.current.colors
    Column(
        modifier = Modifier.width(164.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(end = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        items.forEachIndexed { index, item ->
            val selected = current::class == item.screen::class
            val color = if (selected) colors.onPrimaryContainer else colors.onSurface
            Row(
                modifier = Modifier
                    .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) colors.primaryContainer else colors.surface)
                    .selectable(selected, role = Role.Tab, onClick = { if (!selected) onNavigate(item.screen) })
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KomiIcon(if (selected) item.iconFilled else item.iconOutlined, null, Modifier.size(24.dp), tint = color)
                KomiText(stringResource(item.titleRes), role = KomiTextRole.ItemTitle, color = color)
            }
        }
    }
    LaunchedEffect(Unit) { first.requestFocus() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.tvFocusOutline(): Modifier {
    val colors = LocalPersonality.current.colors
    var parent by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var bounds by remember { mutableStateOf<Rect?>(null) }
    return this
        .onGloballyPositioned { parent = it }
        .onFocusedBoundsChanged { child ->
            val frame = parent
            bounds = if (frame?.isAttached == true && child?.isAttached == true) {
                frame.localBoundingBoxOf(child)
            } else {
                null
            }
        }
        .drawWithContent {
            drawContent()
            val rect = bounds ?: return@drawWithContent
            if (rect.isEmpty) return@drawWithContent
            val radius = CornerRadius(10.dp.toPx())
            drawRoundRect(colors.surface, rect.topLeft, rect.size, radius, style = Stroke(6.dp.toPx()))
            drawRoundRect(colors.primary, rect.topLeft, rect.size, radius, style = Stroke(3.dp.toPx()))
        }
}
