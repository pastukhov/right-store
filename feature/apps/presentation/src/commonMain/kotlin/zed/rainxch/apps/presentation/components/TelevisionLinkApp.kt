package zed.rainxch.apps.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.jetbrains.compose.resources.stringResource
import zed.rainxch.apps.presentation.AppsAction
import zed.rainxch.apps.presentation.AppsState
import zed.rainxch.apps.presentation.model.LinkStep
import zed.rainxch.core.presentation.components.television.TelevisionAction
import zed.rainxch.core.presentation.components.television.TelevisionEditor
import zed.rainxch.core.presentation.components.text.KomiText
import zed.rainxch.core.presentation.components.text.KomiTextRole
import zed.rainxch.core.presentation.locals.LocalPersonality
import zed.rainxch.core.presentation.utils.formatFileSize
import zed.rainxch.githubstore.core.presentation.res.*

@Composable
internal fun TelevisionLinkApp(
    state: AppsState,
    onAction: (AppsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val step = state.linkStep
    val onBack =
        when (step) {
            LinkStep.PickApp -> AppsAction.OnDismissLinkSheet
            LinkStep.SmartMatch -> AppsAction.OnBackToAppPicker
            LinkStep.EnterUrl -> AppsAction.OnBackToSmartMatch
            LinkStep.PickAsset -> AppsAction.OnBackToEnterUrl
        }
    val busy = state.isValidatingRepo || state.linkSelectedAsset != null
    var editing by remember(step) { mutableStateOf(false) }
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val stateHolder = rememberSaveableStateHolder()
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = !keyboardVisible,
    ) {
        if (editing) {
            editing = false
        } else if (!busy) {
            onAction(onBack)
        }
    }

    val colors = LocalPersonality.current.colors
    Column(
        modifier = modifier.fillMaxSize().imePadding().padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        KomiText(
            text = stringResource(Res.string.link_app_title),
            role = KomiTextRole.ScreenTitle,
            color = colors.onBackground,
        )

        if (editing) {
            when (step) {
                LinkStep.PickApp -> {
                    TelevisionEditor(
                        value = state.deviceAppSearchQuery,
                        label = stringResource(Res.string.search_apps_hint),
                        onValueChange = { onAction(AppsAction.OnDeviceAppSearchChange(it)) },
                        onFinish = { editing = false },
                    )
                }

                LinkStep.EnterUrl -> {
                    TelevisionEditor(
                        value = state.repoUrl,
                        label = stringResource(Res.string.enter_repo_url),
                        keyboardType = KeyboardType.Uri,
                        onValueChange = { onAction(AppsAction.OnRepoUrlChanged(it)) },
                        onFinish = { editing = false },
                    )
                }

                LinkStep.PickAsset -> {
                    TelevisionEditor(
                        value = state.linkAssetFilter,
                        label = stringResource(Res.string.asset_filter_label),
                        onValueChange = { onAction(AppsAction.OnLinkAssetFilterChanged(it)) },
                        onFinish = { editing = false },
                    )
                }

                LinkStep.SmartMatch -> {
                    Unit
                }
            }
        } else {
            state.selectedDeviceApp?.let {
                KomiText(text = it.appName, role = KomiTextRole.CardTitle, color = colors.onBackground, maxLines = 1)
            }
            stateHolder.SaveableStateProvider(step.name) {
                TelevisionLinkStep(
                    state = state,
                    busy = busy,
                    onAction = onAction,
                    onEdit = { editing = true },
                    onBack = { onAction(onBack) },
                )
            }
        }
    }
}

@Composable
private fun TelevisionLinkStep(
    state: AppsState,
    busy: Boolean,
    onAction: (AppsAction) -> Unit,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val first = remember { FocusRequester() }
    val selectedApp = state.selectedDeviceApp?.packageName
    var focusedApp by rememberSaveable { mutableStateOf(selectedApp) }
    val pickApp = state.linkStep == LinkStep.PickApp
    val restoreAppIndex = if (pickApp) state.filteredDeviceApps.indexOfFirst { it.packageName == focusedApp } else -1
    val restoreApp = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (restoreAppIndex >= 0) {
            listState.scrollToItem(restoreAppIndex + 1)
            restoreApp.requestFocus()
        } else {
            listState.scrollToItem(0)
            first.requestFocus()
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (state.linkStep) {
            LinkStep.PickApp -> {
                item {
                    TelevisionAction(
                        title = stringResource(Res.string.search_apps_hint),
                        subtitle = state.deviceAppSearchQuery.takeIf { it.isNotBlank() },
                        onClick = onEdit,
                        modifier = Modifier.focusRequester(first),
                        onFocus = { focusedApp = null },
                    )
                }
                items(state.filteredDeviceApps, key = { it.packageName }) { app ->
                    TelevisionAction(
                        title = app.appName,
                        subtitle = app.packageName,
                        onClick = { onAction(AppsAction.OnDeviceAppSelected(app)) },
                        modifier = if (app.packageName == focusedApp) Modifier.focusRequester(restoreApp) else Modifier,
                        onFocus = { focusedApp = app.packageName },
                    )
                }
                if (state.filteredDeviceApps.isEmpty()) {
                    item { LinkStatus(stringResource(Res.string.no_apps_found)) }
                }
            }

            LinkStep.SmartMatch -> {
                item {
                    TelevisionAction(
                        title = stringResource(Res.string.link_smart_search_enter_manually),
                        modifier = Modifier.focusRequester(first),
                        enabled = !busy,
                        onClick = { onAction(AppsAction.OnLinkEnterUrlManually) },
                    )
                }
                smartMatches(state, busy, onAction)
            }

            LinkStep.EnterUrl -> {
                item {
                    TelevisionAction(
                        title = stringResource(Res.string.enter_repo_url),
                        subtitle = state.repoUrl.ifBlank { stringResource(Res.string.repo_url_hint) },
                        modifier = Modifier.focusRequester(first),
                        enabled = !busy,
                        onClick = onEdit,
                    )
                }
                item {
                    TelevisionAction(
                        title = stringResource(Res.string.link_and_track),
                        enabled = state.repoUrl.isNotBlank() && !busy,
                        onClick = { onAction(AppsAction.OnValidateAndLinkRepo) },
                    )
                }
            }

            LinkStep.PickAsset -> {
                item {
                    TelevisionAction(
                        title = stringResource(Res.string.asset_filter_label),
                        subtitle = state.linkAssetFilter.takeIf { it.isNotBlank() },
                        modifier = Modifier.focusRequester(first),
                        enabled = !busy,
                        onClick = onEdit,
                    )
                }
                item {
                    TelevisionAction(
                        title = stringResource(Res.string.fallback_older_releases_title),
                        subtitle = stringResource(Res.string.fallback_older_releases_description),
                        checked = state.linkFallbackToOlder,
                        enabled = !busy,
                        onClick = { onAction(AppsAction.OnLinkFallbackToggled(!state.linkFallbackToOlder)) },
                    )
                }
                items(state.filteredLinkAssets, key = { it.id }) { asset ->
                    TelevisionAction(
                        title = asset.name,
                        subtitle = formatFileSize(asset.size),
                        enabled = !busy,
                        onClick = { onAction(AppsAction.OnLinkAssetSelected(asset)) },
                    )
                }
                if (state.filteredLinkAssets.isEmpty()) {
                    item { LinkStatus(stringResource(Res.string.asset_filter_no_match)) }
                }
            }
        }
        state.linkValidationStatus?.let { status -> item { LinkStatus(status) } }
        state.repoValidationError?.let { error -> item { LinkStatus(error, isError = true) } }
        state.linkAssetFilterError?.let { error -> item { LinkStatus(error, isError = true) } }
        item {
            TelevisionAction(
                title = stringResource(Res.string.cd_back),
                enabled = !busy,
                onClick = onBack,
            )
        }
    }
}

private fun LazyListScope.smartMatches(
    state: AppsState,
    busy: Boolean,
    onAction: (AppsAction) -> Unit,
) {
    if (state.linkSearchLoading) {
        item { LinkStatus(stringResource(Res.string.link_smart_search_searching)) }
    } else if (state.linkSearchError != null) {
        item { LinkStatus(state.linkSearchError, isError = true) }
        item {
            TelevisionAction(
                title = stringResource(Res.string.retry),
                enabled = !busy,
                onClick = { onAction(AppsAction.OnRetryLinkSearch) },
            )
        }
    } else if (state.linkSuggestions.isEmpty()) {
        item { LinkStatus(stringResource(Res.string.link_smart_search_no_matches)) }
    }
    items(
        state.linkSuggestions,
        key = { "${it.sourceHost}/${it.owner}/${it.repo}" },
    ) { suggestion ->
        TelevisionAction(
            title = "${suggestion.owner}/${suggestion.repo}",
            subtitle = suggestion.description,
            enabled = !busy,
            onClick = {
                onAction(
                    AppsAction.OnLinkSuggestionSelected(suggestion.owner, suggestion.repo, suggestion.sourceHost),
                )
            },
        )
    }
}

@Composable
private fun LinkStatus(
    message: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    val colors = LocalPersonality.current.colors
    KomiText(
        text = message,
        role = KomiTextRole.Body,
        color = if (isError) colors.error else colors.onSurfaceVariant,
        modifier = modifier.padding(vertical = 4.dp),
    )
}
