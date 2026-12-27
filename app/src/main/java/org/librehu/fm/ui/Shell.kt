package org.librehu.fm.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.Normalizer
import java.util.Locale
import org.librehu.fm.AudioMode
import org.librehu.fm.Band
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioSettings
import org.librehu.fm.RadioState
import org.librehu.fm.Settings
import org.librehu.fm.Source
import org.librehu.fm.WebQuality
import org.librehu.fm.hd.HdStick
import org.librehu.fm.pmr.pmrChannelName

/*
 * The app's frame, the same as LibreHU-service's (its ui/Shell.kt and ui/SettingsSearch.kt) and LibreHU Dashcam's, as
 * every LibreHU app since 21/12/2026 (« je veux que toute les applications ressemble au service avec la barre de
 * recherche ») : on a large screen the menu on the left (the app's name, the search, the categories with their
 * coloured badge and a summary) and the page on the right in a rounded surface; on a phone one column (the menu, then
 * the page with Back). The radio itself (FM, DAB+, internet) needs the whole screen: it opens full screen with a
 * « Menu » button back to this frame.
 */

/** Categories of the menu, in order. [source]: a radio source, opened full screen. */
enum class Category(
    val label: Int,
    val icon: ImageVector,
    val source: Source? = null,
) {
    FM(R.string.source_fm, Icons.Filled.Radio, Source.FM),
    HD(R.string.source_hd, Icons.Filled.GraphicEq, Source.HD),
    DAB(R.string.source_dab, Icons.Filled.CellTower, Source.DAB),
    PMR(R.string.source_pmr, Icons.Filled.RecordVoiceOver, Source.PMR),
    WEB(R.string.source_web, Icons.Filled.Public, Source.WEB),
    RDS(R.string.set_rds, Icons.Filled.Subtitles),
    REGION(R.string.set_region, Icons.Filled.Language),
    AUDIO(R.string.set_audio, Icons.Filled.Speaker),
    RECEPTION(R.string.set_reception, Icons.Filled.SettingsInputAntenna),
    WEB_SETTINGS(R.string.set_web, Icons.Filled.Wifi),
    LOGOS(R.string.set_logos, Icons.Filled.Image),
    HISTORY(R.string.set_history, Icons.Filled.History),
    LOG(R.string.set_log, Icons.Filled.BugReport),
    ABOUT(R.string.info_title, Icons.Filled.Info),
    ;

    companion object {
        /**
         * The categories shown. DAB+ too before any dongle was plugged in (its page says which dongles work and to plug
         * one in): hidden until then, the USB DAB+ support could not be found. HD Radio only where it is on air, the
         * PMR446 walkie-talkies only where the band is theirs.
         */
        fun shown(
            s: RadioState,
            settings: Settings,
        ): List<Category> =
            entries.filter {
                when (it) {
                    HD -> s.source == Source.HD || (settings.hdRadio && settings.band.rbds)
                    PMR -> s.source == Source.PMR || settings.band.pmr
                    else -> true
                }
            }

        fun of(source: Source): Category = entries.first { it.source == source }
    }
}

/**
 * The whole app: a radio source full screen, or the menu frame with a settings page. [send] reaches the radio
 * service; [onExportLog] opens the file picker of the log export.
 */
@Composable
fun AppShell(
    send: (String, Int?) -> Unit,
    onExportLog: () -> Unit,
) {
    val radio by FmService.state.collectAsStateWithLifecycle()
    // The activity handles configuration changes itself (manifest): plain state survives the headlights' night mode.
    var full by remember { mutableStateOf<Source?>(radio.source) }
    /** The source of the last full screen: where Back from the menu goes. */
    var last by remember { mutableStateOf(radio.source) }
    var page by remember { mutableStateOf(Category.RDS) }
    var query by remember { mutableStateOf("") }
    /** Phone: the menu is the screen (true) or a page is (false). */
    var menuShown by remember { mutableStateOf(true) }
    // The source changed (an offer touched, HD Radio lost and the FM back): the full screen follows it.
    LaunchedEffect(radio.source) {
        last = radio.source
        if (full != null) full = radio.source
    }
    val open: (Category) -> Unit = { cat ->
        query = ""
        val src = cat.source
        if (src != null) {
            full = src
            last = src
        } else {
            full = null
            page = cat
            menuShown = false
        }
    }
    val toMenu: () -> Unit = {
        full = null
        menuShown = true
    }
    // The app's background: the container colour of the service's screens.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val narrow = maxWidth < 600.dp
            BackHandler(enabled = full == null) {
                when {
                    query.isNotBlank() -> query = ""
                    narrow && !menuShown -> menuShown = true
                    else -> full = last
                }
            }
            val src = full
            if (src != null) {
                RadioScreen(send = send, shown = src, onSource = { full = it.also { s -> last = s } }, onMenu = toMenu)
                return@BoxWithConstraints
            }
            val back: (() -> Unit)? = if (narrow) ({ menuShown = true }) else null
            val content: @Composable () -> Unit = {
                if (query.isNotBlank()) SearchResults(query, open) else SettingsPage(page, back, onExportLog)
            }
            if (narrow) {
                if (menuShown || query.isNotBlank()) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                        MenuPane(radio, page, query, { query = it }, open, if (query.isBlank()) Modifier.weight(1f) else Modifier, showList = query.isBlank())
                        if (query.isNotBlank()) Box(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp)) { content() }
                    }
                } else {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        Box(Modifier.safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp)) { content() }
                    }
                }
            } else {
                val paneWidth = if (maxWidth < 1100.dp) 360.dp else 420.dp
                Row(Modifier.fillMaxSize().safeDrawingPadding()) {
                    MenuPane(
                        radio,
                        page,
                        query,
                        { query = it },
                        open,
                        Modifier.width(paneWidth).fillMaxHeight().padding(start = 16.dp, top = 20.dp, bottom = 16.dp),
                    )
                    Surface(
                        Modifier.weight(1f).fillMaxHeight().padding(16.dp),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        Box(Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp)) { content() }
                    }
                }
            }
        }
    }
}

/** The menu: the app's name, the search, the categories (the current one marked and given the first key focus). */
@Composable
private fun MenuPane(
    radio: RadioState,
    current: Category,
    query: String,
    onQuery: (String) -> Unit,
    open: (Category) -> Unit,
    modifier: Modifier = Modifier,
    showList: Boolean = true,
) {
    val c = MaterialTheme.colorScheme
    val settings by RadioSettings.get(LocalContext.current).collectAsStateWithLifecycle()
    Column(modifier) {
        Text(
            stringResource(R.string.app_name),
            Modifier.padding(start = 16.dp, end = 8.dp),
            style = MaterialTheme.typography.headlineMedium,
            color = c.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Smaller rather than cut on a narrow pane or a phone, never under the title size (as the service).
            autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = MaterialTheme.typography.headlineMedium.fontSize),
        )
        Spacer(Modifier.height(12.dp))
        SearchField(query, onQuery, Modifier.padding(end = 8.dp))
        Spacer(Modifier.height(12.dp))
        if (showList) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (cat in Category.shown(radio, settings)) {
                    CategoryRow(cat, cat == current && query.isBlank(), summary(cat, radio)) { open(cat) }
                }
            }
        }
    }
}

/** One line under a category, as Android's Settings: what plays, or the setting's state. */
@Composable
private fun summary(
    cat: Category,
    radio: RadioState,
): String {
    val context = LocalContext.current
    val s by RadioSettings.get(context).collectAsStateWithLifecycle()
    // « ON » / « OFF » of the kit, in sentence case under a category name (as Android's Settings: « On »).
    val on = stringResource(R.string.kit_on).lowercase().replaceFirstChar { it.titlecase() }
    val off = stringResource(R.string.kit_off).lowercase().replaceFirstChar { it.titlecase() }
    val onOff: (Boolean) -> String = { if (it) on else off }
    return when (cat) {
        Category.FM ->
            when {
                radio.source == org.librehu.fm.Source.FM && radio.poweredOn -> Band.format(radio.frequency) + " MHz" + radio.title.let { if (it.isBlank()) "" else " · $it" }
                else -> stringResource(R.string.off)
            }
        Category.WEB -> radio.web?.name.orEmpty()
        Category.HD ->
            when {
                radio.hdActive -> radio.hdTitle
                radio.hd.stick || radio.hdStick != HdStick.NONE -> ""
                else -> stringResource(R.string.hd_no_stick)
            }
        Category.PMR ->
            when {
                radio.pmrActive -> pmrChannelName(context, radio.pmrChannel)
                radio.pmrStick -> ""
                else -> stringResource(R.string.hd_no_stick)
            }
        Category.DAB -> radio.dab?.name ?: if (radio.dabAvailable) "" else stringResource(R.string.dab_no_dongle)
        Category.RDS -> onOff(s.rds)
        Category.REGION -> regionName(s.band)
        Category.AUDIO ->
            stringResource(
                when (s.audioMode) {
                    AudioMode.AUTO -> R.string.set_audio_auto
                    AudioMode.PATCH -> R.string.set_audio_patch
                    AudioMode.RENDER -> R.string.set_audio_render
                },
            )
        Category.WEB_SETTINGS -> stringResource(if (s.webQuality == WebQuality.ECO) R.string.set_web_eco else R.string.set_web_best)
        Category.LOGOS -> onOff(s.logos)
        else -> ""
    }
}

/** Badge colours, as the service's categories: three containers in turn, by kind of page. */
@Composable
private fun badge(cat: Category): Pair<Color, Color> {
    val c = MaterialTheme.colorScheme
    return when {
        cat.source != null -> c.primaryContainer to c.onPrimaryContainer
        cat == Category.LOG || cat == Category.ABOUT || cat == Category.HISTORY -> c.tertiaryContainer to c.onTertiaryContainer
        else -> c.secondaryContainer to c.onSecondaryContainer
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CategoryRow(
    cat: Category,
    selected: Boolean,
    summary: String,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val (bg, fg) = badge(cat)
    // The current category: scrolled into view, and the first focus for the wheel and front keys.
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) { if (selected) runCatching { view.bringIntoView() } }
    // M3E list item that can be selected (corners morph on press, 16 dp when chosen, m3.material.io Lists > Specs).
    ListItem(
        selected = selected,
        onClick = onClick,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(end = 8.dp)
                .bringIntoViewRequester(view)
                .then(if (selected) Modifier.initialFocus(cat) else Modifier)
                .heightIn(min = 88.dp)
                .kitFocus(MaterialTheme.shapes.large)
                .semantics { role = Role.Tab },
        leadingContent = {
            Surface(Modifier.size(52.dp), shape = CircleShape, color = bg, contentColor = fg) {
                Box(contentAlignment = Alignment.Center) { Icon(cat.icon, null, modifier = Modifier.size(28.dp)) }
            }
        },
        supportingContent =
            if (summary.isNotEmpty()) {
                { Text(summary, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            } else {
                null
            },
        verticalAlignment = Alignment.CenterVertically,
        shapes = ListItemDefaults.segmentedShapes(0, 1),
        colors =
            ListItemDefaults.segmentedColors(
                containerColor = Color.Transparent,
                contentColor = c.onSurface,
                supportingContentColor = c.onSurfaceVariant,
                selectedContainerColor = c.secondaryContainer,
                selectedContentColor = c.onSecondaryContainer,
                selectedSupportingContentColor = c.onSecondaryContainer,
            ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // Two lines: « Enregistrement et stockage » was cut on a 360 dp pane and on a phone.
        Text(stringResource(cat.label), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The search field, as the service's: the Material search bar's input field (Material 3 Expressive) in a pill on the
 * highest container (56 dp, m3.material.io Search > Specs), text at the body size. Clearing the text also leaves the field (keyboard closed).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchField(
    query: String,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: Int = R.string.search_hint,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val c = MaterialTheme.colorScheme
    val shape = SearchBarDefaults.inputFieldShape
    // M3E search bar: 56 dp high (m3.material.io Search > Specs).
    Surface(modifier.fillMaxWidth().kitFocus(shape), shape = shape, color = c.surfaceContainerHighest) {
        CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyLarge) {
            SearchBarDefaults.InputField(
                query = query,
                onQueryChange = onQuery,
                // The results are already there: the key only makes room for them.
                onSearch = { keyboard?.hide() },
                expanded = query.isNotBlank(),
                onExpandedChange = {},
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    // Smaller (down to 20 sp) rather than cut on a narrow pane.
                    Text(
                        stringResource(hint),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        autoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = MaterialTheme.typography.bodyLarge.fontSize),
                    )
                },
                leadingIcon = { Icon(Icons.Filled.Search, null, tint = c.onSurfaceVariant) },
                // None while empty: its place (76 dp) then goes to the hint.
                trailingIcon =
                    if (query.isEmpty()) {
                        null
                    } else {
                        { CarIconButton(Icons.Filled.Close, stringResource(R.string.search_clear), tint = c.onSurface) { onQuery("") } }
                    },
                colors =
                    SearchBarDefaults.inputFieldColors(
                        focusedTextColor = c.onSurface,
                        unfocusedTextColor = c.onSurface,
                        cursorColor = c.primary,
                        focusedPlaceholderColor = c.onSurfaceVariant,
                        unfocusedPlaceholderColor = c.onSurfaceVariant,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                    ),
            )
        }
    }
}

/** Something the search finds: a category or one of its settings, by the label shown on its page. */
internal class SearchEntry(
    val category: Category,
    val title: String,
    /** The category it is in (empty for a category). */
    val path: String,
    /** Title and path without case nor accents. */
    val text: String,
)

internal object SearchIndex {
    /** The settings of each page, by their on-screen labels (the same strings as the pages). */
    private val SETTINGS: Map<Category, List<Int>> =
        mapOf(
            Category.FM to listOf(R.string.favorites, R.string.stations, R.string.scan),
            Category.DAB to listOf(R.string.dab_scan),
            Category.WEB to listOf(R.string.web_mine, R.string.web_catalog),
            Category.RDS to
                listOf(
                    R.string.set_rds_enable, R.string.set_radio_text, R.string.set_rt_plus, R.string.set_ta, R.string.set_rds_clock,
                    R.string.set_pty, R.string.set_af, R.string.set_preset_names,
                ),
            Category.REGION to listOf(R.string.set_region_europe, R.string.set_region_americas, R.string.set_region_brazil, R.string.set_region_japan),
            Category.AUDIO to listOf(R.string.set_audio_auto, R.string.set_audio_patch, R.string.set_audio_render),
            Category.RECEPTION to
                listOf(
                    R.string.set_force_mono, R.string.set_local_search, R.string.set_antenna_power, R.string.set_one_radio, R.string.set_hd,
                    R.string.set_dab_power,
                ),
            Category.WEB_SETTINGS to listOf(R.string.set_web_best, R.string.set_web_eco, R.string.set_web_suggest),
            Category.LOGOS to
                listOf(
                    R.string.set_logos_enable, R.string.set_logos_offline, R.string.set_server, R.string.set_country, R.string.set_library,
                    R.string.set_logos_clear_cache,
                ),
            Category.HISTORY to listOf(R.string.set_history_clear),
            Category.LOG to listOf(R.string.set_log_export),
        )

    fun normalise(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)

    fun build(
        context: Context,
        categories: List<Category> = Category.entries,
    ): List<SearchEntry> {
        val out = ArrayList<SearchEntry>()
        for (cat in categories) {
            val name = context.getString(cat.label)
            out += SearchEntry(cat, name, "", normalise(name))
            for (id in SETTINGS[cat].orEmpty()) {
                if (!settingShown(context, id)) continue
                val t = context.getString(id)
                out += SearchEntry(cat, t, name, normalise("$t $name"))
            }
        }
        return out
    }

    /** Entries holding every word of [query], best first (title starting with it, then title, then the rest). */
    fun find(
        entries: List<SearchEntry>,
        query: String,
    ): List<SearchEntry> {
        val q = normalise(query.trim())
        if (q.isEmpty()) return emptyList()
        val words = q.split(Regex("\\s+"))
        return entries
            .filter { e -> words.all { e.text.contains(it) } }
            .sortedBy { e ->
                val t = normalise(e.title)
                when {
                    t.startsWith(q) -> 0
                    t.contains(q) -> 1
                    else -> 2
                } * 10 + (if (e.path.isEmpty()) 0 else 1)
            }.distinctBy { it.category to it.title }
    }
}

/** Results: each opens its page (a radio source full screen). */
@Composable
private fun SearchResults(
    query: String,
    open: (Category) -> Unit,
) {
    val context = LocalContext.current
    val radio by FmService.state.collectAsStateWithLifecycle()
    val settings by RadioSettings.get(context).collectAsStateWithLifecycle()
    val all = remember(radio.dabAvailable, radio.dabStatus, settings) { SearchIndex.build(context, Category.shown(radio, settings)) }
    val hits = remember(query, all) { SearchIndex.find(all, query) }
    if (hits.isEmpty()) {
        Text(
            stringResource(R.string.search_empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 16.dp),
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(hits, key = { it.category.name + "/" + it.title }) { e -> ResultRow(e) { open(e.category) } }
    }
}

@Composable
private fun ResultRow(
    e: SearchEntry,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    CarTile(
        onClick = onClick,
        shape = MaterialTheme.shapes.largeIncreased,
        color = Color.Transparent,
        contentColor = c.onSurface,
        modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(e.category.icon, null, tint = c.onSurfaceVariant, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, style = MaterialTheme.typography.bodyLarge, color = c.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (e.path.isNotEmpty()) Text(e.path, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Page title as LibreHU-service's pages (headline, two lines rather than cut), with Back when [onBack] is given. */
@Composable
fun PageHeader(
    title: String,
    onBack: (() -> Unit)?,
) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = KIT_TARGET), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            CarIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = c.onSurface, onClick = onBack)
            Spacer(Modifier.width(8.dp))
        }
        Text(title, style = MaterialTheme.typography.headlineMedium, color = c.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * « Menu »: from the radio (full screen) to the menu with the search, the sources and the settings. Material 3
 * Expressive tonal button, size M as the tabs beside it (shape morph on press); [compact]: the icon only (its name for a screen reader), where the
 * source switch needs the room.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MenuButton(
    compact: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(R.string.menu)
    if (compact) {
        FilledTonalIconButton(
            onClick = onClick,
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.minimumInteractiveComponentSize().size(IconButtonDefaults.mediumContainerSize()).kitFocus(CircleShape),
        ) { Icon(Icons.Filled.Menu, label, modifier = Modifier.size(IconButtonDefaults.mediumIconSize)) }
    } else {
        FilledTonalButton(
            onClick = onClick,
            shapes = ButtonDefaults.shapesFor(SIZE_M),
            modifier = Modifier.heightIn(min = SIZE_M).kitFocus(CircleShape),
            contentPadding = ButtonDefaults.contentPaddingFor(SIZE_M),
        ) {
            Icon(Icons.Filled.Menu, null, modifier = Modifier.size(ButtonDefaults.iconSizeFor(SIZE_M)))
            Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(SIZE_M)))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}
