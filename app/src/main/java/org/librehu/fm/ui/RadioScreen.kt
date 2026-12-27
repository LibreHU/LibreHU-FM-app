@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package org.librehu.fm.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import org.librehu.fm.Band
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioState
import org.librehu.fm.Source
import org.librehu.fm.Station
import org.librehu.fm.StationLogos

/**
 * The radio, full screen: now-playing card with transport controls, presets / stations beside it (one column on a
 * phone). "FM | DAB+ | Internet" at the top switches the source shown ([WebNowPlaying], [WebPanel]); « Menu » opens
 * the frame with the search and the settings ([AppShell]).
 */
@Composable
fun RadioScreen(
    send: (String, Int?) -> Unit,
    shown: Source,
    onSource: (Source) -> Unit,
    onMenu: () -> Unit,
) {
    val s by FmService.state.collectAsStateWithLifecycle()
    val screen =
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(16.dp)
    when (shown) {
        Source.WEB -> WebRadioScreen(s, send, onMenu, onSource, screen)
        Source.DAB -> DabRadioScreen(s, send, onMenu, onSource, screen)
        Source.HD -> HdRadioScreen(s, send, onMenu, onSource, screen)
        Source.PMR -> PmrRadioScreen(s, send, onMenu, onSource, screen)
        Source.FM ->
            PlayerLayout(
                screen,
                { m -> NowPlaying(s, send, onMenu, onSource, m) },
                { m -> StationPanel(s, send, m) },
            )
    }
}

/**
 * The two cards of a source: side by side on a head unit or a tablet, one above the other on a phone (under 600 dp
 * the side-by-side cards were 150 dp wide: the frequency was written downwards and the buttons cut).
 */
@Composable
internal fun PlayerLayout(
    modifier: Modifier,
    playing: @Composable (Modifier) -> Unit,
    panel: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier) {
        if (maxWidth < 600.dp) {
            // The now-playing card, then the stations at the screen's height under it (scroll down to them): with a
            // large font the card took the whole screen and left the stations a thin strip.
            val panelHeight = maxHeight
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                playing(Modifier.fillMaxWidth())
                panel(Modifier.fillMaxWidth().height(panelHeight))
            }
        } else {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                playing(Modifier.weight(1.1f).fillMaxHeight())
                panel(Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NowPlaying(
    s: RadioState,
    send: (String, Int?) -> Unit,
    onSettings: () -> Unit,
    onSource: (Source) -> Unit,
    modifier: Modifier,
) {
    CarPanel(modifier, padding = 24.dp, verticalArrangement = Arrangement.SpaceBetween) {
        Column {
            SourceHeader(Source.FM, s, onSource, onSettings)
            Spacer(Modifier.height(HEADER_GAP))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StationLogo(s)
                Spacer(Modifier.width(20.dp))
                Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                    // Smaller rather than broken over lines on a narrow card or with a large font.
                    Text(
                        Band.format(s.frequency),
                        color = CarColors.Text,
                        style = MaterialTheme.typography.displayLargeEmphasized,
                        maxLines = 1,
                        softWrap = false,
                        autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 80.sp),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("MHz", color = CarColors.TextDim, style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.padding(bottom = 16.dp))
                }
            }
            // Name and RDS badges side by side; on a narrow panel (phone, large font) the badges go under the name,
            // which keeps the whole line instead of "LI…".
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val title = @Composable { modifier: Modifier ->
                    Text(
                        s.title.ifBlank { " " },
                        color = CarColors.Text,
                        style = MaterialTheme.typography.headlineSmallEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = modifier,
                    )
                }
                if (maxWidth < 420.dp * LocalDensity.current.fontScale) {
                    Column {
                        title(Modifier)
                        Row(verticalAlignment = Alignment.CenterVertically) { RdsBadges(s, first = true) }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        title(Modifier.weight(1f, fill = false))
                        RdsBadges(s)
                    }
                }
            }
            Text(
                when {
                    s.micNeeded && s.poweredOn -> stringResource(R.string.mic_reason)
                    !s.available || s.error.isNotEmpty() -> s.error.ifEmpty { stringResource(R.string.error_driver) }
                    s.alarm -> stringResource(R.string.alarm_on_air)
                    s.announcing -> stringResource(R.string.ta_announcing)
                    s.scanning -> stringResource(R.string.scanning)
                    s.standby -> stringResource(R.string.ta_standby)
                    s.nowPlaying.isNotBlank() -> s.nowPlaying
                    !s.poweredOn -> stringResource(R.string.off)
                    else -> " "
                },
                color = if (s.error.isNotEmpty() || !s.available || s.alarm || (s.micNeeded && s.poweredOn)) MaterialTheme.colorScheme.error else CarColors.TextDim,
                style = MaterialTheme.typography.bodySmall,
                // The reason for the microphone is read in full (no "…"); the other states fit on two lines.
                maxLines = if (s.micNeeded && s.poweredOn) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.radioStatusLive(s),
            )
            // Sound through the app without the microphone access: the key that fixes it, here, with the reason above.
            if (s.micNeeded && s.poweredOn) {
                val askMic = rememberMicRequest()
                Spacer(Modifier.height(8.dp))
                OfferChip(Icons.Default.Mic, stringResource(R.string.mic_allow), askMic)
            }
            // The station is also received in digital, or else on the internet and the internet works: one offer, the
            // digital sound first (no data plan needed).
            val context = LocalContext.current
            val digital = s.hdOffer
            val offer = s.webOffer
            if (digital != null) {
                Spacer(Modifier.height(8.dp))
                OfferChip(Icons.Default.GraphicEq, stringResource(R.string.hd_offer)) { FmService.playHd(context, digital.id) }
            } else if (offer != null) {
                Spacer(Modifier.height(8.dp))
                OfferChip(Icons.Default.Public, offerText(offer)) { FmService.playWebStation(context, offer, s.frequency) }
            }
        }

        TunerBar(s.frequency) { send(FmService.ACTION_TUNE, it) }

        val down = @Composable {
            KeyButton(Icons.Default.SkipPrevious, R.string.seek_down) { send(FmService.ACTION_SEEK_DOWN, null) }
            KeyButton(Icons.Default.ChevronLeft, R.string.step_down) { send(FmService.ACTION_STEP_DOWN, null) }
        }
        // FM screen: play means FM, even when an internet station played last.
        val play = @Composable {
            PlayButton(playing = s.poweredOn, waiting = s.busy) { send(if (s.poweredOn) FmService.ACTION_PAUSE else FmService.ACTION_PLAY_FM, null) }
        }
        val up = @Composable {
            KeyButton(Icons.Default.ChevronRight, R.string.step_up) { send(FmService.ACTION_STEP_UP, null) }
            KeyButton(Icons.Default.SkipNext, R.string.seek_up) { send(FmService.ACTION_SEEK_UP, null) }
        }
        // Five keys on one line; on a phone play / pause has its own line (the last key was left alone under the others).
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrow = maxWidth < TOUCH * 4 + 96.dp
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (narrow) play()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    down()
                    if (!narrow) play()
                    up()
                }
            }
        }
    }
}

/** Call letters (US), RDS programme type and traffic flags (TP: traffic programme, TA: traffic announcement on air). */
@Composable
private fun RdsBadges(
    s: RadioState,
    first: Boolean = false,
) {
    s.bars?.let {
        // No gap at the start of its own line.
        if (!first) Spacer(Modifier.width(10.dp))
        SignalBars(it, CarColors.Text, CarColors.SurfaceHigh)
    }
    if (s.stereo) Badge("ST", false)
    if (s.callSign.isNotBlank() && s.callSign != s.title) Badge(s.callSign, false)
    val pty = stringArrayResource(Band.region.ptyNames)
    if (s.pty in 1 until pty.size && pty[s.pty].isNotBlank()) Badge(pty[s.pty], false)
    if (s.ta) {
        Badge("TA", true)
    } else if (s.tp) {
        Badge("TP", false)
    }
}

/** Signal of the station: four bars of growing height, [bars] of them lit. */
@Composable
fun SignalBars(
    bars: Int,
    on: Color,
    off: Color,
    modifier: Modifier = Modifier,
) {
    Row(modifier.height(18.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        for (i in 1..4) {
            Box(
                Modifier
                    .width(4.dp)
                    .height((4 * i + 2).dp)
                    .background(if (i <= bars) on else off),
            )
        }
    }
}

@Composable
private fun Badge(
    label: String,
    strong: Boolean,
) {
    Spacer(Modifier.width(10.dp))
    StatusPill(label, strong = strong)
}

/**
 * Station logo when found, else a radio icon, on a light tile (most logos are made for light backgrounds). A touch
 * lets choose a picture for this frequency, or go back to the automatic logo.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StationLogo(s: RadioState) {
    val context = LocalContext.current
    val logos = remember { StationLogos(context.applicationContext) }
    var menu by remember { mutableStateOf(false) }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) Thread({ logos.setManual(s.frequency, uri) }, "logo").start()
        }
    val logo = s.logo
    val pickLabel = stringResource(R.string.logo_pick)
    // No logo: the radio icon in a Material 3 Expressive shape (decorative); a logo on a white tile.
    Surface(
        onClick = { menu = true },
        modifier =
            Modifier
                .size(112.dp)
                .kitFocus(MaterialTheme.shapes.largeIncreased)
                .semantics {
                    role = Role.Button
                    onClick(label = pickLabel) {
                        menu = true
                        true
                    }
                },
        shape = if (logo != null) MaterialTheme.shapes.largeIncreased else MaterialShapes.Cookie9Sided.toShape(),
        color = if (logo != null) Color.White else MaterialTheme.colorScheme.primaryContainer,
    ) {
        Box(Modifier.padding(if (logo != null) 8.dp else 28.dp), contentAlignment = Alignment.Center) {
            if (logo != null) {
                val image = remember(logo) { logo.asImageBitmap() }
                Image(image, contentDescription = s.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Default.Radio, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.fillMaxSize())
            }
        }
    }
    if (menu) {
        val manual = remember(s.frequency, s.logo) { logos.hasManual(s.frequency) }
        CarAlertDialog(
            onDismissRequest = { menu = false },
            title = { Text(stringResource(R.string.logo_title, Band.format(s.frequency))) },
            text = { Text(stringResource(R.string.logo_hint)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    menu = false
                    pick.launch("image/*")
                }) { Text(stringResource(R.string.logo_pick)) }
            },
            dismissButton = {
                if (manual) {
                    TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                        menu = false
                        logos.clearManual(s.frequency)
                    }) { Text(stringResource(R.string.logo_auto)) }
                } else {
                    TextButton(shapes = ButtonDefaults.shapes(), onClick = { menu = false }) { Text(stringResource(android.R.string.cancel)) }
                }
            },
        )
    }
}

/** Band slider (limits of the region's band, on its channels); the frequency is sent when the finger is lifted. */
@Composable
internal fun TunerBar(
    frequency: Int,
    onTune: (Int) -> Unit,
) {
    var dragging by remember { mutableFloatStateOf(-1f) }
    val shown = if (dragging >= 0) Band.clamp(dragging.roundToInt()) else frequency
    Column {
        CarSlider(
            value = shown.toFloat(),
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                if (dragging >= 0) onTune(Band.clamp(dragging.roundToInt()))
                dragging = -1f
            },
            valueRange = Band.MIN.toFloat()..Band.MAX.toFloat(),
            icon = Icons.Default.Radio,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(Band.format(Band.MIN), color = CarColors.TextDim, style = MaterialTheme.typography.bodySmall)
            if (dragging >= 0) Text(Band.format(shown), color = CarColors.Accent, style = MaterialTheme.typography.bodySmall)
            Text(Band.format(Band.MAX), color = CarColors.TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun StationPanel(
    s: RadioState,
    send: (String, Int?) -> Unit,
    modifier: Modifier,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    CarPanel(modifier, padding = 16.dp) {
        PanelHeader(
            { m ->
                    CarTabs(
                        listOf(CarTab(stringResource(R.string.favorites)), CarTab(stringResource(R.string.stations))),
                        tab,
                        m,
                    ) { tab = it }
            },
        ) {
            Row {
                CarIconButton(
                    if (s.isPreset) Icons.Default.Star else Icons.Default.StarBorder,
                    stringResource(R.string.toggle_favorite),
                    tint = if (s.isPreset) CarColors.Accent else CarColors.Text,
                ) { send(FmService.ACTION_TOGGLE_PRESET, null) }
                CarIconButton(
                    if (s.scanning) Icons.Default.Stop else Icons.Default.Refresh,
                    stringResource(R.string.scan),
                    tint = if (s.poweredOn) CarColors.Text else CarColors.TextDim,
                    enabled = s.poweredOn,
                ) { send(if (s.scanning) FmService.ACTION_STOP_SCAN else FmService.ACTION_SCAN, null) }
            }
        }
        Spacer(Modifier.height(PANEL_GAP))
        val list = if (tab == 0) s.presets else s.stations
        if (list.isEmpty()) {
            Text(
                stringResource(if (tab == 0) R.string.no_favorites else R.string.no_stations),
                color = CarColors.TextDim,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(
                    list,
                    key = { it.frequency },
                ) { st -> StationTile(st, st.frequency == s.frequency) { send(FmService.ACTION_TUNE, st.frequency) } }
            }
        }
    }
}

@Composable
private fun StationTile(
    st: Station,
    selected: Boolean,
    onClick: () -> Unit,
) {
    CarTile(onClick = onClick, selected = selected, modifier = Modifier.fillMaxWidth().height(96.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.Center) {
            val fg = if (selected) CarColors.OnAccent else CarColors.Text
            Text(Band.format(st.frequency), color = fg, style = MaterialTheme.typography.titleLargeEmphasized)
            if (st.name.isNotBlank()) {
                Text(st.name, color = fg, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Status worth announcing (scan, error, alarm, traffic news); not the radio text, which changes all the time. */
internal fun Modifier.radioStatusLive(s: RadioState): Modifier =
    if (s.scanning || s.error.isNotEmpty() || !s.available || s.alarm || s.announcing) semantics { liveRegion = LiveRegionMode.Polite } else this

/**
 * Asks for the microphone (RECORD_AUDIO), which the FM capture needs when the sound goes through the app. Given: the
 * sound starts again. Refused for good: Android's page of the app opens, where it can still be allowed.
 */
@Composable
internal fun rememberMicRequest(): () -> Unit {
    val context = LocalContext.current
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val activity = context.findActivity()
            when {
                granted -> FmService.send(context, FmService.ACTION_RETRY_AUDIO, null)
                activity != null && !activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) ->
                    context.startActivity(
                        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
            }
        }
    return { launcher.launch(Manifest.permission.RECORD_AUDIO) }
}

/** Whether the microphone (RECORD_AUDIO) is given to the app. */
internal fun Context.micGranted(): Boolean = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
