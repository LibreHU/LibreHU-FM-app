package org.librehu.fm.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Badge
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.librehu.fm.R
import kotlin.math.ceil

/*
 * Material 3 Expressive pieces of the radio screens (beta = M3E, 21/12/2026): connected button groups instead of the
 * hand-made segmented pills, icon buttons whose shape morphs on press, the loading indicator instead of the spinner.
 * Sizes are the M3E ones of m3.material.io (buttons and icon buttons M 56 dp, play / pause L 96 dp, slider L), never
 * a size of our own; the theme grows every touch area to the car's 76 dp. Text at 20 sp seen at least.
 */

/** Material 3 Expressive button size M (56 dp), from the material3 tokens. */
internal val SIZE_M = ButtonDefaults.MediumContainerHeight

/** The smallest text size so that 20 sp are seen whatever the font size (16 sp at 130 %). */
@Composable
internal fun carFloor(): Int = ceil(20f / LocalDensity.current.fontScale).toInt().coerceIn(14, 20)

/**
 * A choice of views as a Material 3 Expressive connected button group (the segmented button's successor): the chosen
 * one ticked by its colour, names on one or two lines and smaller rather than cut, icons only where there is room.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CarTabs(
    tabs: List<CarTab>,
    selected: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    val floor = carFloor()
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier) {
        val icons = maxWidth / tabs.size >= 170.dp * scale
        // Three sources or more on a phone: no room for the names ("In…"), the icons alone, read by TalkBack.
        val iconsOnly = tabs.size > 2 && tabs.all { it.icon != null } && maxWidth / tabs.size < 110.dp * scale
        Row(
            Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { i, t ->
                val on = i == selected
                val shapes = connectedShapes(i, tabs.size)
                ToggleButton(
                    checked = on,
                    onCheckedChange = { onSelect(i) },
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = SIZE_M)
                            .kitFocus(shapes.shape)
                            .semantics { role = Role.Tab },
                    shapes = shapes,
                    colors = choiceColors(),
                    // Height M; on a narrow panel (no icons) the side padding of the small M3E sizes, so that the
                    // names are not cut ("Int…" on a phone at 130 %).
                    // Four icons alone on a phone (47 dp each): room for the icon and the dot of the one that plays.
                    contentPadding =
                        if (iconsOnly) {
                            PaddingValues(horizontal = 4.dp)
                        } else {
                            ButtonDefaults.contentPaddingFor(if (icons) SIZE_M else ButtonDefaults.ExtraSmallContainerHeight)
                        },
                ) {
                    if (t.icon != null && (icons || iconsOnly)) {
                        Icon(t.icon, if (iconsOnly) t.label else null, Modifier.size(ButtonDefaults.iconSizeFor(SIZE_M)))
                        if (icons) Spacer(Modifier.width(8.dp))
                    }
                    // A name of several words may take two lines; a single word stays whole on one line and gets
                    // smaller first (two lines broke "Internet" into "Inter" / "net", 21/12/2026).
                    val lines = if (t.label.trim().contains(' ')) 2 else 1
                    if (!iconsOnly) {
                        Text(
                            t.label,
                            style = MaterialTheme.typography.labelLarge,
                            textAlign = TextAlign.Center,
                            maxLines = lines,
                            softWrap = lines > 1,
                            overflow = TextOverflow.Ellipsis,
                            autoSize = TextAutoSize.StepBased(minFontSize = floor.sp, maxFontSize = 24.sp),
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (t.dot) {
                        // The source that plays.
                        Spacer(Modifier.width(if (iconsOnly) 4.dp else 8.dp))
                        Badge(Modifier.size(10.dp), containerColor = LocalContentColor.current)
                    }
                }
            }
        }
    }
}

/** Play / pause: the screen's main key, filled, M3E size L (96 dp, icon 32 dp), its shape morphing on press; the loading indicator while it waits. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PlayButton(
    playing: Boolean,
    waiting: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        shapes = IconButtonDefaults.shapes(),
        modifier =
            Modifier
                .size(IconButtonDefaults.largeContainerSize())
                // First focus of the wheel and front keys: play / pause.
                .initialFocus()
                .kitFocus(CircleShape),
    ) {
        if (waiting) {
            LoadingIndicator(color = MaterialTheme.colorScheme.onPrimary)
        } else {
            Icon(
                if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = stringResource(if (playing) R.string.pause else R.string.play),
                modifier = Modifier.size(IconButtonDefaults.largeIconSize),
            )
        }
    }
}

/** A transport key (seek, step, previous, next): tonal, M3E size M (56 dp, icon 24 dp), shape morph on press. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun KeyButton(
    icon: ImageVector,
    label: Int,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        shapes = IconButtonDefaults.shapes(),
        modifier = Modifier.minimumInteractiveComponentSize().size(IconButtonDefaults.mediumContainerSize()).kitFocus(CircleShape),
    ) { Icon(icon, contentDescription = stringResource(label), modifier = Modifier.size(IconButtonDefaults.mediumIconSize)) }
}

/** An icon key of a panel (favourite, scan, add, import): standard icon button, M3E size M (56 dp, icon 24 dp), shape morph on press. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CarIconButton(
    icon: ImageVector,
    description: String,
    tint: Color = Color.Unspecified,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        shapes = IconButtonDefaults.shapes(),
        modifier = Modifier.minimumInteractiveComponentSize().size(IconButtonDefaults.mediumContainerSize()).kitFocus(CircleShape),
    ) {
        Icon(icon, description, tint = if (tint == Color.Unspecified) LocalContentColor.current else tint, modifier = Modifier.size(IconButtonDefaults.mediumIconSize))
    }
}

/** A short wait of a panel (scan, catalogue): the Material 3 Expressive loading indicator. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CarLoading(modifier: Modifier = Modifier) {
    LoadingIndicator(modifier)
}

/**
 * A tile or a line touched to act (station, catalogue entry, filter, search result, menu category): a Material
 * Surface with its own click, ripple, selected state and the focus frame, never a hand-made `Box(...).clickable`.
 * Colours: the chosen one in the accent, the others on the highest container. [onLongClick]: Surface has no long
 * press, so the surface then takes `combinedClickable`.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CarTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    shape: Shape = MaterialTheme.shapes.largeIncreased,
    color: Color = if (selected) CarColors.Accent else CarColors.SurfaceHigh,
    contentColor: Color = if (selected) CarColors.OnAccent else CarColors.Text,
    role: Role = Role.Button,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val m = modifier.kitFocus(shape).kitSelected(selected).semantics { this.role = role }
    if (onLongClick == null) {
        Surface(selected = selected, onClick = onClick, modifier = m, shape = shape, color = color, contentColor = contentColor, content = content)
    } else {
        Surface(
            modifier = m.clip(shape).combinedClickable(role = role, onClick = onClick, onLongClick = onLongClick),
            shape = shape,
            color = color,
            contentColor = contentColor,
            content = content,
        )
    }
}

/**
 * A panel of the radio screens (now playing, station lists): a Material Surface on the high container, with the
 * theme's extra-large corners (28 dp), instead of a hand-made `clip().background()`.
 */
@Composable
internal fun CarPanel(
    modifier: Modifier = Modifier,
    padding: Dp = 24.dp,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier, shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(padding), verticalArrangement = verticalArrangement, content = content)
    }
}

/** A short state shown, not touched (RDS flags, codec and bit rate): a Material Surface pill; [strong] in the primary colour. */
@Composable
internal fun StatusPill(
    label: String,
    modifier: Modifier = Modifier,
    strong: Boolean = false,
) {
    val c = MaterialTheme.colorScheme
    Surface(
        modifier,
        shape = CircleShape,
        color = if (strong) c.primary else c.surfaceContainerHighest,
        contentColor = if (strong) c.onPrimary else c.onSurfaceVariant,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

/**
 * Material 3 Expressive slider, size L (m3.material.io, Sliders > Specs: track 56 dp with 16 dp corners, handle
 * 68 x 4 dp, inset icon 24 dp). The icon sits in the active track and moves past the handle when the active track
 * is too short for it, as the spec shows.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CarSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val colors = SliderDefaults.colors()
    val painter = rememberVectorPainter(icon)
    val onActive = MaterialTheme.colorScheme.onPrimary
    val onInactive = MaterialTheme.colorScheme.onSecondaryContainer
    val state = remember(valueRange) { SliderState(value, 0, valueRange) }
    // The value comes from the caller (the tuned frequency, or the one being dragged).
    SideEffect { if (state.value != value) state.value = value }
    Slider(
        state = state,
        onValueChange = {
            state.value = it
            onValueChange(it)
        },
        modifier = modifier.fillMaxWidth().heightIn(min = TOUCH),
        onValueChangeFinished = onValueChangeFinished,
        colors = colors,
        interactionSource = interaction,
        thumb = { SliderDefaults.Thumb(interaction, colors = colors, thumbSize = DpSize(4.dp, 68.dp)) },
        track = { st ->
            SliderDefaults.Track(
                st,
                trackCornerSize = 16.dp,
                colors = colors,
                modifier =
                    Modifier.height(56.dp).drawWithContent {
                        drawContent()
                        val fraction = state.coercedValueAsFraction
                        val iconPx = 24.dp.toPx()
                        val pad = 16.dp.toPx()
                        val active = size.width * fraction
                        val inActive = active >= iconPx + pad * 2
                        val left = if (inActive) pad else active + pad
                        if (left + iconPx <= size.width) {
                            translate(left, (size.height - iconPx) / 2) {
                                with(painter) { draw(Size(iconPx, iconPx), colorFilter = ColorFilter.tint(if (inActive) onActive else onInactive)) }
                            }
                        }
                    },
            )
        },
    )
}

/** A menu with more choices than this is a lazy list. */
private const val LAZY_MENU = 12

/**
 * A choice among many (more than 4, or more than fit on one line): a Material
 * 3 Expressive drop-down menu. The field shows the value in use, the menu lists the choices with the Expressive item
 * shapes (MenuDefaults.itemShape) and ticks the chosen one; items at the car's touch height.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun <T> CarDropdown(
    options: List<Pair<T, String>>,
    selected: T?,
    modifier: Modifier = Modifier,
    label: String? = null,
    value: String? = null,
    expanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    onSelect: (T) -> Unit,
) {
    var own by remember { mutableStateOf(false) }
    val open = expanded ?: own
    val setOpen: (Boolean) -> Unit = { if (onExpandedChange != null) onExpandedChange(it) else own = it }
    val shown = value ?: options.firstOrNull { it.first == selected }?.second.orEmpty()
    var width by remember { mutableIntStateOf(0) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = setOpen, modifier = modifier.onSizeChanged { width = it.width }) {
        TextField(
            value = shown,
            onValueChange = {},
            readOnly = true,
            // Several lines rather than a value cut without a sign (phone, large font).
            maxLines = 3,
            label = label?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            colors = ExposedDropdownMenuDefaults.textFieldColors(),
            textStyle = MaterialTheme.typography.bodyLarge,
            modifier =
                Modifier
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth()
                    .kitFocus(MaterialTheme.shapes.extraSmall),
        )
        ExposedDropdownMenu(
            expanded = open,
            onDismissRequest = { setOpen(false) },
            shape = MenuDefaults.standaloneGroupShape,
            containerColor = MenuDefaults.groupStandardContainerColor,
        ) {
            val item: @Composable (Int) -> Unit = { i ->
                val (v, text) = options[i]
                SelectableDropdownMenuItem(
                    selected = v == selected,
                    onClick = {
                        onSelect(v)
                        setOpen(false)
                    },
                    text = { Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    shapes = MenuDefaults.itemShape(i, options.size),
                    selectedLeadingIcon = { Icon(Icons.Filled.Check, contentDescription = null) },
                    modifier = Modifier.heightIn(min = TOUCH),
                )
            }
            if (options.size <= LAZY_MENU) {
                options.indices.forEach { item(it) }
            } else {
                // Genres, regions, countries (200): only the lines on the screen are made, the chosen one in sight. The
                // menu measures its content's width, which a lazy list cannot give: its size is set.
                val list = rememberLazyListState((options.indexOfFirst { it.first == selected } - 1).coerceAtLeast(0))
                val height = LocalWindowInfo.current.containerDpSize.height * 0.6f
                LazyColumn(Modifier.size(with(LocalDensity.current) { width.toDp() }, height), list) {
                    items(options.size) { item(it) }
                }
            }
        }
    }
}
