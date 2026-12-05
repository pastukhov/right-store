package zed.rainxch.core.presentation.components.television

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.KeyboardType
import zed.rainxch.core.presentation.components.inputs.KomiTextField

@Composable
fun TelevisionEditor(
    value: String,
    label: String,
    onValueChange: (String) -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val finish by rememberUpdatedState(onFinish)
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var wasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        requester.requestFocus()
        keyboard?.show()
    }
    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            wasVisible = true
        } else if (wasVisible) {
            finish()
        }
    }
    KomiTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth().focusRequester(requester),
        label = label,
        keyboardType = keyboardType,
        onCommit = {
            keyboard?.hide()
            onFinish()
        },
    )
}

@Composable
fun TelevisionInputAction(
    value: String,
    label: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    onFinish: () -> Unit = {},
    autoFocus: Boolean = false,
) {
    var editing by remember { mutableStateOf(false) }
    var restoreFocus by remember { mutableStateOf(autoFocus) }
    val requester = remember { FocusRequester() }
    if (editing) {
        TelevisionEditor(
            value = value,
            label = label,
            onValueChange = onValueChange,
            modifier = modifier,
            onFinish = {
                restoreFocus = true
                editing = false
                onFinish()
            },
        )
    } else {
        LaunchedEffect(Unit) {
            if (restoreFocus) requester.requestFocus()
        }
        TelevisionAction(
            title = label,
            subtitle = value.takeIf { it.isNotBlank() },
            modifier = modifier.focusRequester(requester),
            onClick = { editing = true },
        )
    }
}
