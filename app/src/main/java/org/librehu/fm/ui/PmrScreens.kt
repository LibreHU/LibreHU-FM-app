@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package org.librehu.fm.ui

import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.librehu.dab.rtlsdr.PmrTuner
import org.librehu.fm.FmService
import org.librehu.fm.R
import org.librehu.fm.RadioState
import org.librehu.fm.Source
import org.librehu.fm.dab.DabRadio
import org.librehu.fm.pmr.pmrChannelName
import org.librehu.fm.pmr.pmrLine
import org.librehu.fm.pmr.pmrMhz
import org.librehu.fm.pmr.pmrShown
import org.librehu.fm.pmr.pmrStep
import java.util.Date

/** The walkie-talkies are the source and the user listens to them (the stick may still be on its way). */
internal val RadioState.pmrActive: Boolean get() = source == Source.PMR && pmrWanted

/** PMR shown among the sources: an RTL-SDR stick is there. */
internal val RadioState.pmrAvailable: Boolean get() = pmrStick || source == Source.PMR

/** The stick answers, or has not been asked yet. */
private val RadioState.pmrUsable: Boolean get() = pmrStick && !pmr.unsupported && !pmr.failing

/** The walkie-talkies of the PMR446 band: the channel heard on the left, the 16 channels on the right. */
@Composable
internal fun PmrRadioScreen(
    s: RadioState,
    send: (String, Int?) -> Unit,
    onSettings: () -> Unit,
    onSource: (Source) -> Unit,
    modifier: Modifier,
) {
    PlayerLayout(
        modifier,
        { m -> PmrNowPlaying(s, send, onSettings, onSource, m) },
        { m -> PmrPanel(s, m) },
    )
}

@Composable
private fun PmrNowPlaying(
    s: RadioState,
    send: (String, Int?) -> Unit,
    onSettings: () -> Unit,
    onSource: (Source) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val talking = s.pmrActive && s.pmr.channel > 0
    CarPanel(modifier, padding = 24.dp, verticalArrangement = Arrangement.SpaceBetween) {
        Column {
            SourceHeader(Source.PMR, s, onSource, onSettings)
            Spacer(Modifier.height(HEADER_GAP))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PmrPicture(talking)
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        pmrChannelName(context, s.pmrShown),
                        color = CarColors.Text,
                        style = MaterialTheme.typography.headlineSmallEmphasized,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            pmrMhz(s.pmrShown),
                            color = CarColors.TextDim,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (talking) {
                            Spacer(Modifier.width(10.dp))
                            SignalBars(s.pmr.bars, CarColors.Text, CarColors.TextDim.copy(alpha = 0.4f))
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // Without a stick that answers the panel says what to do.
            Text(
                if (s.pmrUsable) pmrLine(context, s) else " ",
                color = CarColors.Text,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            s.pmrLast?.takeIf { s.pmrActive && !talking }?.let { call ->
                Text(
                    stringResource(R.string.pmr_last, call.channel, DateFormat.getTimeFormat(context).format(Date(call.time))),
                    color = CarColors.TextDim,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            stringResource(R.string.pmr_private),
            color = CarColors.TextDim,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyButton(Icons.Default.SkipPrevious, R.string.previous, enabled = s.pmrUsable) { FmService.playPmr(context, pmrStep(s.pmrChannel, false)) }
            PlayButton(playing = s.pmrActive, waiting = s.pmrActive && s.pmrUsable && !s.pmr.listening, enabled = s.pmrActive || s.pmrUsable) {
                if (s.pmrActive) send(FmService.ACTION_PAUSE, null) else FmService.playPmr(context, s.pmrChannel)
            }
            KeyButton(Icons.Default.SkipNext, R.string.next, enabled = s.pmrUsable) { FmService.playPmr(context, pmrStep(s.pmrChannel, true)) }
        }
    }
}

/** Where the other sources have a logo: somebody who speaks, in the strong colour while one is heard. */
@Composable
private fun PmrPicture(talking: Boolean) {
    val c = MaterialTheme.colorScheme
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<androidx.compose.ui.graphics.Color>()
    val bg by animateColorAsState(if (talking) c.primary else c.primaryContainer, effects, label = "talk")
    val fg by animateColorAsState(if (talking) c.onPrimary else c.onPrimaryContainer, effects, label = "talk icon")
    Surface(Modifier.size(112.dp), shape = MaterialShapes.Cookie9Sided.toShape(), color = bg) {
        Icon(Icons.Default.RecordVoiceOver, contentDescription = null, tint = fg, modifier = Modifier.padding(28.dp).fillMaxSize())
    }
}

/** All the channels, then each with who speaks now; or what is missing, and the key that helps. */
@Composable
private fun PmrPanel(
    s: RadioState,
    modifier: Modifier,
) {
    val context = LocalContext.current
    CarPanel(modifier, padding = 16.dp) {
        Text(
            stringResource(R.string.pmr_channels),
            color = CarColors.Text,
            style = MaterialTheme.typography.titleLargeEmphasized,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
        )
        if (!s.pmrUsable) {
            PmrHelp(s, Modifier.padding(horizontal = 8.dp))
            return@CarPanel
        }
        val chosen = if (s.source == Source.PMR) s.pmrChannel else -1
        AllChannels(selected = chosen == PmrTuner.ALL) { FmService.playPmr(context, PmrTuner.ALL) }
        Spacer(Modifier.height(12.dp))
        BoxWithConstraints(Modifier.weight(1f, fill = false)) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (maxWidth >= TOUCH * 4 + 36.dp) 4 else 3),
                contentPadding = PaddingValues(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items((1..PmrTuner.CHANNELS).toList(), key = { it }) { n ->
                    ChannelTile(n, selected = chosen == n, busy = n in s.pmr.busy, heard = s.pmr.channel == n) { FmService.playPmr(context, n) }
                }
            }
        }
    }
}

@Composable
private fun AllChannels(
    selected: Boolean,
    onClick: () -> Unit,
) {
    CarTile(onClick = onClick, selected = selected, modifier = Modifier.fillMaxWidth().heightIn(min = 84.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
            val fg = if (selected) CarColors.OnAccent else CarColors.Text
            Text(stringResource(R.string.pmr_all), color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.pmr_all_hint), color = fg, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A channel: its number, and an icon while somebody speaks on it (a loudspeaker on the one heard). */
@Composable
private fun ChannelTile(
    channel: Int,
    selected: Boolean,
    busy: Boolean,
    heard: Boolean,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val talking = busy || heard
    val name = stringResource(R.string.pmr_channel, channel) + if (talking) ", " + stringResource(R.string.pmr_talking) else ""
    val bg by animateColorAsState(
        if (selected) CarColors.Accent else if (talking) c.tertiaryContainer else CarColors.SurfaceHigh,
        MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "channel",
    )
    val fg = if (selected) CarColors.OnAccent else if (talking) c.onTertiaryContainer else CarColors.Text
    CarTile(
        onClick = onClick,
        selected = selected,
        color = bg,
        contentColor = fg,
        modifier = Modifier.fillMaxWidth().height(84.dp).semantics { contentDescription = name },
    ) {
        Box(Modifier.fillMaxSize().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Text("$channel", color = fg, style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1)
            if (talking) {
                Icon(
                    if (heard) Icons.AutoMirrored.Filled.VolumeUp else Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp),
                )
            }
        }
    }
}

/** No stick, an unknown one, a silent one or no access to it: what to do, in words. */
@Composable
private fun PmrHelp(
    s: RadioState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val dab = DabRadio.get(context)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!s.pmrStick && dab.accessMissing) {
            // Plugged in, but the question of Android was refused: asked again here.
            OfferChip(Icons.Default.Usb, stringResource(R.string.hd_access)) { dab.askStick() }
            return@Column
        }
        Text(
            pmrLine(context, s),
            color = CarColors.Text,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (!s.pmrStick) LongText(stringResource(R.string.pmr_hint))
    }
}
