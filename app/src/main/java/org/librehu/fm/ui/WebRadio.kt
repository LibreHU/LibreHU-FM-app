package org.librehu.fm.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.librehu.fm.Band
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioState
import org.librehu.fm.Source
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
        // DAB+ once a dongle was plugged in (or stations were found with one).
        // DAB+ also while its page is shown from the menu without a dongle (it says what to plug in).
        val sources = listOfNotNull(Source.FM, if (s.dabAvailable || shown == Source.DAB) Source.DAB else null, Source.WEB)
        CarTabs(
            sources.map { src ->
                when (src) {
                    Source.FM -> CarTab(stringResource(R.string.source_fm), Icons.Default.Radio, dot = playing == src)
                    Source.DAB -> CarTab(stringResource(R.string.source_dab), Icons.Default.CellTower, dot = playing == src)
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

/**
 * Segmented choice of the modern look, the chosen one lit: [TOUCH] high, Google's minimum touch target in a car
 * (Design for Driving, Sizing: 76 x 76 dp). The names get smaller together rather than being cut.
 */
@Composable
internal fun CarTabs(
    tabs: List<CarTab>,
    selected: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    BoxWithConstraints(
        modifier
            .height(TOUCH)
            .clip(RoundedCornerShape(50))
            .background(CarColors.SurfaceHigh)
            .padding(4.dp),
    ) {
        // One size for all the names: the biggest (24 sp down to the car minimum) at which each fits its segment; when
        // it does not, the icons make room, then the names go on two lines (« Stations / internet »). The minimum is
        // 20 sp at the normal font size, less with a larger one (20 sp seen at least: 16 sp at 130 %).
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val floor = kotlin.math.ceil(20f / density.fontScale).toInt().coerceIn(14, 20)
        val labels = tabs.map { it.label }
        fun room(icons: Boolean) =
            with(density) {
                val extra = 24.dp + (if (icons && tabs.any { it.icon != null }) 38.dp else 0.dp) + (if (tabs.any { it.dot }) 20.dp else 0.dp)
                (maxWidth / tabs.size - extra).roundToPx()
            }
        fun style(sp: Int) = TextStyle(fontFamily = GoogleSans, fontSize = sp.sp, fontWeight = FontWeight.Medium, lineHeight = 1.1.em)
        val (size, icons, lines) =
            remember(labels, maxWidth, density) {
                fun oneLine(room: Int) = (24 downTo floor).firstOrNull { sp -> labels.all { measurer.measure(it, style(sp), maxLines = 1).size.width <= room } }
                val height = with(density) { (TOUCH - 8.dp).roundToPx() }
                fun twoLines(room: Int) =
                    (24 downTo floor).firstOrNull { sp ->
                        labels.all { l ->
                            // Whole words only: a word broken in the middle reads worse than a smaller size.
                            l.split(' ').all { w -> measurer.measure(w, style(sp), maxLines = 1).size.width <= room } &&
                                measurer.measure(l, style(sp), constraints = androidx.compose.ui.unit.Constraints(maxWidth = room.coerceAtLeast(1))).let {
                                    it.lineCount <= 2 && it.size.height <= height
                                }
                        }
                    }
                oneLine(room(true))?.let { Triple(it, true, 1) }
                    ?: oneLine(room(false))?.let { Triple(it, false, 1) }
                    ?: twoLines(room(false))?.let { Triple(it, false, 2) }
                    ?: Triple(floor, false, 1)
            }
        Row(Modifier.fillMaxSize()) {
            tabs.forEachIndexed { i, t ->
                val chosen = i == selected
                val fg = if (chosen) CarColors.OnAccent else CarColors.Text
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(50))
                        .background(if (chosen) CarColors.Accent else Color.Transparent)
                        .kitFocus(RoundedCornerShape(50))
                        .selectable(selected = chosen, role = Role.Tab) { onSelect(i) }
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (t.icon != null && icons) {
                        Icon(t.icon, contentDescription = null, tint = fg, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        t.label,
                        color = fg,
                        fontSize = size.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 1.1.em,
                        textAlign = TextAlign.Center,
                        maxLines = lines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (t.dot) {
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(if (chosen) CarColors.OnAccent else CarColors.Accent),
                        )
                    }
                }
            }
        }
    }
}

/** Icon key of the modern look at the car touch size ([TOUCH]). */
@Composable
internal fun CarIconButton(
    icon: ImageVector,
    description: String,
    tint: Color = CarColors.Text,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(TOUCH)) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(34.dp))
    }
}

/** Touch target size in a car (Google, Design for Driving, Sizing: 76 x 76 dp at least). */
internal val TOUCH = 76.dp

/** Space under the source switch, before the logo and the station name (the two must not look stuck together). */
internal val HEADER_GAP = 32.dp

/** Space under the tabs of a panel, before its tiles. */
internal val PANEL_GAP = 20.dp

/** The modern look's internet radio: now-playing card on the left, saved stations or the catalogue on the right. */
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
    Column(
        modifier =
            modifier
                .clip(RoundedCornerShape(28.dp))
                .background(CarColors.Surface)
                .padding(24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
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
                        fontSize = 34.sp,
                        lineHeight = 40.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (s.webCanSave && current != null) {
                        TextButton(onClick = { FmService.addWebStations(context, listOf(current)) }, modifier = Modifier.heightIn(min = TOUCH)) {
                            Icon(Icons.Default.StarBorder, contentDescription = null, tint = CarColors.Accent, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.web_save), color = CarColors.Accent, fontSize = 20.sp)
                        }
                    }
                    val audio = webAudio(s)
                    if (audio.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            audio,
                            color = CarColors.TextDim,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(CarColors.SurfaceHigh)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(webStatus(s).ifBlank { " " }, color = CarColors.TextDim, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
            WebRoundButton(Icons.Default.SkipPrevious, R.string.previous) { if (active) send(FmService.ACTION_PREVIOUS, null) }
            Box(
                modifier =
                    Modifier
                        .size(96.dp)
                        // First focus of the wheel and front keys: play / pause.
                        .initialFocus()
                        .clip(CircleShape)
                        .background(CarColors.Accent)
                        .clickable { webToggle(context, s, send) },
                contentAlignment = Alignment.Center,
            ) {
                if (s.webActive && !s.webPlaying) {
                    CircularProgressIndicator(color = CarColors.OnAccent, modifier = Modifier.size(40.dp))
                } else {
                    Icon(
                        if (s.webActive) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (s.webActive) R.string.pause else R.string.play),
                        tint = CarColors.OnAccent,
                        modifier = Modifier.size(52.dp),
                    )
                }
            }
            WebRoundButton(Icons.Default.SkipNext, R.string.next) { if (active) send(FmService.ACTION_NEXT, null) }
        }
    }
}

@Composable
private fun WebLogo(
    logo: android.graphics.Bitmap?,
    name: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(112.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(if (logo != null) Color.White else CarColors.SurfaceHigh)
                .clickable(onClick = onClick)
                .padding(if (logo != null) 8.dp else 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (logo != null) {
            val image = remember(logo) { logo.asImageBitmap() }
            Image(image, contentDescription = name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Default.Public, contentDescription = null, tint = CarColors.Accent, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
internal fun WebRoundButton(
    icon: ImageVector,
    label: Int,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(TOUCH)
                .clip(CircleShape)
                .background(CarColors.SurfaceHigh)
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = stringResource(label), tint = CarColors.Text, modifier = Modifier.size(36.dp))
    }
}

/**
 * Internet stations saved (a touch plays one, a long press offers to remove it; "+" adds one by its address, the file
 * button imports an M3U / PLS file), or the catalogue.
 */
@Composable
private fun WebPanel(
    s: RadioState,
    ui: WebUi,
    modifier: Modifier,
) {
    val context = LocalContext.current
    var catalogTab by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier =
            modifier
                .clip(RoundedCornerShape(28.dp))
                .background(CarColors.Surface)
                .padding(16.dp),
    ) {
        PanelHeader(
            { m ->
                    CarTabs(
                        listOf(CarTab(stringResource(R.string.web_stations)), CarTab(stringResource(R.string.web_catalog))),
                        if (catalogTab) 1 else 0,
                        m,
                    ) { catalogTab = it == 1 }
            },
        ) {
            if (!catalogTab) {
                Row {
                    CarIconButton(Icons.Default.Add, stringResource(R.string.web_add)) { ui.adding = true }
                    CarIconButton(Icons.Default.FileOpen, stringResource(R.string.web_import)) { ui.import() }
                }
            }
        }
        Spacer(Modifier.height(PANEL_GAP))
        if (catalogTab) {
            WebCatalogView(s)
        } else if (s.webStations.isEmpty()) {
            Text(stringResource(R.string.web_no_stations), color = CarColors.TextDim, fontSize = 20.sp, modifier = Modifier.padding(16.dp))
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(170.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(s.webStations, key = { it.id }) { st ->
                    WebTile(
                        st,
                        selected = s.source == Source.WEB && s.web?.id == st.id,
                        onClick = { FmService.playWeb(context, st.id) },
                        onLongClick = { ui.removing = st },
                    )
                }
            }
        }
    }
}

@Composable
private fun WebTile(
    st: WebStation,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(if (selected) CarColors.Accent else CarColors.SurfaceHigh)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        val fg = if (selected) CarColors.OnAccent else CarColors.Text
        Text(st.name, color = fg, fontSize = 20.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val info = stationAudio(st.codec, st.bitrate).let { if (it.isNotBlank() && st.bitrate > 0) "$it kbit/s" else it }
        if (info.isNotBlank()) Text(info, color = fg, fontSize = 20.sp, maxLines = 1)
    }
}

/** A line with an icon and a text in the accent colour, touched to act: offer of a stream, back to FM. */
@Composable
internal fun OfferChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .heightIn(min = TOUCH)
                .clip(RoundedCornerShape(50))
                .background(CarColors.SurfaceHigh)
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = CarColors.Accent, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = CarColors.Text, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
