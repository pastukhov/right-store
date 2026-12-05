package zed.rainxch.githubstore.app.navigation

import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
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
    val requesters = remember(items) { List(items.size) { FocusRequester() } }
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
                    .focusRequester(requesters[index])
                    .focusProperties {
                        up = requesters.getOrNull(index - 1) ?: FocusRequester.Cancel
                        down = requesters.getOrNull(index + 1) ?: FocusRequester.Cancel
                    }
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
    LaunchedEffect(Unit) { requesters.first().requestFocus() }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.tvFocusOutline(): Modifier {
    val colors = LocalPersonality.current.colors
    var target by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var outline by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return this
        .onGloballyPositioned { outline = it }
        .onFocusedBoundsChanged { target = it }
        .drawWithContent {
            drawContent()
            val parent = outline ?: return@drawWithContent
            val child = target ?: return@drawWithContent
            if (!parent.isAttached || !child.isAttached) return@drawWithContent
            val rect = parent.localBoundingBoxOf(child)
            if (rect.isEmpty) return@drawWithContent
            val radius = CornerRadius(10.dp.toPx())
            drawRoundRect(colors.surface, rect.topLeft, rect.size, radius, style = Stroke(6.dp.toPx()))
            drawRoundRect(colors.primary, rect.topLeft, rect.size, radius, style = Stroke(3.dp.toPx()))
        }
}
