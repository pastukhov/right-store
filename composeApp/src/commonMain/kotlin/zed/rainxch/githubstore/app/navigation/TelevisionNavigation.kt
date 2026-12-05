package zed.rainxch.githubstore.app.navigation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusTargetModifierNode
import androidx.compose.ui.focus.Focusability
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.getFocusedRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import zed.rainxch.core.presentation.components.television.TelevisionAction
import zed.rainxch.core.presentation.components.text.KomiText
import zed.rainxch.core.presentation.components.text.KomiTextRole
import zed.rainxch.core.presentation.locals.LocalPersonality
import zed.rainxch.githubstore.core.presentation.res.Res
import zed.rainxch.githubstore.core.presentation.res.app_name

@Composable
internal fun TelevisionHome(
    onNavigate: (GithubStoreGraph) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = remember { BottomNavigationUtils.items() }
    val requesters = remember(items) { List(items.size) { FocusRequester() } }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val colors = LocalPersonality.current.colors
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 42.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        KomiText(
            text = stringResource(Res.string.app_name),
            role = KomiTextRole.ScreenTitle,
            color = colors.onBackground,
            modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(bottom = 12.dp),
        )
        items.forEachIndexed { index, item ->
            TelevisionAction(
                title = stringResource(item.titleRes),
                icon = item.iconOutlined,
                onClick = { onNavigate(item.screen) },
                onFocus = { selected = index },
                modifier =
                    Modifier
                        .widthIn(max = 600.dp)
                        .focusRequester(requesters[index])
                        .focusProperties {
                            up = requesters.getOrNull(index - 1) ?: FocusRequester.Cancel
                            down = requesters.getOrNull(index + 1) ?: FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        },
            )
        }
    }
    LaunchedEffect(Unit) { requesters[selected].requestFocus() }
}

@Composable
internal fun Modifier.tvFocusOutline(): Modifier {
    val colors = LocalPersonality.current.colors
    return then(TvFocusOutline(colors.surface, colors.primary))
}

private data class TvFocusOutline(
    val surface: Color,
    val primary: Color,
) : ModifierNodeElement<TvFocusNode>() {
    override fun create() = TvFocusNode(surface, primary)

    override fun update(node: TvFocusNode) {
        node.surface = surface
        node.primary = primary
    }
}

private class TvFocusNode(
    var surface: Color,
    var primary: Color,
) : DelegatingNode(),
    DrawModifierNode {
    private val group = delegate(FocusTargetModifierNode(Focusability.Never))

    private var focusedRect by mutableStateOf<Rect?>(null)

    override fun onAttach() {
        coroutineScope.launch {
            while (true) {
                withFrameNanos { focusedRect = group.getFocusedRect() }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val rect = focusedRect ?: return
        if (rect.isEmpty) return
        val radius = CornerRadius(10.dp.toPx())
        drawRoundRect(surface, rect.topLeft, rect.size, radius, style = Stroke(6.dp.toPx()))
        drawRoundRect(primary, rect.topLeft, rect.size, radius, style = Stroke(3.dp.toPx()))
    }
}
