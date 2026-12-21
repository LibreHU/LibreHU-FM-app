package org.librehu.fm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioState
import org.librehu.fm.web.CatalogStation

/**
 * Radio Browser catalogue of the country of the settings: region, genre (tag) and name filters, one line per station
 * with the stream chosen for the quality setting (codec and bitrate shown). A touch plays it, the star saves it.
 * Downloaded once, kept a week (refresh button); shown from the kept copy without network.
 */
@Composable
internal fun WebCatalogView(
    s: RadioState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cat = rememberCatalogUi()
    val saved = s.webStations.map { it.url }.toSet()
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CatalogFilter(cat, CatalogPick.COUNTRY, stringResource(R.string.web_country), cat.country, cat.countryLabel(), Modifier.weight(1f))
            CatalogFilter(
                cat,
                CatalogPick.REGION,
                stringResource(R.string.web_region),
                cat.region,
                if (cat.region == null) stringResource(R.string.web_region_any) else cat.regionLabel(),
                Modifier.weight(1f),
            )
            CatalogFilter(cat, CatalogPick.GENRE, stringResource(R.string.web_genre), cat.genre, cat.genre ?: stringResource(R.string.web_genre_any), Modifier.weight(1f))
            if (cat.loading) {
                Box(Modifier.size(TOUCH), contentAlignment = Alignment.Center) {
                    CarLoading()
                }
            } else {
                CarIconButton(Icons.Default.Refresh, stringResource(R.string.web_catalog_refresh), onClick = cat.refresh)
            }
        }
        Spacer(Modifier.size(8.dp))
        WebField(cat.query, cat.setQuery, null, stringResource(R.string.web_search), KeyboardType.Text, imeAction = ImeAction.Search)
        Text(cat.countLine(), color = CarColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(cat.entries, key = { it.station.uuid.ifBlank { it.station.url } }) { e ->
                val st = e.station
                CatalogRow(
                    st,
                    e.streams,
                    regionLabel = cat.regionOf(st),
                    playing = s.web?.url == st.url && s.webActive,
                    saved = st.url in saved,
                    onPlay = { FmService.playWebStation(context, st.toWebStation()) },
                    onSave = { FmService.addWebStations(context, listOf(st.toWebStation())) },
                )
            }
        }
    }
}

/** A filter of the catalogue (country, region, genre): a Material 3 Expressive drop-down list of its choices. */
@Composable
private fun CatalogFilter(
    cat: CatalogUi,
    pick: CatalogPick,
    caption: String,
    selected: String?,
    value: String,
    modifier: Modifier,
) {
    CarDropdown(
        cat.menu(pick),
        selected,
        modifier,
        label = caption,
        value = value,
        expanded = cat.pick == pick,
        onExpandedChange = { cat.open(if (it) pick else CatalogPick.NONE) },
        onSelect = { cat.choose(it) },
    )
}

@Composable
private fun CatalogRow(
    st: CatalogStation,
    streams: Int,
    regionLabel: String,
    playing: Boolean,
    saved: Boolean,
    onPlay: () -> Unit,
    onSave: () -> Unit,
) {
    CarTile(onClick = onPlay, selected = playing, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().heightIn(min = TOUCH)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val fg = if (playing) CarColors.OnAccent else CarColors.Text
            Column(Modifier.weight(1f)) {
                Text(st.name, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = (listOf(regionLabel) + st.tags.take(2)).filter { it.isNotBlank() }.joinToString(" · ")
                if (sub.isNotBlank()) Text(sub, color = fg.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            val codec = st.codec.takeUnless { it.equals("UNKNOWN", true) }.orEmpty()
            val audio = listOf(codec, if (st.bitrate > 0) "${st.bitrate}" else "").filter { it.isNotBlank() }.joinToString(" ")
            Column(horizontalAlignment = Alignment.End) {
                if (audio.isNotBlank()) Text(audio, color = fg, style = MaterialTheme.typography.labelMedium)
                if (streams > 1) Text(stringResource(R.string.web_streams, streams), color = fg.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
            }
            CarIconButton(if (saved) Icons.Default.Star else Icons.Default.StarBorder, stringResource(R.string.web_save), tint = fg, enabled = !saved, onClick = onSave)
        }
    }
}
