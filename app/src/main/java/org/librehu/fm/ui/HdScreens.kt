package org.librehu.fm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.librehu.fm.Band
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioState
import org.librehu.fm.Source
import org.librehu.fm.dab.DabRadio
import org.librehu.fm.hd.HdProgram
import org.librehu.fm.hd.HdStick
import org.librehu.fm.hd.hdLine

/** The HD Radio program is the source and the user wants it to play (its signal may still be looked for). */
internal val RadioState.hdActive: Boolean get() = source == Source.HD && hdWanted

/** HD Radio shown among the sources: a stick is there for it. */
internal val RadioState.hdAvailable: Boolean
    get() = hd.stick || hd.failing || hd.unsupported || hdStick == HdStick.ASLEEP || source == Source.HD

/** The stick sleeps while FM plays ("one radio at a time"), HD Radio can be tried on the station. */
private val RadioState.hdAsleep: Boolean get() = hdStick == HdStick.ASLEEP && !hd.unsupported && source != Source.HD

/** The programs of the station tuned now, not those of the last one. */
private val RadioState.hdPrograms: List<HdProgram> get() = if (hd.khz == frequency * 100) hd.programs else emptyList()

/** Name of a programme type (the North American list); "" for the types it doesn't have. */
@Composable
private fun typeName(type: Int): String = if (type == 0) "" else stringArrayResource(R.array.pty_names_rbds).getOrNull(type).orEmpty()

/** HD Radio: the digital programs of the FM station. Now-playing card on the left, the programs on the right. */
@Composable
internal fun HdRadioScreen(
    s: RadioState,
    send: (String, Int?) -> Unit,
    onSettings: () -> Unit,
    onSource: (Source) -> Unit,
    modifier: Modifier,
) {
    PlayerLayout(
        modifier,
        { m -> HdNowPlaying(s, send, onSettings, onSource, m) },
        { m -> HdPanel(s, send, m) },
    )
}

@Composable
private fun HdNowPlaying(
    s: RadioState,
    send: (String, Int?) -> Unit,
    onSettings: () -> Unit,
    onSource: (Source) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val active = s.source == Source.HD
    val programs = s.hdPrograms
    CarPanel(modifier, padding = 24.dp, verticalArrangement = Arrangement.SpaceBetween) {
        Column {
            SourceHeader(Source.HD, s, onSource, onSettings)
            Spacer(Modifier.height(HEADER_GAP))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StationLogo(s)
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (active) {
                            s.hdTitle
                        } else {
                            val name = if (programs.isEmpty()) "" else s.hd.name
                            name.ifBlank { s.title }.ifBlank { stringResource(R.string.source_hd) }
                        },
                        color = CarColors.Text,
                        style = MaterialTheme.typography.headlineSmallEmphasized,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val type = typeName(s.hdPlayed?.takeIf { active }?.type ?: 0)
                        Text(
                            listOf("${Band.format(s.frequency)} MHz", type).filter { it.isNotBlank() }.joinToString(" · "),
                            color = CarColors.TextDim,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (programs.isNotEmpty()) {
                            Spacer(Modifier.width(10.dp))
                            SignalBars(s.hd.bars, CarColors.Text, CarColors.TextDim.copy(alpha = 0.4f))
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // Without a program the panel says why. A title from before a fade would be a false "it plays".
            val line =
                when {
                    programs.isEmpty() -> ""
                    active && (s.hd.sound || !s.hdWanted) -> s.shownNowPlaying.ifBlank { hdLine(context, s) }
                    else -> hdLine(context, s)
                }
            Text(
                line.ifBlank { " " },
                color = CarColors.TextDim,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        // Another frequency is FM again: whether it has digital programs is not known yet.
        TunerBar(s.frequency) { send(FmService.ACTION_TUNE, it) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyButton(Icons.Default.SkipPrevious, R.string.previous, enabled = active) { send(FmService.ACTION_PREVIOUS, null) }
            PlayButton(playing = s.hdActive, waiting = s.hdActive && !s.hd.sound, enabled = active || programs.isNotEmpty() || s.hdAsleep) {
                if (s.hdActive) {
                    send(FmService.ACTION_PAUSE, null)
                } else {
                    FmService.playHd(context, if (active) s.hdProgram else programs.firstOrNull()?.id ?: 0)
                }
            }
            KeyButton(Icons.Default.SkipNext, R.string.next, enabled = active) { send(FmService.ACTION_NEXT, null) }
        }
    }
}

/** The programs the station announces, the way back to FM; or what is missing, and the key that helps. */
@Composable
private fun HdPanel(
    s: RadioState,
    send: (String, Int?) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val programs = s.hdPrograms
    CarPanel(modifier, padding = 16.dp) {
        Text(
            stringResource(R.string.hd_programs),
            color = CarColors.Text,
            style = MaterialTheme.typography.titleLargeEmphasized,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
        )
        if (programs.isEmpty()) {
            HdHelp(s, Modifier.padding(horizontal = 8.dp))
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(200.dp * LocalDensity.current.fontScale),
                contentPadding = PaddingValues(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                items(programs, key = { it.id }) { p ->
                    HdTile(p, selected = s.source == Source.HD && s.hdProgram == p.id) { FmService.playHd(context, p.id) }
                }
            }
        }
        if (s.source != Source.FM || !s.poweredOn) {
            Spacer(Modifier.height(12.dp))
            OfferChip(Icons.Default.Radio, stringResource(R.string.web_back_to_fm, Band.format(s.frequency))) {
                send(FmService.ACTION_PLAY_FM, null)
            }
        }
    }
}

/** No stick, an unknown one, a silent one, no access to it, or no digital signal: what to do, in words. */
@Composable
private fun HdHelp(
    s: RadioState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val dab = DabRadio.get(context)
    val noStick = !s.hd.stick && !s.hd.failing && s.hdStick == HdStick.NONE
    // Plugged in, but the question of Android was refused: asked again here.
    val refused = noStick && !s.hd.unsupported && dab.accessMissing
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (refused) {
            OfferChip(Icons.Default.Usb, stringResource(R.string.hd_access)) { dab.connect() }
        } else {
            Text(
                hdLine(context, s).ifBlank { stringResource(R.string.off) },
                color = CarColors.Text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (noStick) LongText(stringResource(R.string.hd_no_stick_hint))
            if (s.hdAsleep) OfferChip(Icons.Default.GraphicEq, stringResource(R.string.hd_offer)) { FmService.playHd(context, 0) }
        }
    }
}

@Composable
private fun HdTile(
    p: HdProgram,
    selected: Boolean,
    onClick: () -> Unit,
) {
    CarTile(onClick = onClick, selected = selected, modifier = Modifier.fillMaxWidth().height(96.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
            val fg = if (selected) CarColors.OnAccent else CarColors.Text
            Text(p.label, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            val line = p.nowPlaying.ifBlank { typeName(p.type) }
            if (line.isNotBlank()) {
                Text(line, color = fg, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
