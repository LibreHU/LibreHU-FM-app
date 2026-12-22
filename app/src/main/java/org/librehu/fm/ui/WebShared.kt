@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package org.librehu.fm.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioSettings
import org.librehu.fm.RadioState
import org.librehu.fm.Settings
import org.librehu.fm.Source
import org.librehu.fm.WebQuality
import org.librehu.fm.web.CatalogEntry
import org.librehu.fm.web.CatalogIndex
import org.librehu.fm.web.CatalogRegion
import org.librehu.fm.web.CatalogStation
import org.librehu.fm.web.CatalogStore
import org.librehu.fm.web.Catalogs
import org.librehu.fm.web.Playlists
import org.librehu.fm.web.WebCatalog
import org.librehu.fm.web.WebLogos
import org.librehu.fm.web.WebPlayer
import org.librehu.fm.web.WebStation
import java.util.Locale
import org.librehu.fm.web.WebThumbs

/*
 * What the internet radio's screens share: the windows (add a station, import a file, remove, choose a logo), the
 * texts of the now-playing line, and the catalogue (download, regions, genres, search).
 */

/** Windows of the internet radio; [WebDialogs] draws the open one. */
internal class WebUi(
    private val importLauncher: ManagedActivityResultLauncher<Array<String>, Uri?>,
) {
    var adding by mutableStateOf(false)
    var removing by mutableStateOf<WebStation?>(null)
    var logoFor by mutableStateOf<WebStation?>(null)

    /** Any type: file managers and USB keys often give playlists no MIME type, or a wrong one. */
    fun import() = importLauncher.launch(arrayOf("*/*"))
}

@Composable
internal fun rememberWebUi(): WebUi {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) importPlaylist(context, uri) }
    return remember(launcher) { WebUi(launcher) }
}

@Composable
internal fun WebDialogs(ui: WebUi) {
    val context = LocalContext.current
    // Registered all the time: the window closes before the picture picker answers.
    var logoTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            val id = logoTarget
            if (uri != null && id != null) Thread({ WebLogos.setManual(context.applicationContext, id, uri) }, "web-logo").start()
        }
    if (ui.adding) AddWebStationDialog(onDismiss = { ui.adding = false })
    ui.removing?.let { st ->
        CarAlertDialog(
            onDismissRequest = { ui.removing = null },
            title = { Text(st.name) },
            text = { Text(stringResource(R.string.web_remove_confirm)) },
            confirmButton = {
                DialogKey(stringResource(R.string.web_remove)) {
                    FmService.removeWebStation(context, st.id)
                    ui.removing = null
                }
            },
            dismissButton = { DialogKey(stringResource(android.R.string.cancel)) { ui.removing = null } },
        )
    }
    ui.logoFor?.let { st ->
        val manual = remember(st.id) { WebLogos.hasManual(context, st.id) }
        CarAlertDialog(
            onDismissRequest = { ui.logoFor = null },
            title = { Text(stringResource(R.string.web_logo_title, st.name)) },
            confirmButton = {
                DialogKey(stringResource(R.string.logo_pick)) {
                    logoTarget = st.id
                    ui.logoFor = null
                    pick.launch("image/*")
                }
            },
            dismissButton = {
                if (manual) {
                    DialogKey(stringResource(R.string.logo_auto)) {
                        ui.logoFor = null
                        WebLogos.clearManual(context, st.id)
                    }
                } else {
                    DialogKey(stringResource(android.R.string.cancel)) { ui.logoFor = null }
                }
            },
        )
    }
}

/** Key of a dialog at the car touch size ([TOUCH] high). */
@Composable
private fun DialogKey(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    TextButton(
        shapes = ButtonDefaults.shapesFor(SIZE_M),
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = SIZE_M),
        contentPadding = ButtonDefaults.contentPaddingFor(SIZE_M),
    ) { Text(label, style = MaterialTheme.typography.labelMedium) }
}

/** The internet station is the source and the user wants it to play (it may be connecting). */
internal val RadioState.webActive: Boolean get() = source == Source.WEB && webWanted

/** The station shown is not in the saved list (catalogue, FM offer): it can be saved. */
internal val RadioState.webCanSave: Boolean get() = web != null && webStations.none { it.url == web.url }

/** Codec and bitrate of the stream played ("AAC 128 kbit/s"), from the stream itself; "" when unknown. */
internal fun webAudio(s: RadioState): String =
    if (s.source != Source.WEB) "" else listOf(s.webCodec, if (s.webBitrate > 0) "${s.webBitrate} kbit/s" else "").filter { it.isNotBlank() }.joinToString(" ")

/** The line under the station name: connection, reconnection, song title, or off. */
@Composable
internal fun webStatus(s: RadioState): String =
    when {
        s.source != Source.WEB || !s.webWanted -> if (s.web == null) "" else stringResource(R.string.off)
        s.webRetrying -> stringResource(R.string.web_reconnecting)
        s.webBuffering && !s.webPlaying -> stringResource(R.string.web_connecting)
        else -> s.webTitle
    }

/** Play / pause of the internet station shown (the last one, or the first saved). */
internal fun webToggle(
    context: Context,
    s: RadioState,
    send: (String, Int?) -> Unit,
) {
    val st = s.web
    when {
        s.webActive -> send(FmService.ACTION_PAUSE, null)
        st != null -> FmService.playWebStation(context, st)
    }
}

/** Text of the FM screen's offer of the station's internet stream. */
@Composable
internal fun offerText(st: WebStation): String {
    val audio = listOf(st.codec, if (st.bitrate > 0) "${st.bitrate} kbit/s" else "").filter { it.isNotBlank() }.joinToString(" ")
    return if (audio.isBlank()) stringResource(R.string.web_offer) else stringResource(R.string.web_offer_audio, audio)
}

/** The FM station's internet stream is offered: radio on, internet working, a stream found. */
internal val RadioState.webOffer: WebStation? get() = fmWeb?.takeIf { poweredOn && online }

// --- Add, import ---------------------------------------------------------------------------------------------------

/** Station added by hand: its address (stream, or M3U / PLS link) and a name (the address's host when left empty). */
@Composable
private fun AddWebStationDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    val valid = Playlists.isStreamUrl(url.trim())
    CarAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.web_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.web_add_hint), color = CarColors.TextDim, style = MaterialTheme.typography.bodySmall)
                WebField(url, { url = it }, stringResource(R.string.web_address), "https://…", KeyboardType.Uri)
                WebField(name, { name = it }, stringResource(R.string.web_name), stringResource(R.string.web_name_hint), KeyboardType.Text)
            }
        },
        confirmButton = {
            DialogKey(stringResource(R.string.web_add_confirm), enabled = valid) {
                val u = url.trim()
                FmService.addWebStations(context, listOf(WebStation(name = name.trim().ifBlank { Playlists.nameFromUrl(u) }, url = u)))
                onDismiss()
            }
        },
        dismissButton = { DialogKey(stringResource(android.R.string.cancel), onClick = onDismiss) },
    )
}

/** A text field in the colours of the look (white on black in the car styles). */
@Composable
internal fun WebField(
    value: String,
    onValue: (String) -> Unit,
    label: String?,
    placeholder: String,
    type: KeyboardType,
    modifier: Modifier = Modifier.fillMaxWidth(),
    imeAction: ImeAction = ImeAction.Next,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = label?.let { { Text(it) } },
        placeholder = { Text(placeholder) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = imeAction),
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedTextColor = CarColors.Text,
                unfocusedTextColor = CarColors.Text,
                focusedBorderColor = CarColors.Accent,
                unfocusedBorderColor = CarColors.TextDim,
                focusedLabelColor = CarColors.Accent,
                unfocusedLabelColor = CarColors.TextDim,
                focusedPlaceholderColor = CarColors.TextDim,
                unfocusedPlaceholderColor = CarColors.TextDim,
                cursorColor = CarColors.Accent,
            ),
        modifier = modifier,
    )
}

/** Every station of an M3U / PLS file, added to the list (names from #EXTINF / TitleN, else the host). */
private fun importPlaylist(
    context: Context,
    uri: Uri,
) {
    Thread({
        val stations =
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { input -> input.readNBytesCompat(MAX_IMPORT_BYTES) } ?: ByteArray(0)
                Playlists.parse(WebPlayer.decode(bytes)).map { e -> WebStation(name = e.name.ifBlank { Playlists.nameFromUrl(e.url) }, url = e.url) }
            } catch (_: Exception) {
                emptyList()
            }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            FmService.addWebStations(context, stations)
            val msg =
                if (stations.isEmpty()) {
                    context.getString(R.string.web_import_none)
                } else {
                    context.resources.getQuantityString(R.plurals.web_imported, stations.size, stations.size)
                }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }, "web-import").start()
}

/** A playlist is a few kilobytes: a big file chosen by mistake is not read whole. */
private const val MAX_IMPORT_BYTES = 4 * 1024 * 1024

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (out.size() < max) {
        val n = read(buf)
        if (n < 0) break
        out.write(buf, 0, minOf(n, max - out.size()))
    }
    return out.toByteArray()
}

// --- Catalogue -----------------------------------------------------------------------------------------------------

/** The search and the filters a list was worked out for. */
internal data class CatalogFor(
    val index: CatalogIndex? = null,
    val quality: WebQuality = WebQuality.BEST,
    val region: String? = null,
    val genre: String? = null,
    val query: String = "",
)

/**
 * What the user was looking at in the internet stations, kept while the app runs: coming back shows the same tab,
 * filters, list and place at once.
 */
internal object CatalogBrowse {
    /** The tab chosen; null until then (the catalogue when nothing is saved yet). */
    var catalogTab by mutableStateOf<Boolean?>(null)
    var filtersOpen by mutableStateOf(false)
    var region by mutableStateOf<String?>(null)
    var genre by mutableStateOf<String?>(null)
    var query by mutableStateOf("")

    /** The country the region and the genre belong to. */
    var country = ""

    /** The last list worked out, and what for. */
    var shown by mutableStateOf(CatalogFor() to emptyList<CatalogEntry>())
    var firstItem = 0
    var firstOffset = 0

    /** What the place in the list belongs to: the list and the filters unfolded or not. */
    var place: Any? = null

    val filtered: Boolean get() = region != null || genre != null

    fun clearFilters() {
        region = null
        genre = null
    }
}

/** The list of a country as the screen shows it, and the choices of its filters. */
internal class CatalogUi(
    val country: String,
    private val home: String,
    private val index: CatalogIndex?,
    private val countries: List<Pair<String, Int>>,
    val shownFor: CatalogFor,
    val entries: List<CatalogEntry>,
    val loading: Boolean,
    val failed: Boolean,
    /** The settings allow the station logos to be downloaded. */
    val logos: Boolean,
    val refresh: () -> Unit,
    val setCountry: (String) -> Unit,
) {
    /** There is a list (from the head unit or just downloaded). */
    val kept: Boolean get() = index != null

    /** [entries] are those of the list in use: none means that nothing matches. */
    val ready: Boolean get() = index != null && shownFor.index === index

    /** Region of a station when it has one (shown under its name). */
    fun regionOf(st: CatalogStation): String = if (WebCatalog.regionKey(st.state, CatalogStore.englishName(country)).isEmpty()) "" else st.state

    /** The filters in use: "Jazz · Bretagne". */
    @Composable
    fun filterLine(): String =
        listOfNotNull(
            CatalogBrowse.genre?.let(::genreDisplay),
            CatalogBrowse.region?.let { key ->
                if (key == WebCatalog.NO_REGION) stringResource(R.string.web_region_none) else index?.regions?.firstOrNull { it.key == key }?.label ?: key
            },
        ).joinToString(" · ")

    /** "List of 22/12/2026", in the format of the user's language. */
    @Composable
    fun dateLine(): String =
        index?.let { stringResource(R.string.web_list_date, DateFormat.getDateInstance(DateFormat.SHORT).format(Date(it.savedAt))) }.orEmpty()

    @Composable
    fun genreMenu(): List<Pair<String?, String>> {
        val all = stringResource(R.string.web_genre_all)
        return remember(index, all) { listOf<Pair<String?, String>>(null to all) + index?.genres.orEmpty().map { it.first to "${genreDisplay(it.first)} (${it.second})" } }
    }

    @Composable
    fun regionMenu(): List<Pair<String?, String>> {
        val all = stringResource(R.string.web_region_all)
        val none = stringResource(R.string.web_region_none)
        return remember(index, all, none) {
            listOf<Pair<String?, String>>(null to all, WebCatalog.NO_REGION to none) + index?.regions.orEmpty().map { it.key to "${it.label} (${it.count})" }
        }
    }

    /** The user's country first, then the ones with the most stations; the one in use until the list arrives. */
    @Composable
    fun countryMenu(): List<Pair<String, String>> =
        remember(countries, country) {
            if (countries.isEmpty()) {
                listOf(country to countryDisplay(country))
            } else {
                countries.sortedByDescending { if (it.first == home) Int.MAX_VALUE else it.second }.map { it.first to "${countryDisplay(it.first)} (${it.second})" }
            }
        }
}

/** A country in the user's language ("France", "États-Unis"). */
internal fun countryDisplay(iso: String): String =
    runCatching { Locale.Builder().setRegion(iso).build().displayCountry }.getOrNull()?.ifBlank { null } ?: iso

/** "jazz" → "Jazz" (the tags are written in lower case). */
private fun genreDisplay(tag: String): String = tag.replaceFirstChar { it.titlecase(Locale.getDefault()) }

/**
 * The catalogue of the country of the settings ([Catalogs]: from the memory, the head unit or the network) and the
 * stations that match the search and the filters of [CatalogBrowse], worked out off the main thread.
 */
@Composable
internal fun rememberCatalogUi(online: Boolean): CatalogUi {
    val context = LocalContext.current
    val settings by RadioSettings.get(context).collectAsStateWithLifecycle()
    val state by Catalogs.state.collectAsStateWithLifecycle()
    val browse = CatalogBrowse
    val country = settings.webCountryCode
    val index = state.index.takeIf { state.country == country }
    var countries by remember { mutableStateOf<List<Pair<String, Int>>>(emptyList()) }

    // Again when the internet comes back: a list that could not be downloaded then is.
    LaunchedEffect(country, online) {
        if (browse.country != country) {
            browse.clearFilters()
            browse.country = country
        }
        Catalogs.open(context, settings.serverUrl, country)
    }
    LaunchedEffect(browse.filtersOpen, online) {
        if (browse.filtersOpen && countries.isEmpty()) {
            countries = withContext(Dispatchers.IO) { CatalogStore(context.applicationContext).countries(settings.serverUrl) }
        }
    }
    val wanted = CatalogFor(index, settings.webQuality, browse.region, browse.genre, browse.query)
    LaunchedEffect(wanted) {
        if (index == null || browse.shown.first == wanted) return@LaunchedEffect
        browse.shown = wanted to withContext(Dispatchers.Default) { index.entries(wanted.quality, wanted.region, wanted.genre, wanted.query) }
    }
    val (shownFor, entries) = browse.shown
    return CatalogUi(
        country,
        settings.countryCode,
        index,
        countries,
        shownFor,
        // The last list stays while the next one is worked out, not the one of another country.
        if (index == null) emptyList() else entries,
        state.loading,
        state.failed,
        settings.logos && !settings.logosOffline,
        refresh = { Catalogs.open(context, settings.serverUrl, country, refresh = true) },
        setCountry = { key -> RadioSettings.update(context) { it.copy(webCountry = if (key == it.countryCode) "" else key) } },
    )
}

/**
 * Logo of an internet station in a list (56 dp, M3E list items), on white as most logos are drawn for; its first
 * letter while there is none.
 */
@Composable
internal fun StationThumb(
    st: WebStation,
    download: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val changed by WebLogos.changed.collectAsStateWithLifecycle()
    val logo by produceState(WebThumbs.cached(st.logoUrl), st.id, st.logoUrl, download, changed) {
        // A row that only passes by while the list scrolls asks for nothing.
        if (value == null) delay(120)
        value = WebThumbs.load(context.applicationContext, st, download)
    }
    val c = MaterialTheme.colorScheme
    Surface(
        modifier.size(56.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (logo != null) Color.White else c.secondaryContainer,
        contentColor = c.onSecondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            val bitmap = logo
            if (bitmap != null) {
                Image(remember(bitmap) { bitmap.asImageBitmap() }, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
            } else {
                Text(
                    st.name.firstOrNull { it.isLetterOrDigit() }?.uppercase().orEmpty(),
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    maxLines = 1,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
    }
}
