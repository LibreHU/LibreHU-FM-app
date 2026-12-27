package org.librehu.fm.ui

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.librehu.fm.AudioMode
import org.librehu.fm.Band
import org.librehu.fm.FmAudio
import org.librehu.fm.FmService
import org.librehu.fm.LogoLibrary
import org.librehu.fm.R
import org.librehu.fm.RadioBrowser
import org.librehu.fm.RadioSettings
import org.librehu.fm.Region
import org.librehu.fm.Settings
import org.librehu.fm.StationLogos
import org.librehu.fm.TitleHistory
import org.librehu.fm.WebQuality
import org.librehu.fm.dab.DabRadio
import org.librehu.fm.headunit.switchesAntenna
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** What the HD Radio setting does: with "one radio at a time" the stick no longer looks for the programs by itself. */
internal fun hdHint(s: Settings): Int = if (s.oneRadio) R.string.set_hd_hint_one else R.string.set_hd_hint

/** Whether the setting [label] is on its page here: the search finds only those. */
internal fun settingShown(
    context: Context,
    label: Int,
): Boolean =
    when (label) {
        R.string.set_antenna_power -> switchesAntenna(context)
        // On air in the Americas only.
        R.string.set_hd -> RadioSettings.get(context).value.band.rbds
        // While an RTL-SDR stick is plugged in; also when left on, so that it can be switched off without one.
        R.string.set_dab_power -> DabRadio.get(context).rtlSdr || RadioSettings.get(context).value.dabAntennaPower
        else -> true
    }

/**
 * A settings page of the menu ([Category]): its title (Back on a phone or a sub-page), then its settings. Until
 * 21/12/2026 one long Settings screen held them all; one page per category now, as LibreHU-service.
 */
@Composable
fun SettingsPage(
    cat: Category,
    onBack: (() -> Unit)?,
    onExportLog: () -> Unit = {},
) {
    val context = LocalContext.current
    val s by RadioSettings.get(context).collectAsStateWithLifecycle()
    val radio by FmService.state.collectAsStateWithLifecycle()
    val update: ((Settings) -> Settings) -> Unit = { RadioSettings.update(context, it) }
    val antenna = remember { settingShown(context, R.string.set_antenna_power) }
    val dabPower = remember(radio.dabStatus, radio.hd.stick, radio.hdStick, radio.pmrStick, s.dabAntennaPower) { settingShown(context, R.string.set_dab_power) }
    Column(Modifier.fillMaxSize()) {
        PageHeader(stringResource(cat.label), onBack)
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (cat) {
                Category.RDS -> {
                    Hint(stringResource(R.string.set_rds_hint))
                    SwitchRow(stringResource(R.string.set_rds_enable), s.rds) { on -> update { it.copy(rds = on) } }
                    if (s.rds) {
                        SwitchRow(stringResource(R.string.set_radio_text), s.radioText) { on -> update { it.copy(radioText = on) } }
                        SwitchRow(stringResource(R.string.set_rt_plus), s.rtPlus, stringResource(R.string.set_rt_plus_hint)) { on ->
                            update { it.copy(rtPlus = on) }
                        }
                        SwitchRow(stringResource(R.string.set_ta), s.trafficAnnouncements, stringResource(R.string.set_ta_hint)) { on ->
                            update { it.copy(trafficAnnouncements = on) }
                        }
                        SwitchRow(stringResource(R.string.set_rds_clock), s.rdsClock, stringResource(R.string.set_rds_clock_hint)) { on ->
                            update { it.copy(rdsClock = on) }
                        }
                        SwitchRow(stringResource(R.string.set_pty), s.pty) { on -> update { it.copy(pty = on) } }
                        SwitchRow(stringResource(R.string.set_af), s.af, stringResource(R.string.set_af_hint)) { on ->
                            update { it.copy(af = on) }
                        }
                        SwitchRow(stringResource(R.string.set_preset_names), s.rdsPresetNames) { on ->
                            update { it.copy(rdsPresetNames = on) }
                        }
                    }
                }

                Category.REGION -> {
                    Hint(stringResource(R.string.set_region_hint))
                    Choices(
                        listOf<Pair<Region?, String>>(
                            null to stringResource(R.string.set_region_auto, s.countryCode, regionName(s.autoBand)),
                            Region.EUROPE to regionName(Region.EUROPE),
                            Region.AMERICAS to regionName(Region.AMERICAS),
                            Region.BRAZIL to regionName(Region.BRAZIL),
                            Region.JAPAN to regionName(Region.JAPAN),
                        ),
                        s.region,
                    ) { r -> update { it.copy(region = r) } }
                    val b = s.band
                    Hint(
                        stringResource(
                            R.string.set_region_current,
                            Band.format(b.min),
                            Band.format(b.max),
                            b.step * 100,
                            if (b.deemphasis75) 75 else 50,
                            if (b.rbds) ", RBDS" else "",
                        ),
                    )
                }

                Category.AUDIO -> {
                    val context = LocalContext.current
                    val askMic = rememberMicRequest()
                    Hint(stringResource(R.string.set_audio_hint))
                    Choices(
                        listOf(
                            AudioMode.AUTO to stringResource(R.string.set_audio_auto),
                            AudioMode.PATCH to stringResource(R.string.set_audio_patch),
                            AudioMode.RENDER to stringResource(R.string.set_audio_render),
                        ),
                        s.audioMode,
                    ) { m ->
                        update { it.copy(audioMode = m) }
                        // "Through the app" needs the microphone: asked here, with the reason below.
                        if (m == AudioMode.RENDER && !context.micGranted()) askMic()
                    }
                    if (s.audioMode == AudioMode.RENDER && !context.micGranted()) Hint(stringResource(R.string.mic_reason))
                    Hint(
                        stringResource(
                            R.string.set_audio_current,
                            when (radio.audioPath) {
                                FmAudio.Path.PATCH -> stringResource(R.string.set_audio_patch)
                                FmAudio.Path.RENDER -> stringResource(R.string.set_audio_render)
                                FmAudio.Path.NONE -> stringResource(R.string.off)
                            },
                        ),
                    )
                }

                Category.RECEPTION -> {
                    SwitchRow(stringResource(R.string.set_force_mono), s.forceMono, stringResource(R.string.set_force_mono_hint)) { on ->
                        update { it.copy(forceMono = on) }
                    }
                    if (radio.monoUnsupported) Hint(stringResource(R.string.set_force_mono_unsupported))
                    SwitchRow(stringResource(R.string.set_local_search), s.localSearch, stringResource(R.string.set_local_search_hint)) { on ->
                        update { it.copy(localSearch = on) }
                    }
                    if (antenna) {
                        SwitchRow(stringResource(R.string.set_antenna_power), s.antennaPower, stringResource(R.string.set_antenna_power_hint)) { on ->
                            update { it.copy(antennaPower = on) }
                        }
                    }
                    SwitchRow(stringResource(R.string.set_one_radio), s.oneRadio, stringResource(R.string.set_one_radio_hint)) { on ->
                        update { it.copy(oneRadio = on) }
                    }
                    if (s.band.rbds) {
                        SwitchRow(stringResource(R.string.set_hd), s.hdRadio, stringResource(hdHint(s))) { on ->
                            update { it.copy(hdRadio = on) }
                        }
                    }
                    if (dabPower) {
                        SwitchRow(stringResource(R.string.set_dab_power), s.dabAntennaPower, stringResource(R.string.set_dab_power_hint)) { on ->
                            update { it.copy(dabAntennaPower = on) }
                        }
                    }
                }

                Category.WEB_SETTINGS -> {
                    Hint(stringResource(R.string.set_web_quality_hint))
                    Choices(
                        listOf(
                            WebQuality.BEST to stringResource(R.string.set_web_best),
                            WebQuality.ECO to stringResource(R.string.set_web_eco),
                        ),
                        s.webQuality,
                    ) { q -> update { it.copy(webQuality = q) } }
                    SwitchRow(stringResource(R.string.set_web_suggest), s.webSuggest, stringResource(R.string.set_web_suggest_hint)) { on ->
                        update { it.copy(webSuggest = on) }
                    }
                }

                Category.LOGOS -> LogoSection(s, update)

                Category.HISTORY -> HistorySection()

                Category.LOG -> {
                    Hint(stringResource(R.string.set_log_hint))
                    Actions { Pill(stringResource(R.string.set_log_export), onExportLog) }
                }

                Category.ABOUT -> InfoColumn(Modifier.fillMaxWidth())

                else -> Unit
            }
        }
    }
}

/** Songs heard (RT+ / eRT+), newest first: time, station, artist – title. */
@Composable
private fun HistorySection() {
    val context = LocalContext.current
    val titles by TitleHistory.get(context).collectAsStateWithLifecycle()
    val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val day = remember { DateFormat.getDateInstance(DateFormat.SHORT) }
    Section(stringResource(R.string.set_history)) {
        Hint(stringResource(R.string.set_history_hint))
        if (titles.isEmpty()) {
            BodyText(stringResource(R.string.set_history_empty))
            return@Section
        }
        var lastDay = ""
        titles.take(HISTORY_SHOWN).forEach { t ->
            val d = day.format(Date(t.time))
            if (d != lastDay) {
                Hint(d)
                lastDay = d
            }
            val song = listOf(t.artist, t.title).filter { it.isNotBlank() }.joinToString(" – ")
            BodyText("${time.format(Date(t.time))} · ${t.station.ifBlank { "FM " + org.librehu.fm.Band.format(t.frequency) }} · $song")
        }
        Actions { Pill(stringResource(R.string.set_history_clear)) { TitleHistory.clear(context) } }
    }
}

private const val HISTORY_SHOWN = 50

/** Name of a band plan, as in the settings and the phone app. */
@Composable
fun regionName(r: Region): String =
    stringResource(
        when (r) {
            Region.EUROPE -> R.string.set_region_europe
            Region.AMERICAS -> R.string.set_region_americas
            Region.BRAZIL -> R.string.set_region_brazil
            Region.JAPAN -> R.string.set_region_japan
        },
    )

@Composable
private fun LogoSection(
    s: Settings,
    update: ((Settings) -> Settings) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lib by LogoLibrary.state(context).collectAsStateWithLifecycle()
    var servers by remember { mutableStateOf<List<String>?>(null) }
    var loadingServers by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(if (s.logoServer.contains("/")) s.logoServer else "") }
    var country by remember { mutableStateOf(s.country) }
    var limit by remember { mutableStateOf(LogoLibrary.LIMITS[1]) }

    Section(stringResource(R.string.set_logos)) {
        Hint(stringResource(R.string.set_logos_hint))
        SwitchRow(stringResource(R.string.set_logos_enable), s.logos) { on -> update { it.copy(logos = on) } }
        if (!s.logos) return@Section
        SwitchRow(stringResource(R.string.set_logos_offline), s.logosOffline, stringResource(R.string.set_logos_offline_hint)) { on ->
            update { it.copy(logosOffline = on) }
        }

        // Server.
        BodyText(stringResource(R.string.set_server))
        val listed = servers.orEmpty()
        val options =
            buildList {
                add("" to stringResource(R.string.set_server_auto))
                listed.forEach { add(it to it) }
                if (s.logoServer.isNotBlank() && !s.logoServer.contains("/") && s.logoServer !in listed) {
                    add(s.logoServer to s.logoServer)
                }
            }
        Choices(options, if (s.logoServer.contains("/")) null else s.logoServer) { host ->
            custom = ""
            update { it.copy(logoServer = host) }
        }
        Actions {
            Pill(stringResource(if (loadingServers) R.string.set_server_loading else R.string.set_server_list)) {
                if (loadingServers) return@Pill
                loadingServers = true
                scope.launch {
                    servers = withContext(Dispatchers.IO) { RadioBrowser.servers(RadioBrowser.Http(context)) }
                    loadingServers = false
                }
            }
        }
        if (servers?.isEmpty() == true) Hint(stringResource(R.string.set_server_list_failed))
        TextRow(
            stringResource(R.string.set_server_custom),
            custom,
            "https://…",
            { custom = it },
            KeyboardCapitalization.None,
        ) { update { it.copy(logoServer = custom.trim()) } }
        Hint(stringResource(R.string.set_server_current, s.serverUrl))

        // Country.
        BodyText(stringResource(R.string.set_country))
        Choices(
            listOf("" to stringResource(R.string.set_country_auto, Locale.getDefault().country.ifBlank { "FR" })) +
                COUNTRIES.map { it to it },
            s.country.uppercase(Locale.ROOT).takeIf { it.isEmpty() || it in COUNTRIES },
        ) { c ->
            country = c
            update { it.copy(country = c) }
        }
        TextRow(
            stringResource(R.string.set_country_other),
            country,
            "FR",
            { country = it.take(2).uppercase(Locale.ROOT) },
            KeyboardCapitalization.Characters,
        ) { update { it.copy(country = country.trim()) } }

        // Offline library.
        BodyText(stringResource(R.string.set_library))
        Hint(
            if (lib.count > 0) {
                stringResource(
                    R.string.set_library_info,
                    lib.count,
                    lib.country,
                    Formatter.formatShortFileSize(context, lib.bytes),
                    DateFormat.getDateInstance(DateFormat.SHORT).format(Date(lib.updatedAt)),
                )
            } else {
                stringResource(R.string.set_library_empty)
            },
        )
        if (lib.running) {
            val total = lib.total
            // Material 3 Expressive determinate progress: the wavy linear indicator.
            LinearWavyProgressIndicator(
                progress = { if (total > 0) lib.done / total.toFloat() else 0f },
                color = CarColors.Accent,
                trackColor = CarColors.SurfaceHigh,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            Hint(
                if (total > 0) {
                    stringResource(R.string.set_library_progress, lib.done, total)
                } else {
                    stringResource(R.string.set_library_listing)
                },
            )
            Actions { Pill(stringResource(R.string.cancel)) { LogoLibrary.cancel() } }
        } else {
            Choices(
                LogoLibrary.LIMITS.map { n ->
                    n to if (n == 0) stringResource(R.string.set_library_all) else stringResource(R.string.set_library_top, n)
                },
                limit,
            ) { limit = it }
            Hint(stringResource(R.string.set_library_hint, s.countryCode))
            if (lib.error.isNotEmpty()) Hint(stringResource(R.string.set_library_failed))
            Actions {
                Pill(stringResource(R.string.set_library_download)) { LogoLibrary.download(context, limit) }
                if (lib.count > 0) Pill(stringResource(R.string.set_library_delete)) { LogoLibrary.clear(context) }
                Pill(stringResource(R.string.set_logos_clear_cache)) { StationLogos.clearCache(context) }
            }
        }
    }
}

private val COUNTRIES = listOf("FR", "BE", "CH", "LU", "CA", "DE", "ES", "IT", "GB", "NL", "PT", "MA")

/** A group of settings; the page's header already names it (one category per page). */
@Composable
private fun Section(
    @Suppress("UNUSED_PARAMETER") title: String,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/** Explanation under a setting: its start when it is long, the rest on demand. */
@Composable
private fun Hint(text: String) = LongText(text)

/** A sub-title inside a page (server, country, library). */
@Composable
private fun BodyText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 12.dp),
    )
}

/**
 * A switch line, as the service's: the whole line toggles (a screen reader hears a switch and its state). The rest of a
 * long explanation opens below the line, not in it (a button inside a line that toggles).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    hint: String? = null,
    onChange: (Boolean) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large
    val (head, more) = remember(hint) { splitLong(hint.orEmpty()) }
    var open by rememberSaveable(hint) { mutableStateOf(false) }
    // The Material list item that toggles (its corners morph on press), the switch shows the state; a screen reader
    // hears a switch, not the list item's default checkbox.
    ListItem(
        checked = checked,
        onCheckedChange = onChange,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 88.dp)
                .kitFocus(shape)
                .semantics { role = Role.Switch },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        verticalAlignment = Alignment.CenterVertically,
        supportingContent = hint?.let { { Text(if (open) it else head, style = MaterialTheme.typography.bodySmall) } },
        // M3E list item on its own: 16 dp corners (m3.material.io Lists > Specs), morphing on press.
        shapes = ListItemDefaults.segmentedShapes(0, 1),
        colors =
            ListItemDefaults.colors(
                containerColor = c.surfaceContainerHigh,
                selectedContainerColor = c.surfaceContainerHigh,
                contentColor = c.onSurface,
                selectedContentColor = c.onSurface,
                supportingContentColor = c.onSurfaceVariant,
                selectedSupportingContentColor = c.onSurfaceVariant,
            ),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
    if (more) MoreButton(open) { open = !open }
}

/**
 * One choice among a few, as every LibreHU app: a connected button group (M3E size M,
 * Material's own shapes) when there are 4 choices at most and they fit on one line; otherwise a drop-down list
 * The chosen one ticked.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T> Choices(
    options: List<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
) {
    val dropdown = @Composable { CarDropdown(options, selected, Modifier.fillMaxWidth().padding(vertical = 4.dp), onSelect = onSelect) }
    if (options.size > 4) return dropdown()
    FitGroup(options.size, Modifier.fillMaxWidth().padding(vertical = 4.dp).selectableGroup(), fallback = dropdown) { i, _ ->
        val (value, label) = options[i]
        val on = value == selected
        val shapes = connectedShapes(i, options.size)
        ToggleButton(
            checked = on,
            onCheckedChange = { onSelect(value) },
            modifier =
                Modifier
                    .heightIn(min = SIZE_M)
                    .kitFocus(shapes.shape)
                    .semantics { role = Role.RadioButton },
            shapes = shapes,
            colors = choiceColors(),
            contentPadding = ButtonDefaults.contentPaddingFor(SIZE_M),
        ) {
            if (on) {
                Icon(Icons.Filled.Check, null, Modifier.size(24.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Actions(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
    }
}

/** An action of a page: a Material 3 Expressive tonal button, size M (56 dp), shape morph on press. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Pill(
    label: String,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapesFor(SIZE_M),
        modifier = Modifier.heightIn(min = SIZE_M).kitFocus(CircleShape),
        contentPadding = ButtonDefaults.contentPaddingFor(SIZE_M),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TextRow(
    label: String,
    value: String,
    placeholder: String,
    onValue: (String) -> Unit,
    capitalization: KeyboardCapitalization,
    onApply: () -> Unit,
) {
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    FlowRow(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(capitalization = capitalization, imeAction = ImeAction.Done),
            keyboardActions =
                androidx.compose.foundation.text
                    .KeyboardActions(onDone = { onApply() }),
            modifier = Modifier.widthIn(min = 280.dp, max = 520.dp).heightIn(min = KIT_TARGET),
        )
        Pill(stringResource(R.string.apply), onApply)
    }
}
