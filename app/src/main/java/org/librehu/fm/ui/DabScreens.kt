package org.librehu.fm.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.toShape
import androidx.compose.material3.MaterialShapes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioState
import org.librehu.fm.Source
import org.librehu.fm.dab.DabStation
import org.librehu.fm.dab.DabStatus
import org.librehu.fm.dab.dabInfo
import org.librehu.fm.dab.dabLine

// --- Shared --------------------------------------------------------------------------------------------------------

/** The DAB station is the source and the user wants it to play (it may be tuning or waiting for the dongle). */
internal val RadioState.dabActive: Boolean get() = source == Source.DAB && dabWanted

/** DAB shown among the sources: a dongle is (or was) there, or stations were found. */
internal val RadioState.dabAvailable: Boolean
    get() = dabStatus != DabStatus.NO_DONGLE || dabStations.isNotEmpty() || source == Source.DAB

/** Favourites first (their order), then the other stations: the order of the tiles and of ⏮ ⏭. */
internal val RadioState.dabOrdered: List<DabStation>
    get() {
        val fav = dabFavourites.mapNotNull { k -> dabStations.firstOrNull { it.key == k } }
        return fav + dabStations.filter { it.key !in dabFavourites }
    }

/** Plays the station before / after the current one (favourites first, wraps around), the first when none. */
private fun dabStep(
    context: android.content.Context,
    s: RadioState,
    forward: Boolean,
) {
    val list = s.dabOrdered
    if (list.isEmpty()) return
    val i = list.indexOfFirst { it.key == s.dab?.key }
    val target = if (i < 0) list.first() else list[(i + if (forward) 1 else list.size - 1) % list.size]
    FmService.playDab(context, target.key)
}

/** Play / pause of the DAB screen: the DAB station plays (the other sources stop), or pauses. */
private fun dabToggle(
    context: android.content.Context,
    s: RadioState,
    send: (String, Int?) -> Unit,
) {
    if (s.dabActive) send(FmService.ACTION_PAUSE, null) else FmService.playDab(context, s.dab?.key)
}

/** The line under the station: its text (DLS) while it plays, else what the dongle part is doing. */
@Composable
private fun dabShownLine(s: RadioState): String {
    val context = LocalContext.current
    val playing = s.source == Source.DAB && (s.dabStatus == DabStatus.PLAYING || s.dabStatus == DabStatus.WEAK)
    if (playing && s.dabText.isNotBlank()) return s.dabText
    // The station's ensemble and audio are already under its name.
    return dabLine(context, s).takeUnless { line -> s.dab?.let { dabInfo(it) == line } == true }.orEmpty()
}

/** No dongle, an unknown one, a silent one, or no station yet: what to do, in words. */
@Composable
private fun DabHelp(
    s: RadioState,
    color: Color,
    dim: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(dabLine(context, s), color = color, style = MaterialTheme.typography.bodySmall)
        if (s.dabStatus == DabStatus.NO_DONGLE || s.dabStatus == DabStatus.UNSUPPORTED) {
            Text(stringResource(R.string.dab_no_dongle_hint), color = dim, style = MaterialTheme.typography.bodySmall)
        }
        val scan = s.dabScan
        if (scan != null && scan.total > 0) {
            // Material 3 Expressive determinate progress: the wavy linear indicator.
            LinearWavyProgressIndicator(
                progress = { (scan.index + 1f) / scan.total },
                color = CarColors.Accent,
                trackColor = dim.copy(alpha = 0.3f),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

// --- Modern ----------------------------------------------------------------------------------------------------------

/** The modern look's DAB+ radio: now-playing card on the left, favourites or all the stations on the right. */
@Composable
internal fun DabRadioScreen(
    s: RadioState,
    send: (String, Int?) -> Unit,
    onSettings: () -> Unit,
    onSource: (Source) -> Unit,
    modifier: Modifier,
) {
    PlayerLayout(
        modifier,
        { m -> DabNowPlaying(s, send, onSettings, onSource, m) },
        { m -> DabPanel(s, send, m) },
    )
}

@Composable
private fun DabNowPlaying(
    s: RadioState,
    send: (String, Int?) -> Unit,
    onSettings: () -> Unit,
    onSource: (Source) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val active = s.source == Source.DAB
    val st = s.dab
    CarPanel(modifier, padding = 24.dp, verticalArrangement = Arrangement.SpaceBetween) {
        Column {
            SourceHeader(Source.DAB, s, onSource, onSettings)
            Spacer(Modifier.height(HEADER_GAP))
            Row(verticalAlignment = Alignment.CenterVertically) {
                DabPicture(if (active) s.dabSlide else null, 112.dp, rounded = true)
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        st?.name ?: stringResource(R.string.dab_radio),
                        color = CarColors.Text,
                        style = MaterialTheme.typography.headlineSmallEmphasized,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (st != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(dabInfo(st), color = CarColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (active && s.dabWanted && s.dabStatus != DabStatus.NO_DONGLE) {
                                Spacer(Modifier.width(10.dp))
                                SignalBars(s.dabBars, CarColors.Text, CarColors.TextDim.copy(alpha = 0.4f))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(dabShownLine(s).ifBlank { " " }, color = CarColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyButton(Icons.Default.SkipPrevious, R.string.previous) { dabStep(context, s, false) }
            PlayButton(playing = s.dabActive, waiting = s.dabActive && s.dabStatus == DabStatus.TUNING) { dabToggle(context, s, send) }
            KeyButton(Icons.Default.SkipNext, R.string.next) { dabStep(context, s, true) }
        }
    }
}

/**
 * The picture sent with the sound (slideshow) when there is one, else the tower: the same box as the FM and internet
 * logos in the modern look ([rounded]: 112 dp, 24 dp corners, 28 dp around the icon), framed in LHU-Link.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DabPicture(
    picture: android.graphics.Bitmap?,
    size: Dp,
    rounded: Boolean,
) {
    // No picture: the mast in a Material 3 Expressive shape (decorative); a slideshow picture on a rounded tile.
    Surface(
        Modifier.size(size),
        shape = if (picture != null) MaterialTheme.shapes.largeIncreased else MaterialShapes.Cookie9Sided.toShape(),
        color = if (picture != null) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.primaryContainer,
    ) {
        Box(Modifier.padding(if (picture != null) 8.dp else if (rounded) 28.dp else 1.dp), contentAlignment = Alignment.Center) {
            if (picture != null) {
                val image = remember(picture) { picture.asImageBitmap() }
                Image(image, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Default.CellTower, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/** Favourites / Stations, the star of the station playing and the scan key; help when there is nothing to show. */
@Composable
private fun DabPanel(
    s: RadioState,
    send: (String, Int?) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(if (s.dabFavourites.isEmpty()) 1 else 0) }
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
                val favourite = s.dab?.key in s.dabFavourites
                CarIconButton(
                    if (favourite) Icons.Default.Star else Icons.Default.StarBorder,
                    stringResource(R.string.toggle_favorite),
                    tint = if (favourite) CarColors.Accent else CarColors.Text,
                    enabled = s.dab != null,
                ) { send(FmService.ACTION_DAB_FAVOURITE, null) }
                if (s.dabStatus == DabStatus.SCANNING) {
                    Box(Modifier.size(TOUCH), contentAlignment = Alignment.Center) {
                        CarLoading()
                    }
                } else {
                    val canScan = s.dabStatus != DabStatus.NO_DONGLE && s.dabStatus != DabStatus.UNSUPPORTED
                    CarIconButton(Icons.Default.Refresh, stringResource(R.string.dab_scan), tint = if (canScan) CarColors.Text else CarColors.TextDim, enabled = canScan) {
                        send(FmService.ACTION_DAB_SCAN, null)
                    }
                }
            }
        }
        Spacer(Modifier.height(PANEL_GAP))
        val list = if (tab == 0) s.dabOrdered.filter { it.key in s.dabFavourites } else s.dabStations
        when {
            s.dabStatus == DabStatus.SCANNING || (s.dabStations.isEmpty() && s.dabStatus != DabStatus.READY) ->
                DabHelp(s, CarColors.Text, CarColors.TextDim, Modifier.padding(16.dp))

            list.isEmpty() ->
                Text(
                    stringResource(if (tab == 0 && s.dabStations.isNotEmpty()) R.string.no_favorites else R.string.dab_no_stations),
                    color = CarColors.TextDim,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp),
                )

            else ->
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(170.dp),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(list, key = { it.key }) { st ->
                        DabTile(st, selected = s.source == Source.DAB && s.dab?.key == st.key) { FmService.playDab(context, st.key) }
                    }
                }
        }
    }
}

@Composable
private fun DabTile(
    st: DabStation,
    selected: Boolean,
    onClick: () -> Unit,
) {
    CarTile(onClick = onClick, selected = selected, modifier = Modifier.fillMaxWidth().height(96.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
            val fg = if (selected) CarColors.OnAccent else CarColors.Text
            Text(st.name, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(st.ensemble, st.channel).filter { it.isNotBlank() }.joinToString(" · "), color = fg.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
