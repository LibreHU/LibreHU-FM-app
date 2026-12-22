@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.librehu.fm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioState
import org.librehu.fm.web.CatalogStation
import org.librehu.fm.web.WebQueue

/**
 * Every station of the country (Radio Browser), the most listened first: one search field (name, genre or region),
 * the filters behind their key, one line per station with its logo. A touch plays it, the star saves it, next and
 * previous then go through the list as it is shown. The list, the filters and the place in it are kept in memory.
 */
@Composable
internal fun WebCatalogView(
    s: RadioState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cat = rememberCatalogUi(s.online)
    val browse = CatalogBrowse
    val savedUrls = remember(s.webStations) { s.webStations.map { it.url }.toSet() }
    val savedIds = remember(s.webStations) { s.webStations.map { it.id }.toSet() }
    BoxWithConstraints(modifier) {
        // A phone: the filters one under the other.
        val narrow = maxWidth < 420.dp
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SearchField(browse.query, { browse.query = it }, Modifier.weight(1f), R.string.web_search_all)
                Box {
                    CarIconButton(
                        Icons.Default.Tune,
                        stringResource(R.string.web_filters),
                        tint = if (browse.filtersOpen) CarColors.Accent else CarColors.Text,
                    ) { browse.filtersOpen = !browse.filtersOpen }
                    if (browse.filtered) Badge(Modifier.align(Alignment.TopEnd).padding(20.dp).size(10.dp), containerColor = CarColors.Accent)
                }
            }
            CatalogList(
                cat,
                header = {
                    // In the list: they leave their place to the stations as soon as it is scrolled.
                    if (browse.filtersOpen) {
                        item(key = "filters", contentType = "filters") { CatalogFilters(cat, narrow, Modifier.padding(bottom = 10.dp)) }
                    } else if (browse.filtered) {
                        item(key = "filtered", contentType = "filtered") { FilterLine(cat, Modifier.padding(bottom = 6.dp)) }
                    }
                },
            ) { i, st ->
                val saved = "rb:${st.uuid}" in savedIds || st.url in savedUrls
                CatalogRow(
                    st,
                    index = i,
                    count = cat.entries.size,
                    regionLabel = cat.regionOf(st),
                    download = cat.logos && s.online,
                    playing = s.webActive && (s.web?.url == st.url || s.web?.id == "rb:${st.uuid}"),
                    saved = saved,
                    onPlay = { FmService.playWebStation(context, st.toWebStation(), queue = WebQueue.around(cat.entries, i)) },
                    onSave = {
                        // The first station saved must not switch to the other tab.
                        browse.catalogTab = true
                        if (saved) {
                            s.webStations.filter { it.id == "rb:${st.uuid}" || it.url == st.url }.forEach { FmService.removeWebStation(context, it.id, keepLogo = true) }
                        } else {
                            FmService.addWebStations(context, listOf(st.toWebStation()))
                        }
                    },
                )
            }
        }
    }
}

/** The filters in use when they are folded, with the number of stations and the key that removes them. */
@Composable
private fun FilterLine(
    cat: CatalogUi,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            cat.filterLine() + if (cat.ready) " (${cat.entries.size})" else "",
            color = CarColors.Text,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        CarIconButton(Icons.Default.Close, stringResource(R.string.web_filters_clear)) { CatalogBrowse.clearFilters() }
    }
}

/** Genre and region, then the country with the key that downloads its list again and the date of the one in use. */
@Composable
private fun CatalogFilters(
    cat: CatalogUi,
    narrow: Boolean,
    modifier: Modifier = Modifier,
) {
    val browse = CatalogBrowse
    val genre: @Composable (Modifier) -> Unit = { m -> CarDropdown(cat.genreMenu(), browse.genre, m, label = stringResource(R.string.web_genre)) { browse.genre = it } }
    val region: @Composable (Modifier) -> Unit = { m -> CarDropdown(cat.regionMenu(), browse.region, m, label = stringResource(R.string.web_region)) { browse.region = it } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (narrow) {
            genre(Modifier.fillMaxWidth())
            region(Modifier.fillMaxWidth())
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                genre(Modifier.weight(1f))
                region(Modifier.weight(1f))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CarDropdown(
                cat.countryMenu(),
                cat.country,
                Modifier.weight(1f),
                label = stringResource(R.string.web_country),
                value = countryDisplay(cat.country),
                onSelect = cat.setCountry,
            )
            if (cat.loading) {
                Box(Modifier.size(TOUCH), contentAlignment = Alignment.Center) { CarLoading() }
            } else {
                CarIconButton(Icons.Default.Refresh, stringResource(R.string.web_catalog_refresh), onClick = cat.refresh)
            }
        }
        val note = if (cat.failed) stringResource(R.string.web_catalog_failed) else cat.dateLine()
        if (note.isNotEmpty()) Text(note, color = CarColors.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

/** No line to show: the list is on its way, could not be downloaded, or nothing matches; with the key that helps. */
@Composable
private fun CatalogEmpty(cat: CatalogUi) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val message = Modifier.fillMaxWidth()
        when {
            cat.ready -> {
                Text(stringResource(R.string.web_none_found), message, CarColors.TextDim, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                OfferChip(Icons.Default.Close, stringResource(R.string.web_filters_clear)) {
                    CatalogBrowse.query = ""
                    CatalogBrowse.clearFilters()
                }
            }

            cat.failed -> {
                Text(stringResource(R.string.web_catalog_failed), message, CarColors.TextDim, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                OfferChip(Icons.Default.Refresh, stringResource(R.string.web_catalog_refresh), cat.refresh)
            }

            else -> {
                CarLoading()
                if (cat.loading && !cat.kept) Text(stringResource(R.string.web_catalog_loading), message, CarColors.TextDim, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            }
        }
    }
}

/** The [header] then the stations, at the place left last time; at the top when the search or a filter changes. */
@Composable
private fun CatalogList(
    cat: CatalogUi,
    header: LazyListScope.() -> Unit,
    row: @Composable (Int, CatalogStation) -> Unit,
) {
    val browse = CatalogBrowse
    val list = rememberLazyListState(browse.firstItem, browse.firstOffset)
    val place = cat.shownFor to browse.filtersOpen
    LaunchedEffect(place) {
        if (browse.place != place) list.scrollToItem(0)
        browse.place = place
    }
    DisposableEffect(list) {
        onDispose {
            browse.firstItem = list.firstVisibleItemIndex
            browse.firstOffset = list.firstVisibleItemScrollOffset
        }
    }
    LazyColumn(state = list, contentPadding = PaddingValues(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        header()
        if (cat.entries.isEmpty()) item(key = "empty", contentType = "empty") { CatalogEmpty(cat) }
        itemsIndexed(cat.entries, key = { _, e -> "station:" + e.station.uuid.ifBlank { e.station.url } }, contentType = { _, _ -> "station" }) { i, e -> row(i, e.station) }
    }
}

/** A station: M3E segmented list item, two lines, its logo in front (56 dp), the star behind. */
@Composable
private fun CatalogRow(
    st: CatalogStation,
    index: Int,
    count: Int,
    regionLabel: String,
    download: Boolean,
    playing: Boolean,
    saved: Boolean,
    onPlay: () -> Unit,
    onSave: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val sub = remember(st, regionLabel) { (listOf(regionLabel) + st.tags.take(2)).filter { it.isNotBlank() }.joinToString(" · ") }
    SegmentedListItem(
        selected = playing,
        onClick = onPlay,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp).kitFocus(MaterialTheme.shapes.large),
        leadingContent = { StationThumb(remember(st) { st.toWebStation() }, download) },
        supportingContent =
            if (sub.isEmpty()) {
                null
            } else {
                { Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            },
        trailingContent = {
            CarIconButton(
                if (saved) Icons.Default.Star else Icons.Default.StarBorder,
                stringResource(if (saved) R.string.web_remove else R.string.web_save),
                tint = if (saved && !playing) c.primary else Color.Unspecified,
                onClick = onSave,
            )
        },
        verticalAlignment = Alignment.CenterVertically,
        colors =
            ListItemDefaults.segmentedColors(
                containerColor = c.surfaceContainerHighest,
                contentColor = c.onSurface,
                supportingContentColor = c.onSurfaceVariant,
                trailingContentColor = c.onSurfaceVariant,
                selectedContainerColor = c.primary,
                selectedContentColor = c.onPrimary,
                selectedSupportingContentColor = c.onPrimary,
                selectedTrailingContentColor = c.onPrimary,
            ),
        contentPadding = PaddingValues(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Text(st.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
