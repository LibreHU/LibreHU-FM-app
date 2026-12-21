package org.librehu.fm.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/*
 * Small pieces shared by the screens. Until 21/12/2026 this file also drew LibreHU Launcher's factory and LHU-Link
 * styles for the app; one look since (the service's), so only the plain Material versions stay.
 */

/** LibreHU: touch target in a car (Google, Design for Driving, Sizing: 76 x 76 dp at least). */
internal val KIT_TARGET = 76.dp

/**
 * LibreHU: a frame of the accent colour around the focused control, for the steering-wheel and panel keys. Put it
 * before the clickable; [shape] the control's own.
 */
@Composable
internal fun Modifier.kitFocus(shape: Shape = RoundedCornerShape(16.dp)): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { focused = it.isFocused || it.hasFocus }
        .then(if (focused) Modifier.border(BorderStroke(3.dp, CarColors.Accent), shape) else Modifier)
}

/** LibreHU: tells a screen reader that this line, key or tile is the selected one. */
internal fun Modifier.kitSelected(selected: Boolean): Modifier = if (selected) semantics { this.selected = true } else this

/** Rounded corners of a panel. */
internal fun carShape(radius: Dp): Shape = RoundedCornerShape(radius)

/** A panel's background: [color], rounded. */
internal fun Modifier.carPanel(
    radius: Dp = 28.dp,
    color: Color = CarColors.Surface,
): Modifier = clip(RoundedCornerShape(radius)).background(color)

/** The Material dialog (kept under this name for the screens that call it). */
@Composable
internal fun CarAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) = AlertDialog(
    onDismissRequest = onDismissRequest,
    confirmButton = confirmButton,
    modifier = modifier,
    dismissButton = dismissButton,
    icon = icon,
    title = title,
    text = text,
    properties = properties,
)
