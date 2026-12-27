@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package org.librehu.fm.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.librehu.fm.Band
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioSettings
import org.librehu.fm.RadioState
import org.librehu.fm.Source
import org.librehu.fm.web.Catalogs
import org.librehu.fm.web.WebStation

/**
 * Top of the now-playing card: the "FM | Internet" switch (what the screen shows; the source changes on play, a dot
 * marks the source that plays) and the settings key.
 */
@Composable
internal fun SourceHeader(
    shown: Source,
    s: RadioState,
    onSource: (Source) -> Unit,
    onSettings: () -> Unit,
) {
    // « Menu » with its name where there is room, its icon alone on a narrow card (a phone).
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 520.dp
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val playing = if (s.playing) s.source else null
            // DAB+ once a dongle was plugged in (or stations were found with one),
            // also while its page is shown from the menu without a dongle (it says what to plug in).
            val sources =
                listOfNotNull(
                    Source.FM,
                    if (s.hdAvailable || shown == Source.HD) Source.HD else null,
                    if (s.dabAvailable || shown == Source.DAB) Source.DAB else null,
                    if (s.pmrAvailable || shown == Source.PMR) Source.PMR else null,
                    Source.WEB,
                )
            CarTabs(
                sources.map { src ->
                    when (src) {
                        Source.FM -> CarTab(stringResource(R.string.source_fm), Icons.Default.Radio, dot = playing == src)
                        Source.HD -> CarTab("HD", Icons.Default.GraphicEq, dot = playing == src)
                        Source.DAB -> CarTab(stringResource(R.string.source_dab), Icons.Default.CellTower, dot = playing == src)
                        Source.PMR -> CarTab("PMR", Icons.Default.RecordVoiceOver, dot = playing == src)
                        Source.WEB -> CarTab(stringResource(R.string.source_web), Icons.Default.Public, dot = playing == src)
                    }
                },
                sources.indexOf(shown).coerceAtLeast(0),
                Modifier.weight(1f).widthIn(max = if (sources.size > 2) 560.dp else 440.dp),
            ) { onSource(sources[it]) }
            MenuButton(compact, onSettings)
        }
    }
}

/** A choice of [CarTabs]: its name, an icon, a dot (the source that plays). */
internal class CarTab(
    val label: String,
    val icon: ImageVector? = null,
    val dot: Boolean = false,
)

/** Touch target size in a car (Google, Design for Driving, Sizing: 76 x 76 dp at least). */
internal val TOUCH = 76.dp

/** Space under the source switch, before the logo and the station name (the two must not look stuck together). */
internal val HEADER_GAP = 32.dp

/** Space under the tabs of a panel, before its tiles. */
internal val PANEL_GAP = 20.dp

/** The internet radio: now-playing card on the left, saved stations or the catalogue on the right. */
@Composable
internal fun WebRadioScreen(
    s: RadioState,
    send: (String, Int?) -> Unit,
    onSettings: () -> Unit,
    onSource: (Source) -> Unit,
    modifier: Modifier,
) {
    val ui = rememberWebUi()
    PlayerLayout(
        modifier,
        { m -> WebNowPlaying(s, send, onSettings, onSource, ui, m) },
        { m -> WebPanel(s, ui, m) },
    )
    WebDialogs(ui)
}

/** Now-playing card of an internet station: logo, name, song title from the stream, audio of the stream, controls. */
@Composable
private fun WebNowPlaying(
    s: RadioState,
    send: (String, Int?) -> Unit,
    onSettings: () -> Unit,
    onSource: (Source) -> Unit,
    ui: WebUi,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val current = s.web
    val active = s.source == Source.WEB
    CarPanel(modifier, padding = 24.dp, verticalArrangement = Arrangement.SpaceBetween) {
        Column {
            SourceHeader(Source.WEB, s, onSource, onSettings)
            Spacer(Modifier.height(HEADER_GAP))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // A touch: choose a picture as the station's logo (or go back to the automatic one).
                WebLogo(if (active) s.webLogo else null, current?.name.orEmpty()) { if (current != null) ui.logoFor = current }
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        current?.name ?: stringResource(R.string.web_none),
                        color = CarColors.Text,
                        style = MaterialTheme.typography.headlineSmallEmphasized,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (s.webCanSave && current != null) {
                        TextButton(
                            shapes = ButtonDefaults.shapesFor(SIZE_M),
                            onClick = { FmService.addWebStations(context, listOf(current)) },
                            modifier = Modifier.heightIn(min = SIZE_M),
                            contentPadding = ButtonDefaults.contentPaddingFor(SIZE_M),
                        ) {
                            Icon(Icons.Default.StarBorder, contentDescription = null, tint = CarColors.Accent, modifier = Modifier.size(ButtonDefaults.iconSizeFor(SIZE_M)))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.web_save), color = CarColors.Accent, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    val audio = webAudio(s)
                    if (audio.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        StatusPill(audio)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(webStatus(s).ifBlank { " " }, color = CarColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // Switched from an FM station (its internet stream): one touch goes back to it.
            if (active && s.webFromFm != 0) {
                Spacer(Modifier.height(8.dp))
                OfferChip(Icons.Default.Radio, stringResource(R.string.web_back_to_fm, Band.format(s.webFromFm))) {
                    send(FmService.ACTION_TUNE, s.webFromFm)
                    send(FmService.ACTION_PLAY_FM, null)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyButton(Icons.Default.SkipPrevious, R.string.previous, enabled = active) { send(FmService.ACTION_PREVIOUS, null) }
            PlayButton(playing = s.webActive, waiting = s.webActive && !s.webPlaying, enabled = s.web != null) { webToggle(context, s, send) }
            KeyButton(Icons.Default.SkipNext, R.string.next, enabled = active) { send(FmService.ACTION_NEXT, null) }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WebLogo(
    logo: android.graphics.Bitmap?,
    name: String,
    onClick: () -> Unit,
) {
    // No logo: the globe in a Material 3 Expressive shape (decorative); a logo on a white tile.
    Surface(
        onClick = onClick,
        modifier =
            Modifier
                .size(112.dp)
                .kitFocus(MaterialTheme.shapes.largeIncreased)
                .semantics { role = androidx.compose.ui.semantics.Role.Button },
        shape = if (logo != null) MaterialTheme.shapes.largeIncreased else MaterialShapes.Cookie9Sided.toShape(),
        color = if (logo != null) Color.White else MaterialTheme.colorScheme.primaryContainer,
    ) {
        Box(Modifier.padding(if (logo != null) 8.dp else 28.dp), contentAlignment = Alignment.Center) {
            if (logo != null) {
                val image = remember(logo) { logo.asImageBitmap() }
                Image(image, contentDescription = name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Default.Public, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/**
 * « My stations »: the saved ones (a touch plays one, a long press offers to remove it), then the ones heard lately without
 * being saved, then the two other ways to add some (an address, an M3U / PLS file); or the catalogue, first as long as
 * there is nothing else to show.
 */
@Composable
private fun WebPanel(
    s: RadioState,
    ui: WebUi,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val recent = remember(s.webRecent, s.webStations) { s.webRecent.filter { r -> s.webStations.none { it.url == r.url || it.id == r.id } } }
    val catalogTab = CatalogBrowse.catalogTab ?: (s.webStations.isEmpty() && recent.isEmpty())
    CarPanel(modifier, padding = 16.dp) {
        CarTabs(
            listOf(CarTab(stringResource(R.string.web_mine)), CarTab(stringResource(R.string.web_catalog))),
            if (catalogTab) 1 else 0,
        ) { CatalogBrowse.catalogTab = it == 1 }
        if (catalogTab) {
            Spacer(Modifier.height(12.dp))
            WebCatalogView(s)
            return@CarPanel
        }
        Spacer(Modifier.height(PANEL_GAP))
        val settings by RadioSettings.get(context).collectAsStateWithLifecycle()
        val download = settings.logos && !settings.logosOffline && s.online
        // The kept list of the catalogue is read now (never downloaded from here): its tab then opens at once.
        LaunchedEffect(settings.webCountryCode) {
            withContext(Dispatchers.IO) { Catalogs.kept(context.applicationContext, settings.webCountryCode) }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(200.dp * LocalDensity.current.fontScale),
            contentPadding = PaddingValues(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (s.webStations.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.web_none), color = CarColors.TextDim, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(8.dp))
                }
            }
            items(s.webStations, key = { it.id }) { st ->
                WebTile(
                    st,
                    selected = s.source == Source.WEB && s.web?.id == st.id,
                    download = download,
                    onClick = { FmService.playWeb(context, st.id) },
                    onLongClick = { ui.removing = st },
                )
            }
            if (recent.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        stringResource(R.string.web_recent),
                        color = CarColors.TextDim,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 8.dp, top = 12.dp),
                    )
                }
                items(recent, key = { "recent:${it.id}" }) { st ->
                    WebTile(
                        st,
                        selected = s.source == Source.WEB && s.web?.id == st.id,
                        download = download,
                        onClick = { FmService.playWebStation(context, st, queue = recent) },
                        onLongClick = null,
                    )
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OfferChip(Icons.Default.Add, stringResource(R.string.web_add)) { ui.adding = true }
                    OfferChip(Icons.Default.FileOpen, stringResource(R.string.web_import)) { ui.import() }
                }
            }
        }
    }
}

@Composable
private fun WebTile(
    st: WebStation,
    selected: Boolean,
    download: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    CarTile(onClick = onClick, onLongClick = onLongClick, selected = selected, modifier = Modifier.fillMaxWidth().height(96.dp)) {
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            StationThumb(st, download)
            Text(st.name, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

/** A line with an icon and a text in the accent colour, touched to act: offer of a stream, back to FM. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OfferChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapesFor(SIZE_M),
        modifier = Modifier.heightIn(min = SIZE_M).kitFocus(CircleShape),
        contentPadding = ButtonDefaults.contentPaddingFor(SIZE_M),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(ButtonDefaults.iconSizeFor(SIZE_M)))
        Spacer(Modifier.width(12.dp))
        // Two lines rather than a cut action name (phone, large font, long languages).
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The top of a panel: its tabs, then its icon keys beside them; on a phone or with a large font the keys go under the
 * tabs, which keep the room their names need.
 */
@Composable
internal fun PanelHeader(
    tabs: @Composable (Modifier) -> Unit,
    actions: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < TOUCH * 2 + 260.dp * LocalDensity.current.fontScale
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tabs(Modifier.fillMaxWidth())
                Row { actions() }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                tabs(Modifier.weight(1f, fill = false).widthIn(max = 440.dp))
                Row { actions() }
            }
        }
    }
}
