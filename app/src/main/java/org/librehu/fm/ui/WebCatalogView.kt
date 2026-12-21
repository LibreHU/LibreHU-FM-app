package org.librehu.fm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.sp
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioState
import org.librehu.fm.web.CatalogStation
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.PaddingValues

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
    if (cat.pick != CatalogPick.NONE) return CatalogGrid(cat, modifier.fillMaxSize(), 150.dp)
    val saved = s.webStations.map { it.url }.toSet()
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(stringResource(R.string.web_country), cat.countryLabel(), cat.country != cat.settings.countryCode, Modifier.weight(1f)) {
                cat.open(CatalogPick.COUNTRY)
            }
            FilterChip(stringResource(R.string.web_region), if (cat.region == null) stringResource(R.string.web_region_any) else cat.regionLabel(), cat.region != null, Modifier.weight(1f)) {
                cat.open(CatalogPick.REGION)
            }
            FilterChip(stringResource(R.string.web_genre), cat.genre ?: stringResource(R.string.web_genre_any), cat.genre != null, Modifier.weight(1f)) { cat.open(CatalogPick.GENRE) }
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

/** A filter key: what it filters (country, region, genre) over its value, lit when it narrows the list. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FilterChip(
    caption: String,
    value: String,
    active: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val fg = if (active) CarColors.OnAccent else CarColors.Text
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        colors =
            ButtonDefaults.filledTonalButtonColors(
                containerColor = if (active) CarColors.Accent else CarColors.SurfaceHigh,
                contentColor = fg,
            ),
        modifier = modifier.height(TOUCH).kitFocus(CircleShape),
        contentPadding = PaddingValues(start = 14.dp, end = 4.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(caption, color = fg.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                value,
                color = fg,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = 22.sp),
            )
        }
        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = fg)
    }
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
