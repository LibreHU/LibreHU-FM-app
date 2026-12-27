package org.librehu.fm

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import io.github.jvspier.dabplay.core.Reception
import io.github.jvspier.dabplay.data.ServiceKey
import io.github.jvspier.dabplay.data.Snapshot
import io.github.jvspier.dabplay.engine.EngineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.librehu.dab.rtlsdr.PmrTuner
import org.librehu.fm.dab.DabRadio
import org.librehu.fm.dab.DabScan
import org.librehu.fm.dab.DabStatus
import org.librehu.fm.dab.Receivers
import org.librehu.fm.dab.dabLine
import org.librehu.fm.dab.serviceKey
import org.librehu.fm.hd.HdEnd
import org.librehu.fm.hd.HdState
import org.librehu.fm.hd.HdStick
import org.librehu.fm.hd.HdTarget
import org.librehu.fm.hd.StickUse
import org.librehu.fm.hd.hdLine
import org.librehu.fm.hd.hdStep
import org.librehu.fm.headunit.HeadUnitBridge
import org.librehu.fm.pmr.PmrCall
import org.librehu.fm.pmr.PmrState
import org.librehu.fm.pmr.pmrLine
import org.librehu.fm.pmr.pmrStep
import org.librehu.fm.pmr.pmrTitle
import org.librehu.fm.web.CatalogStore
import org.librehu.fm.web.Catalogs
import org.librehu.fm.web.WebCatalog
import org.librehu.fm.web.WebLogos
import org.librehu.fm.web.WebPlayer
import org.librehu.fm.web.WebQueue
import org.librehu.fm.web.WebStation
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Owns the FM chip: power, tuning, seek, scan, RDS, audio, audio focus and the media session (used by the
 * launcher, the steering wheel keys and the notification). All chip calls run on one thread. Also plays the internet
 * stations ([WebPlayer], main thread): one source at a time, behind the same media session.
 */
class FmService : Service() {
    private val chip = Executors.newSingleThreadExecutor { r -> Thread(r, "fm-chip") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val audio = FmAudio { mute -> chip.execute { if (state.value.poweredOn) FmNative.setMute(mute) } }
    private lateinit var store: RadioStore
    private lateinit var logos: StationLogos
    private lateinit var bridge: HeadUnitBridge
    private lateinit var dab: DabRadio

    /** The DAB engine played at its last report: a stop afterwards (another player took the sound) ends the wish. */
    private var dabWasPlaying = false
    private var dabScanSeen = false

    /** FM silent for a scan of the DAB+ band ("one radio at a time"): it comes back after it. */
    private var fmAfterScan = false
    private var lastDabSong = ""
    private var lastHdSong = ""
    private lateinit var session: MediaSession
    private lateinit var audioManager: AudioManager
    private lateinit var settings: StateFlow<Settings>
    private lateinit var web: WebPlayer
    private lateinit var catalog: CatalogStore
    private var network: ConnectivityManager.NetworkCallback? = null
    private var focusRequest: AudioFocusRequest? = null
    private var deviceOpen = false

    @Volatile
    private var rdsThread: Thread? = null

    /** Chip kept on while another source plays, for the traffic announcements of the station (chip thread). */
    @Volatile
    private var standby = false
    private var taFocus: AudioFocusRequest? = null

    /** Radio playing: its volume before the announcement (ducked by another app), given back after. */
    private var taVolume: Float? = null
    private var announceSince = 0L
    private var taBlocked = false

    /** The chip forced to mono by [applyReception], the search threshold changed (chip thread). */
    private var monoSet = false
    private var searchSet = false
    private val signalPending = AtomicBoolean(false)
    private var lastClock = 0L
    private var lastClockAt = 0L

    override fun onCreate() {
        super.onCreate()
        store = RadioStore(this)
        logos = StationLogos(this)
        settings = RadioSettings.get(this)
        audioManager = getSystemService(AudioManager::class.java)
        // An earlier version sent AudioFmPreStop=1 at each stop, which mutes the media of the whole unit until reboot.
        chip.execute { clearFmPreStop() }
        // Band plan before any power-up (queued first on the chip thread).
        chip.execute { applyRegion(settings.value.band) }
        bridge = HeadUnitBridge.create(this)
        bridge.setAntennaPower(settings.value.antennaPower)
        dab = DabRadio.get(this)
        dab.announcements = settings.value.trafficAnnouncements
        dab.antennaPower = settings.value.dabAntennaPower
        val webStations = store.webStations
        val webRecent = store.webRecent
        _state.update {
            it.copy(
                available = FmNative.loadError == null,
                error = FmNative.loadError?.message.orEmpty(),
                frequency = store.frequency,
                presets = store.presets,
                stations = store.stations,
                source = store.source,
                webStations = webStations,
                webRecent = webRecent,
                pmrChannel = store.pmrChannel,
                web = (webStations + webRecent).let { l -> l.firstOrNull { st -> st.id == store.webCurrent } ?: l.firstOrNull() },
            )
        }
        web = WebPlayer(this, userAgent(), ::onWebStatus)
        catalog = CatalogStore(this)
        watchNetwork()
        // Internet stream of the FM station played, once its name is stable: offered on the FM screen.
        scope.launch {
            combine(state.map { Triple(it.frequency, it.logoName, it.poweredOn) }, settings) { st, set ->
                Triple(st, set.webSuggest, set.webQuality)
            }.distinctUntilChanged()
                .collectLatest { (st, suggest, quality) ->
                    val (freq, name, on) = st
                    if (!suggest || !on || name.isEmpty()) {
                        _state.update { it.copy(fmWeb = null) }
                        return@collectLatest
                    }
                    delay(LOGO_NAME_STABLE_MS)
                    val found = withContext(Dispatchers.IO) { fmStream(name, quality) }
                    _state.update { if (it.frequency == freq) it.copy(fmWeb = found) else it }
                }
        }
        // Logo of the internet station played: chosen by hand, or kept per station and downloaded once.
        scope.launch {
            combine(state.map { it.web }.distinctUntilChanged(), WebLogos.changed, settings.map { it.logos && !it.logosOffline }) { st, _, dl ->
                st to dl
            }.collectLatest { (st, download) ->
                val bitmap = if (st == null) null else withContext(Dispatchers.IO) { WebLogos.load(this@FmService, st, download) }
                _state.update { if (it.web?.id == st?.id) it.copy(webLogo = bitmap) else it }
            }
        }
        session =
            MediaSession(this, "LibreHU-FM").apply {
                setCallback(sessionCallback)
                setSessionActivity(
                    PendingIntent.getActivity(
                        this@FmService,
                        0,
                        Intent(this@FmService, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }
        // Station logo: cached one at once, network lookup once the RDS name is stable (some stations scroll it).
        scope.launch {
            combine(state.map { it.frequency to it.logoName }, settings, StationLogos.changed) { key, set, changed ->
                Triple(key, set.logos, Triple(set.logosOffline, set.serverUrl, set.countryCode to changed))
            }.distinctUntilChanged()
                .map { it.first }
                .collectLatest { (freq, name) ->
                    val cached = withContext(Dispatchers.IO) { logos.cached(freq) }
                    _state.update { if (it.frequency == freq) it.copy(logo = cached) else it }
                    if (name.isEmpty()) return@collectLatest
                    delay(LOGO_NAME_STABLE_MS)
                    val found = withContext(Dispatchers.IO) { logos.find(freq, name) }
                    if (found != null) _state.update { if (it.frequency == freq) it.copy(logo = found) else it }
                }
        }
        // RDS settings applied at once while the radio plays.
        scope.launch {
            settings
                .map { listOf(it.rds, it.radioText, it.pty, it.rtPlus) }
                .distinctUntilChanged()
                .collect { (rds, radioText, pty, rtPlus) ->
                    if (!radioText) _state.update { it.copy(radioText = "") }
                    if (!pty) _state.update { it.copy(pty = 0) }
                    if (!rtPlus) _state.update { it.copy(song = "", artist = "") }
                    chip.execute {
                        if (!state.value.poweredOn) return@execute
                        if (rds && rdsThread == null) {
                            FmNative.setRds(true)
                            startRds()
                        } else if (!rds && rdsThread != null) {
                            stopRds()
                            FmNative.setRds(false)
                            _state.update {
                                it.copy(ps = "", radioText = "", song = "", artist = "", callSign = "", pty = 0, tp = false, ta = false)
                            }
                        }
                    }
                }
        }
        // Band plan changed: frequency moved onto the new band's channels; a playing radio is powered again, the
        // driver sets the de-emphasis at power-up.
        scope.launch {
            settings
                .map { it.band }
                .distinctUntilChanged()
                .drop(1)
                .collect { region ->
                    chip.execute {
                        applyRegion(region)
                        val f = Band.clamp(state.value.frequency)
                        if (f != state.value.frequency) setFrequency(f)
                        if (state.value.poweredOn) {
                            powerOff(keepTa = false)
                            powerOn()
                        } else if (standby) {
                            powerDownChip()
                        }
                    }
                }
        }
        scope.launch {
            // Not on each signal reading (every second): the session, widget and notification do not show it.
            val shown =
                state.map {
                    it.copy(
                        rssi = null,
                        stereo = false,
                        hd = if (it.source == Source.HD) it.hd.copy(bars = 0) else HdState(),
                        pmr = if (it.source == Source.PMR) it.pmr.copy(bars = 0, busy = emptySet()) else PmrState(),
                    )
                }
            shown.distinctUntilChanged().collect { s ->
                updateSession(s)
                RadioWidget.updateAll(this@FmService, s)
                if (s.playing || s.standby) notify(s)
            }
        }
        // Forced mono and search threshold applied at once while the chip is on.
        scope.launch {
            settings
                .map { it.forceMono to it.localSearch }
                .distinctUntilChanged()
                .drop(1)
                .collect { chip.execute { if (state.value.poweredOn || standby) applyReception() } }
        }
        // DAB+ dongle: the engine's state and the stations found into the radio state; its pictures decoded aside.
        scope.launch {
            combine(dab.engine.state, dab.store.state, dab.hd.state.map { it.stick }.distinctUntilChanged(), dab.receivers) { e, st, lent, r ->
                { onDabState(e, st, lent, r) }
            }.collect { it() }
        }
        scope.launch {
            combine(dab.receivers, settings.map { it.band }.distinctUntilChanged()) { r, band -> r to band }.collect { (r, band) ->
                val stick = if (!r.hd) HdStick.NONE else if (r.asleep) HdStick.ASLEEP else HdStick.GIVEN
                _state.update { it.copy(hdStick = stick, pmrStick = r.rtlSdr && band.pmr) }
            }
        }
        // One radio at a time: FM asked for during a scan of the DAB+ band ends the scan.
        scope.launch {
            state.map { it.poweredOn }.distinctUntilChanged().collect { on -> if (on && settings.value.oneRadio) endDabScan() }
        }
        // HD Radio: what the stick receives, and the station it listens to while the FM plays it.
        dab.hd.onEnd = { t, why -> scope.launch { onHdEnd(t, why) } }
        scope.launch { dab.hd.state.collect(::onHdState) }
        scope.launch {
            state
                .map { s ->
                    when {
                        s.source == Source.FM && s.poweredOn && !s.scanning -> s.frequency
                        s.source == Source.HD && s.hdWanted -> null
                        else -> 0
                    }
                }
                .distinctUntilChanged()
                .collectLatest { f ->
                    // Steps along the band and the short time without FM between two sources change nothing.
                    delay(if (f == 0) HD_REST_MS else HD_SETTLE_MS)
                    if (f == 0) dab.hd.rest() else if (f != null) dab.hd.listen(f * 100)
                }
        }
        dab.pmr.onFocusTaken = { t -> scope.launch { if (dab.pmr.isCurrent(t) && state.value.pmrWanted) pauseStick() } }
        scope.launch { dab.pmr.state.collect(::onPmrState) }
        scope.launch { settings.map { Triple(it.hdRadio, it.band, it.oneRadio) }.distinctUntilChanged().collect { updateStick() } }
        scope.launch {
            dab.engine.state
                .map { it.slide }
                .distinctUntilChanged()
                .collectLatest { bytes ->
                    val picture = bytes?.let { b -> withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(b, 0, b.size) }.getOrNull() } }
                    _state.update { it.copy(dabSlide = picture) }
                }
        }
        scope.launch { settings.map { it.trafficAnnouncements }.distinctUntilChanged().collect { dab.announcements = it } }
        scope.launch { settings.map { it.dabAntennaPower }.distinctUntilChanged().collect { dab.antennaPower = it } }
        // A dongle plugged in before the radio started: connected now (Android asks once for the USB access).
        dab.connect()
        // Antenna amplifier setting applied at once (chip thread, in order with the power up / down).
        scope.launch {
            settings
                .map { it.antennaPower }
                .distinctUntilChanged()
                .drop(1)
                .collect { on -> chip.execute { bridge.setAntennaPower(on) } }
        }
        // Traffic announcements turned off during the standby: the chip goes off.
        scope.launch {
            settings
                .map { it.trafficAnnouncements }
                .distinctUntilChanged()
                .drop(1)
                .collect { on -> if (!on) chip.execute { if (standby) powerDownChip() } }
        }
        // Signal and stereo of the tuned station, every second while the chip is on.
        scope.launch {
            while (true) {
                delay(SIGNAL_POLL_MS)
                val s = state.value
                if (!s.poweredOn && !s.standby) {
                    if (s.rssi != null) _state.update { it.copy(rssi = null, stereo = false) }
                    // Radio off: wait for it to come on rather than waking up every second.
                    state.first { it.poweredOn || it.standby }
                    continue
                }
                if (s.scanning || s.busy || !signalPending.compareAndSet(false, true)) continue
                chip.execute {
                    signalPending.set(false)
                    if (!state.value.poweredOn && !standby) return@execute
                    val sig = FmNative.getSignal()
                    _state.update { it.copy(rssi = sig?.getOrNull(0), stereo = sig?.getOrNull(1) == 1) }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        // Started with startForegroundService(): always go foreground first.
        startForegroundCompat(state.value)
        when (intent?.action) {
            ACTION_PLAY -> {
                play()
            }

            ACTION_PAUSE -> {
                pause()
            }

            ACTION_TOGGLE -> {
                if (state.value.playing) pause() else play()
            }

            ACTION_PLAY_WEB -> {
                val id = intent.getStringExtra(EXTRA_STATION)
                // A station of the catalogue (not saved) comes whole; a saved one by its id.
                val given = intent.getStringExtra(EXTRA_STATION_JSON)?.let { runCatching { WebStation.fromJson(org.json.JSONObject(it)) }.getOrNull() }
                val st = given ?: state.value.webStations.firstOrNull { it.id == id } ?: state.value.web
                val fromFm = intent.getIntExtra(EXTRA_FROM_FM, 0)
                // One of the saved stations (screen, launcher): next / previous go through the saved ones.
                if (given == null && id != null) webQueue = emptyList()
                if (st != null) playWeb(st, fromFm)
            }

            ACTION_PLAY_FM -> {
                playFm()
            }

            ACTION_PLAY_DAB -> {
                playDab(intent.getStringExtra(EXTRA_STATION))
            }

            ACTION_DAB_SCAN -> {
                scanDab()
            }

            ACTION_PLAY_HD -> {
                // Without a program (launcher, phone): the one played, else the one offered, else the first.
                val s = state.value
                playHd(intent.getIntExtra(EXTRA_PROGRAM, if (s.source == Source.HD) s.hdProgram else s.hdOffer?.id ?: 0))
            }

            ACTION_PLAY_PMR -> {
                playPmr(intent.getIntExtra(EXTRA_CHANNEL, state.value.pmrChannel))
            }

            ACTION_DAB_FAVOURITE -> {
                (intent.getStringExtra(EXTRA_STATION) ?: state.value.dab?.key)?.let(::serviceKey)?.let { dab.store.toggleFavourite(it) }
            }

            ACTION_NEXT -> {
                next(true)
            }

            ACTION_PREVIOUS -> {
                next(false)
            }

            ACTION_SEEK_UP -> {
                leaveStick()
                seek(true)
            }

            ACTION_SEEK_DOWN -> {
                leaveStick()
                seek(false)
            }

            ACTION_STEP_UP -> {
                tune(state.value.frequency + Band.STEP)
                leaveStick()
            }

            ACTION_STEP_DOWN -> {
                tune(state.value.frequency - Band.STEP)
                leaveStick()
            }

            ACTION_TUNE -> {
                tune(intent.getIntExtra(EXTRA_FREQUENCY, state.value.frequency))
                // An FM station chosen while an internet or DAB station plays: the radio goes back to FM.
                if (state.value.source != Source.FM && state.value.playing) playFm() else leaveStick()
            }

            ACTION_SCAN -> {
                leaveStick()
                scan()
            }

            ACTION_STOP_SCAN -> {
                FmNative.stopScan()
            }

            ACTION_TOGGLE_PRESET -> {
                togglePreset()
            }

            ACTION_STOP_STANDBY -> {
                chip.execute { if (standby) powerDownChip() }
            }

            ACTION_RETRY_AUDIO -> {
                chip.execute { retryAudio() }
            }

            else -> {}
        }
        chip.execute { if (!state.value.playing && !standby) scope.launch { stopForeground(STOP_FOREGROUND_REMOVE) } }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        dab.hd.onEnd = { _, _ -> }
        dab.hd.rest()
        dab.pmr.onFocusTaken = {}
        dab.pmr.rest()
        _state.update { it.copy(hdWanted = false, pmrWanted = false) }
        chip.execute { if (state.value.poweredOn || standby) powerDownChip() }
        chip.shutdown()
        web.release()
        network?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        session.release()
        bridge.release()
        scope.cancel()
        super.onDestroy()
    }

    // --- Source: FM or internet (main thread) ----------------------------------------------------------------------

    /** Play: the source played last. */
    private fun play() {
        val s = state.value
        val st = s.web
        when {
            s.source == Source.WEB && st != null -> playWeb(st)
            s.source == Source.DAB -> playDab(s.dab?.key)
            s.source == Source.HD -> playHd(s.hdProgram)
            s.source == Source.PMR -> playPmr(s.pmrChannel)
            else -> playFm()
        }
    }

    private fun pause() {
        fmAfterScan = false
        when (state.value.source) {
            Source.WEB -> web.stop()
            Source.DAB -> pauseDab()
            Source.HD, Source.PMR -> pauseStick()
            Source.FM -> powerOff()
        }
    }

    /** FM again: the internet stream or the DAB station stopped, then the chip powered. */
    private fun playFm() {
        // Source first: the stream's stop must not take the service out of the foreground that FM now needs.
        setSource(Source.FM)
        if (web.current.wanted) web.stop()
        if (dab.wanted || state.value.dabWanted) pauseDab()
        stopStick { powerOn() }
        // Heard already on this station: the stick goes on with it, the way back to HD Radio is at once.
        if (dab.forHd) dab.hd.listen(state.value.frequency * 100)
    }

    /**
     * A DAB station ([key], else the last one played, else the first found): the FM chip and the internet stream stop,
     * then the dongle plays it. Without a dongle yet, it plays as soon as one is ready (car start, plugged in later).
     */
    private fun playDab(key: String?) {
        val store = dab.store.state.value
        val k = key?.let(::serviceKey) ?: store.lastPlayed ?: store.stations.firstOrNull()?.key
        // Before the source: an RTL-SDR stick then leaves HD Radio, and the engine begins with this station.
        dab.wanted = true
        if (k != null && !dab.engine.state.value.dongle) dab.store.played(k)
        stopStick()
        setSource(Source.DAB)
        if (web.current.wanted) web.stop()
        _state.update { it.copy(dabWanted = true, error = "") }
        chip.execute {
            if (state.value.poweredOn || standby) powerDownChip()
            scope.launch {
                startForegroundCompat(state.value)
                // Without a dongle yet, the engine resumes the station remembered above once it is ready.
                if (k != null) dab.engine.play(k)
                if (!dab.engine.state.value.dongle) dab.connect()
            }
        }
    }

    private fun pauseDab() {
        dab.wanted = false
        dab.engine.pause()
        _state.update { it.copy(dabWanted = false, dabPlaying = false) }
    }

    /**
     * Looks for the DAB+ stations. A stick that another receiver has, or that sleeps, is given to the engine first; the
     * walkie-talkies have it back by themselves after the scan.
     */
    private fun scanDab() {
        val there = dab.receivers.value.let { it.hd || it.pmr || it.dab }
        if (dab.engine.state.value.dongle || !(dab.forHd || dab.forPmr || dab.asleep) || !there) {
            dab.connect()
            dab.engine.scan()
            return
        }
        if (settings.value.oneRadio) silenceForScan() else leaveHd()
        dabScanSeen = false
        // The engine begins with the scan once it has the stick.
        dab.scanAsked = true
        updateStick()
    }

    /** One radio at a time: FM and HD Radio off during the scan; what played comes back as FM after it ([onDabState]). */
    private fun silenceForScan() {
        val s = state.value
        val played = s.hdWanted || (s.source == Source.FM && s.poweredOn)
        if (s.source == Source.HD) stopStick()
        if (s.source == Source.HD) setSource(Source.FM)
        powerOff(keepTa = false)
        chip.execute { if (standby) powerDownChip() }
        fmAfterScan = played
    }

    private fun endDabScan() {
        fmAfterScan = false
        if (!dab.scanAsked) return
        dab.scanAsked = false
        dabScanSeen = false
        updateStick()
    }

    // --- HD Radio (main thread) --------------------------------------------------------------------------------------

    /**
     * A digital program (0 = HD1) of the FM station: the FM chip stops and gives its sound back, then the stick, which
     * already receives the station, plays it. One that slept is opened, then looks for the station.
     */
    private fun playHd(program: Int) {
        val hd = dab.hd.state.value
        if (!hd.stick && (hd.failing || hd.unsupported || state.value.hdStick == HdStick.NONE)) {
            // Asked from outside (launcher, phone), or the stick just went away.
            playFm()
            return
        }
        val khz = state.value.frequency * 100
        setSource(Source.HD)
        if (web.current.wanted) web.stop()
        if (dab.wanted || state.value.dabWanted) pauseDab()
        _state.update { it.copy(hdProgram = program, hdWanted = true, hdMissing = 0, error = "") }
        chip.execute {
            bridge.keepAntenna(true)
            if (state.value.poweredOn || standby) powerDownChip()
            scope.launch {
                val s = state.value
                // Another choice meanwhile (powering the chip down takes a moment).
                if (s.source != Source.HD || !s.hdWanted || s.hdProgram != program) return@launch
                startForegroundCompat(s)
                dab.hd.play(khz, program)
            }
        }
    }

    /**
     * HD Radio or the walkie-talkies silent at once, if they were playing; [next] (the FM powered up) goes before the
     * aerial may lose its supply.
     */
    private fun stopStick(next: () -> Unit = {}) {
        val was = state.value.let { it.hdWanted || it.pmrWanted }
        if (was) {
            dab.hd.rest()
            dab.pmr.rest()
            _state.update { it.copy(hdWanted = false, pmrWanted = false) }
        }
        next()
        if (was) chip.execute { bridge.keepAntenna(false) }
    }

    private fun pauseStick() {
        stopStick()
        if (!standby) stopForeground(STOP_FOREGROUND_REMOVE)
    }

    /** The FM of the same station (or of the one just tuned) instead of HD Radio: playing if it played. */
    private fun leaveHd() {
        if (state.value.source == Source.HD) backToFm()
    }

    /** An FM command (seek, step, scan) while HD Radio or the walkie-talkies are the source. */
    private fun leaveStick() {
        if (state.value.source == Source.HD || state.value.source == Source.PMR) backToFm()
    }

    private fun backToFm() {
        if (state.value.playing) playFm() else setSource(Source.FM)
    }

    /** The sound of a program ended by itself. What was asked since then goes first. */
    private fun onHdEnd(
        t: HdTarget,
        why: HdEnd,
    ) {
        val s = state.value
        if (!dab.hd.isCurrent(t) || s.source != Source.HD || !s.hdWanted) return
        Log.i(TAG, "HD Radio ended: $why")
        if (why == HdEnd.LOST) _state.update { it.copy(hdMissing = s.frequency) }
        if (why == HdEnd.FOCUS) pauseStick() else playFm()
    }

    private fun onHdState(hd: HdState) {
        _state.update { it.copy(hd = hd) }
        val s = state.value
        val song = s.hdPlayed?.takeIf { s.source == Source.HD && hd.sound && it.title.isNotBlank() } ?: return
        if (song.nowPlaying == lastHdSong) return
        lastHdSong = song.nowPlaying
        TitleHistory.add(this, HeardTitle(System.currentTimeMillis(), s.frequency, s.hdTitle, song.artist, song.title))
    }

    // --- PMR446 (main thread) ----------------------------------------------------------------------------------------

    /**
     * Listens to the walkie-talkies: a [channel] (1..16), or 0 for whichever somebody speaks on. The other sources stop.
     * A stick pulled out meanwhile is waited for.
     */
    private fun playPmr(channel: Int) {
        // Asked from outside (launcher, phone) without a stick, or where the band is not theirs: what plays goes on.
        if (!settings.value.band.pmr || (state.value.source != Source.PMR && !state.value.pmrStick)) return
        store.pmrChannel = channel.coerceIn(0, PmrTuner.CHANNELS)
        _state.update { it.copy(pmrChannel = store.pmrChannel, error = "") }
        endDabScan()
        setSource(Source.PMR)
        if (web.current.wanted) web.stop()
        if (dab.wanted || state.value.dabWanted) pauseDab()
        if (dab.pmr.state.value.unsupported) return
        if (state.value.pmrWanted) {
            // Another channel: the sound goes on without a break.
            dab.pmr.play(state.value.pmrChannel)
            return
        }
        _state.update { it.copy(pmrWanted = true) }
        chip.execute {
            bridge.keepAntenna(true)
            if (state.value.poweredOn || standby) powerDownChip()
            scope.launch {
                val s = state.value
                // Another choice meanwhile (powering the chip down takes a moment).
                if (s.source != Source.PMR || !s.pmrWanted) return@launch
                startForegroundCompat(s)
                dab.pmr.play(s.pmrChannel)
            }
        }
    }

    private fun onPmrState(p: PmrState) {
        _state.update {
            // Who spoke and when: on the screen until the radio stops, never kept.
            val call = if (p.channel > 0 && p.channel != it.pmr.channel) PmrCall(p.channel, System.currentTimeMillis()) else it.pmrLast
            it.copy(pmr = p, pmrLast = call)
        }
        if (p.unsupported && state.value.pmrWanted) pauseStick()
    }

    /** Gives an RTL-SDR stick to HD Radio, to PMR446, to DAB+ or to nobody, after a change of source, band plan or setting. */
    private fun updateStick() {
        val set = settings.value
        dab.forHd = StickUse.forHd(set.hdRadio, set.band, state.value.source, dab.scanAsked)
        dab.forPmr = StickUse.forPmr(set.band, state.value.source, dab.scanAsked)
        dab.asleep = StickUse.asleep(set.oneRadio, state.value.source, dab.scanAsked)
        if (!dab.forHd) leaveHd()
        // Another band plan: its walkie-talkies are elsewhere.
        if (!set.band.pmr && state.value.source == Source.PMR) backToFm()
        dab.connect(ask = false)
    }

    /**
     * What the DAB engine and its station list report (main thread); [lent]: HD Radio has the stick meanwhile; [r]: the
     * receivers plugged in.
     */
    private fun onDabState(
        e: EngineState,
        st: Snapshot,
        lent: Boolean,
        r: Receivers,
    ) {
        // A scan asked for while HD Radio had the stick, or while it slept: under way, then done, and the stick goes back.
        // What waits for the end of it (FM, the walkie-talkies) doesn't wait for a stick that fails or was pulled out.
        val lost = (fmAfterScan || state.value.source == Source.PMR) && (e.notResponding || e.unsupportedDongle || !(r.hd || r.dab))
        if (dab.scanAsked && e.scan != null) {
            dabScanSeen = true
        } else if (dab.scanAsked && (dabScanSeen || lost)) {
            val back = fmAfterScan
            endDabScan()
            // Not over the sound of another app started meanwhile.
            if (back && state.value.source == Source.FM && !audioManager.isMusicActive) playFm()
        }
        val playing = e.playing || e.tuning
        // Sound stopped while the dongle stays: paused here or by another player (focus lost); no resume later.
        if (dabWasPlaying && !playing && e.dongle && e.scan == null) dab.wanted = false
        dabWasPlaying = playing
        val status =
            when {
                e.unsupportedDongle -> DabStatus.UNSUPPORTED
                e.notResponding -> DabStatus.NOT_RESPONDING
                // Being opened: it can take two seconds.
                !e.dongle && r.dab && !r.asleep -> if (dab.wanted) DabStatus.TUNING else DabStatus.READY
                !e.dongle -> if (lent || r.pmr || (r.asleep && (r.dab || r.hd))) DabStatus.READY else DabStatus.NO_DONGLE
                e.scan != null -> DabStatus.SCANNING
                e.problem != null -> DabStatus.UNPLAYABLE
                e.tuning -> DabStatus.TUNING
                e.playing && e.reception == Reception.LOST -> DabStatus.NO_SIGNAL
                e.playing && e.reception == Reception.WEAK -> DabStatus.WEAK
                e.playing -> DabStatus.PLAYING
                else -> DabStatus.READY
            }
        val np = e.nowPlaying
        val station = e.current ?: st.lastPlayed?.let(st::station)
        if (np != null && np.isSong && np.display != lastDabSong) {
            lastDabSong = np.display
            TitleHistory.add(this, HeardTitle(System.currentTimeMillis(), 0, station?.label.orEmpty().trim(), np.artist.orEmpty(), np.title.orEmpty()))
        }
        _state.update {
            it.copy(
                dabStatus = status,
                dabStations = st.stations.map(DabRadio::station),
                dabFavourites = st.favourites.map { k -> k.toString() },
                dab = station?.let(DabRadio::station) ?: it.dab,
                // Waiting for a dongle (or for it to come back) still counts as playing: the station starts once it is there.
                dabWanted = playing || (dab.wanted && !e.dongle),
                dabPlaying = e.playing && !e.tuning && e.reception != Reception.LOST,
                dabText = np?.display.orEmpty(),
                dabBars = e.signalBars,
                dabScan = e.scan?.let { p -> DabScan(p.channel, p.index, p.total, p.services) },
            )
        }
        if (!state.value.dabWanted && state.value.source == Source.DAB && !standby) stopForeground(STOP_FOREGROUND_REMOVE)
    }

    /**
     * An internet station: the FM chip is switched off (the traffic announcement standby too), then the stream plays.
     * The state says "playing" at once so that the service stays in the foreground meanwhile.
     */
    private fun playWeb(
        st: WebStation,
        fromFm: Int = 0,
    ) {
        stopStick()
        setSource(Source.WEB)
        if (dab.wanted || state.value.dabWanted) pauseDab()
        store.webCurrent = st.id
        _state.update {
            it.copy(web = st, webWanted = true, webTitle = if (it.web?.id == st.id) it.webTitle else "", error = "", webFromFm = fromFm)
        }
        rememberHeard(st)
        if (st.rbUuid.isNotBlank()) {
            val server = settings.value.serverUrl
            scope.launch(Dispatchers.IO) { runCatching { catalog.countClick(server, st.rbUuid) } }
        }
        chip.execute {
            if (state.value.poweredOn || standby) powerDownChip()
            scope.launch {
                startForegroundCompat(state.value)
                web.play(st)
            }
        }
    }

    private fun setSource(source: Source) {
        if (state.value.source == source) return
        store.source = source
        _state.update { it.copy(source = source) }
        fmAfterScan = false
        dab.scanAsked = false
        updateStick()
    }

    /** What the internet player reports (main thread). */
    private fun onWebStatus(w: WebPlayer.Status) {
        // A new song title sent by the stream: into the history of the titles heard ("Artist - Title").
        if (w.playing && w.title.isNotBlank() && w.title != state.value.webTitle) {
            val parts = w.title.split(" - ", limit = 2).map { it.trim() }
            val (artist, song) = if (parts.size == 2 && parts.all { it.isNotEmpty() }) parts[0] to parts[1] else "" to w.title
            TitleHistory.add(this, HeardTitle(System.currentTimeMillis(), 0, w.station?.name.orEmpty(), artist, song))
        }
        _state.update {
            it.copy(
                webWanted = w.wanted,
                webPlaying = w.playing,
                webBuffering = w.buffering,
                webRetrying = w.retrying,
                webTitle = w.title,
                webCodec = codecLabel(w.mime),
                webBitrate = w.bitrate,
            )
        }
        if (!w.wanted && state.value.source == Source.WEB && !standby) stopForeground(STOP_FOREGROUND_REMOVE)
    }

    /** Next / previous internet station, in the list it was started from (catalogue or saved stations). */
    private fun nextWeb(forward: Boolean) {
        val s = state.value
        WebQueue.step(s.webStations, webQueue, s.web, forward)?.let { playWeb(it) }
    }

    private var heardJob: Job? = null

    /** A station that is not saved, listened to for a while (not one passed by with next): among the recent ones. */
    private fun rememberHeard(st: WebStation) {
        heardJob?.cancel()
        heardJob =
            scope.launch {
                delay(HEARD_MS)
                val s = state.value
                if (s.web?.id != st.id || !s.webWanted) return@launch
                val recent = WebQueue.recent(s.webRecent, st, s.webStations)
                if (recent == s.webRecent) return@launch
                store.webRecent = recent
                _state.update { it.copy(webRecent = recent) }
            }
    }

    /**
     * Internet stream of the FM station named [name]: the catalogue kept for the country when there is one, else a
     * search by name on Radio Browser (as for the logos); only a good name match ([WebCatalog.matchFm]).
     */
    private fun fmStream(
        name: String,
        quality: WebQuality,
    ): WebStation? {
        val set = settings.value
        val kept = Catalogs.kept(this, set.countryCode)?.stations
        val candidates =
            kept ?: StationLogos.queries(name).flatMap { q ->
                runCatching { catalog.search(set.serverUrl, set.countryCode, q) }.getOrDefault(emptyList())
            }
        return WebCatalog.matchFm(name, candidates, quality)?.toWebStation()
    }

    /** "online" follows the network that has a validated internet connection (offer of the FM stations' streams). */
    private fun watchNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb =
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(
                    n: Network,
                    caps: NetworkCapabilities,
                ) {
                    val ok = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    val was = state.value.online
                    _state.update { it.copy(online = ok) }
                    // Back online while a stream waits to reconnect (tunnel, no coverage): at once.
                    if (ok && !was) scope.launch { web.retryNow() }
                }

                override fun onLost(n: Network) {
                    _state.update { it.copy(online = false) }
                }
            }
        try {
            cm.registerDefaultNetworkCallback(cb)
            network = cb
        } catch (e: Exception) {
            Log.w(TAG, "network callback: ${e.message}")
        }
    }

    private fun userAgent(): String {
        val version =
            try {
                packageManager.getPackageInfo(packageName, 0).versionName
            } catch (_: Exception) {
                null
            }
        return "LibreHU-FM/${version ?: "dev"}"
    }

    // --- Chip ----------------------------------------------------------------------------------------------------

    private fun powerOn() =
        chip.execute {
            if (FmNative.loadError != null) return@execute
            if (standby) {
                resumeFromStandby()
                return@execute
            }
            if (state.value.poweredOn) return@execute
            if (!bridge.managesAudioFocus && !requestFocus()) {
                fail(getString(R.string.error_focus))
                return@execute
            }
            setBusy(true)
            val mode = settings.value.audioMode
            audio.preparePatch(mode)
            if (!deviceOpen) deviceOpen = FmNative.openDev()
            val freq = state.value.frequency
            var powered = deviceOpen && FmNative.powerUp(Band.mhz(freq))
            if (deviceOpen && !powered) {
                // The combo chip's FM function may not be up yet (WMT): close, wait, open again and retry once.
                Log.w(TAG, "powerUp failed, retrying")
                FmNative.closeDev()
                Thread.sleep(POWER_UP_RETRY_MS)
                deviceOpen = FmNative.openDev()
                powered = deviceOpen && FmNative.powerUp(Band.mhz(freq))
            }
            if (!powered) {
                val opened = deviceOpen
                if (opened) FmNative.closeDev()
                deviceOpen = false
                audio.stop()
                abandonFocus()
                fail(getString(if (opened) R.string.error_power_up else R.string.error_open))
                return@execute
            }
            bridge.onRadioOn()
            FmNative.setRds(settings.value.rds)
            // Tune once powered, like Jancar (powerUp in 100 kHz units, tune in 10 kHz units on the AC8257).
            FmNative.tune(Band.mhz(freq))
            FmNative.setMute(false)
            // The chip starts in stereo.
            monoSet = false
            applyReception()
            audio.start(mode)
            _state.update { it.copy(poweredOn = true, busy = false, error = "", audioPath = audio.path, micNeeded = micMissing()) }
            startRds()
            // The render thread reports a missing capture permission asynchronously.
            Thread.sleep(500)
            if (audio.lastError.isNotEmpty()) _state.update { it.copy(error = audio.lastError) }
        }

    /**
     * Pause, or another source took the audio focus. With the traffic announcements on and a station that has them
     * (TP), the chip stays on in standby for the announcements; otherwise it goes off.
     */
    private fun powerOff(keepTa: Boolean = true) {
        // The search holds the chip thread for several seconds: ended first, or the pause does nothing meanwhile.
        if (state.value.scanning) FmNative.stopScan()
        chip.execute {
            if (!state.value.poweredOn) return@execute
            if (keepTa && taStandbyAllowed()) enterStandby() else powerDownChip()
        }
    }

    /** Chip off, the radio playing or in standby (chip thread). */
    private fun powerDownChip() {
        if (state.value.announcing) endAnnouncement()
        stopRds()
        audio.stop()
        FmNative.setRds(false)
        FmNative.powerDown(0)
        if (deviceOpen) {
            FmNative.closeDev()
            deviceOpen = false
        }
        clearFmPreStop()
        bridge.onRadioOff()
        abandonFocus()
        standby = false
        _state.update {
            it.copy(
                poweredOn = false,
                standby = false,
                announcing = false,
                busy = false,
                audioPath = FmAudio.Path.NONE,
                rssi = null,
                stereo = false,
                alarm = false,
            )
        }
        scope.launch {
            cancelAlarm()
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    // --- Traffic announcements (TA) ------------------------------------------------------------------------------

    /**
     * Standby only on a traffic programme (TP), with RDS, and not when the head unit arbitrates the audio focus
     * (ivi-services: the radio cannot take the focus back for an announcement).
     */
    private fun taStandbyAllowed(): Boolean {
        val s = settings.value
        return s.trafficAnnouncements && s.rds && state.value.tp && !bridge.managesAudioFocus && rdsThread != null
    }

    /** Another source plays: sound off and focus given back; chip, RDS and antenna kept (chip thread). */
    private fun enterStandby() {
        audio.stop()
        FmNative.setMute(true)
        abandonFocus()
        standby = true
        _state.update { it.copy(poweredOn = false, standby = true, busy = false, audioPath = FmAudio.Path.NONE) }
        Log.i(TAG, "traffic announcements: standby on ${Band.format(state.value.frequency)}")
    }

    /**
     * The sound goes through the app (capture) and RECORD_AUDIO is missing: the radio screen then asks for it, with the
     * reason, instead of a permission request at launch.
     */
    private fun micMissing(): Boolean =
        audio.path == FmAudio.Path.RENDER && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED

    /** Microphone access just given: start the sound again, the chip stays on (chip thread). */
    private fun retryAudio() {
        if (!state.value.poweredOn || standby) {
            _state.update { it.copy(micNeeded = false) }
            return
        }
        audio.stop()
        audio.start(settings.value.audioMode)
        _state.update { it.copy(error = "", audioPath = audio.path, micNeeded = micMissing()) }
        Thread.sleep(500)
        if (audio.lastError.isNotEmpty()) _state.update { it.copy(error = audio.lastError) }
    }

    /** Play pressed during the standby: the radio plays again without powering the chip up (chip thread). */
    private fun resumeFromStandby() {
        if (state.value.announcing) endAnnouncement()
        if (!bridge.managesAudioFocus && !requestFocus()) {
            fail(getString(R.string.error_focus))
            return
        }
        standby = false
        FmNative.setMute(false)
        audio.start(settings.value.audioMode)
        _state.update { it.copy(poweredOn = true, standby = false, error = "", audioPath = audio.path, micNeeded = micMissing()) }
    }

    /**
     * TA flag of the station (TP and TA: an announcement on air). In standby the radio takes a transient audio focus
     * (the other app pauses) and plays; while the radio plays ducked, its volume goes back to full (chip thread).
     */
    private fun trafficAnnouncement(on: Boolean) {
        if (!on) {
            taBlocked = false
            if (state.value.announcing) endAnnouncement()
            return
        }
        if (!settings.value.trafficAnnouncements || state.value.announcing || taBlocked) return
        if (standby) {
            if (!requestTaFocus()) return
            audio.volume = 1f
            FmNative.setMute(false)
            audio.start(settings.value.audioMode)
        } else if (state.value.poweredOn) {
            taVolume = audio.volume
            audio.volume = 1f
        } else {
            return
        }
        announceSince = SystemClock.elapsedRealtime()
        _state.update { it.copy(announcing = true, audioPath = audio.path, micNeeded = micMissing()) }
        Log.i(TAG, "traffic announcement on ${state.value.title}")
        // A TA flag stuck on (some stations): the announcement ends after TA_MAX_MS, until the flag drops.
        scope.launch {
            delay(TA_MAX_MS)
            chip.execute {
                if (state.value.announcing && SystemClock.elapsedRealtime() - announceSince >= TA_MAX_MS) {
                    Log.w(TAG, "traffic announcement longer than ${TA_MAX_MS / 60_000} min: ended")
                    taBlocked = true
                    endAnnouncement()
                }
            }
        }
    }

    private fun endAnnouncement() {
        if (standby) {
            FmNative.setMute(true)
            audio.stop()
            abandonTaFocus()
            _state.update { it.copy(announcing = false, audioPath = FmAudio.Path.NONE) }
        } else {
            taVolume?.let { audio.volume = it }
            taVolume = null
            _state.update { it.copy(announcing = false) }
        }
    }

    private val taFocusListener =
        AudioManager.OnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                chip.execute { if (standby && state.value.announcing) endAnnouncement() }
            }
        }

    private fun requestTaFocus(): Boolean {
        val req =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                ).setOnAudioFocusChangeListener(taFocusListener)
                .build()
        taFocus = req
        return audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonTaFocus() {
        taFocus?.let { audioManager.abandonAudioFocusRequest(it) }
        taFocus = null
    }

    // --- Reception, clock, alarm ---------------------------------------------------------------------------------

    /** Forced mono and seek / scan threshold of the settings, after each power-up and change (chip thread). */
    private fun applyReception() {
        val s = settings.value
        val monoOk = if (s.forceMono || monoSet) FmNative.setForceMono(s.forceMono) else true
        monoSet = s.forceMono && monoOk
        if (s.localSearch || searchSet) {
            FmNative.setSearchThreshold(if (s.localSearch) FmNative.SEARCH_LOCAL else FmNative.SEARCH_DX)
            searchSet = s.localSearch
        }
        _state.update { it.copy(monoUnsupported = s.forceMono && !monoOk) }
    }

    /**
     * RDS clock time (group 4A, once a minute): the head unit's clock is set when it is more than a minute off, after
     * two clock times one minute apart (a corrupted group is not taken). RDS thread.
     */
    private fun clockTime(ct: IntArray) {
        if (ct.size < 5) return
        val (y, mo, d, h, mi) = ct
        if (y !in 2024..2099 || mo !in 1..12 || d !in 1..31 || h !in 0..23 || mi !in 0..59) return
        val utc =
            Calendar
                .getInstance(TimeZone.getTimeZone("UTC"))
                .apply {
                    clear()
                    set(y, mo - 1, d, h, mi, 0)
                }.timeInMillis
        val at = SystemClock.elapsedRealtime()
        val consistent = lastClock != 0L && abs((utc - lastClock) - (at - lastClockAt)) < CLOCK_TOLERANCE_MS
        lastClock = utc
        lastClockAt = at
        if (!consistent) return
        val off = utc - System.currentTimeMillis()
        if (abs(off) < CLOCK_MAX_OFFSET_MS) return
        if (setClock(utc)) Log.i(TAG, "clock set from the RDS of ${state.value.title}: ${off / 1000} s")
    }

    /** AlarmManager.setTime with SET_TIME (privileged install), else `date` as root and TIME_SET for the apps. */
    private fun setClock(utc: Long): Boolean {
        try {
            getSystemService(AlarmManager::class.java).setTime(utc)
            return true
        } catch (_: SecurityException) {
        }
        val stamp = SimpleDateFormat("MMddHHmmyyyy.ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(utc))
        return try {
            val p =
                ProcessBuilder(*Su.argv("date -u $stamp && am broadcast -a android.intent.action.TIME_SET"))
                    .redirectErrorStream(true)
                    .start()
            p.inputStream.readBytes()
            p.waitFor() == 0
        } catch (e: Exception) {
            Log.w(TAG, "clock not set: ${e.message}")
            false
        }
    }

    /** Programme type 31 on air: a heads-up notification (alarm / emergency). */
    private fun showAlarm(s: RadioState) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL_ID, getString(R.string.notif_alerts), NotificationManager.IMPORTANCE_HIGH),
        )
        val station = s.title.ifBlank { "FM ${Band.format(s.frequency)}" }
        nm.notify(
            ALERT_NOTIFICATION_ID,
            Notification
                .Builder(this, ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_radio)
                .setContentTitle(getString(R.string.alarm_title, station))
                .setContentText(s.nowPlaying.ifBlank { getString(R.string.alarm_text) })
                .setCategory(Notification.CATEGORY_ALARM)
                .setContentIntent(session.controller.sessionActivity)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun cancelAlarm() = getSystemService(NotificationManager::class.java).cancel(ALERT_NOTIFICATION_ID)

    /**
     * MediaTek's audio policy mutes the media strategy of the primary output on `AudioFmPreStop=1` ("mute for FM app
     * with Handle 13" in the logcat): every app goes silent, phone calls aside, until `AudioFmPreStop=0`. Jancar's radio
     * only ever sends 0 (FmService.onDestroy); the mute may have been counted several times, so it is sent a few times
     * (a 0 without a pending mute does nothing).
     */
    private fun clearFmPreStop() {
        repeat(FM_PRESTOP_CLEARS) { audioManager.setParameters("AudioFmPreStop=0") }
    }

    /**
     * MediaTek's FM driver mutes the chip while it tunes, seeks or scans and leaves it muted: AOSP's FmService calls
     * setMute(false) after each tune, otherwise the radio stays silent until a power cycle (pause / play). Not while
     * the audio is ducked to nothing (focus loss mutes the chip on the hardware path).
     */
    private fun unmuteAfterTune() {
        if (audio.volume > 0f) FmNative.setMute(false)
    }

    private fun tune(frequency: Int) =
        chip.execute {
            val f = Band.clamp(frequency)
            if (state.value.poweredOn || standby) {
                if (!FmNative.tune(Band.mhz(f))) Log.w(TAG, "tune $f failed")
                unmuteAfterTune()
            }
            setFrequency(f)
        }

    private fun seek(up: Boolean) =
        chip.execute {
            if (!state.value.poweredOn) return@execute
            setBusy(true)
            val found = FmNative.seek(Band.mhz(state.value.frequency), up)
            val f = (found * 10).roundToInt()
            if (f in Band.MIN..Band.MAX) {
                FmNative.tune(Band.mhz(f))
                setFrequency(f)
            }
            unmuteAfterTune()
            setBusy(false)
        }

    private fun scan() =
        chip.execute {
            if (!state.value.poweredOn) return@execute
            _state.update { it.copy(scanning = true) }
            FmNative.setRds(false)
            val found = FmNative.autoScan()
            FmNative.setRds(settings.value.rds)
            val stations =
                found
                    ?.map { it.toInt() }
                    ?.filter { it in Band.MIN..Band.MAX }
                    ?.distinct()
                    ?.map { Station(it) }
                    .orEmpty()
            if (stations.isNotEmpty()) store.stations = stations
            val target = stations.firstOrNull()?.frequency ?: state.value.frequency
            FmNative.tune(Band.mhz(target))
            unmuteAfterTune()
            _state.update { it.copy(scanning = false, stations = stations.ifEmpty { it.stations }) }
            setFrequency(target)
        }

    /** Next / previous preset, or seek when there is none; next / previous internet station on the internet. */
    private fun next(forward: Boolean) {
        val s = state.value
        if (s.source == Source.WEB) {
            nextWeb(forward)
            return
        }
        if (s.source == Source.DAB) {
            // Next / previous favourite (all the stations without favourites), as in DABplay+.
            if (!s.dabWanted || s.dabStations.isEmpty()) {
                playDab(s.dab?.key)
            } else {
                dab.wanted = true
                dab.engine.skip(if (forward) 1 else -1)
            }
            return
        }
        if (s.source == Source.PMR) {
            playPmr(if (s.pmrWanted) pmrStep(s.pmrChannel, forward) else s.pmrChannel)
            return
        }
        if (s.source == Source.HD) {
            // The other programs of the station, then the FM stations.
            val program = if (s.hdWanted) hdStep(s.hd.programs, s.hdProgram, forward) else s.hdProgram
            if (program != null) {
                playHd(program)
                return
            }
        } else if (!s.poweredOn) {
            powerOn()
            return
        }
        val list =
            s.presets
                .ifEmpty { s.stations }
                .map { it.frequency }
                .sorted()
        if (list.isEmpty()) {
            leaveHd()
            seek(forward)
            return
        }
        val target =
            if (forward) {
                list.firstOrNull { it > s.frequency } ?: list.first()
            } else {
                list.lastOrNull { it < s.frequency } ?: list.last()
            }
        tune(target)
        leaveHd()
    }

    private fun togglePreset() {
        val s = state.value
        val presets =
            if (s.isPreset) {
                s.presets.filterNot { it.frequency == s.frequency }
            } else {
                (s.presets + Station(s.frequency, s.ps.trim())).sortedBy { it.frequency }
            }
        store.presets = presets
        _state.update { it.copy(presets = presets) }
    }

    private fun setFrequency(f: Int) {
        store.frequency = f
        _state.update {
            it.copy(frequency = f, ps = "", radioText = "", song = "", artist = "", callSign = "", pty = 0, tp = false, ta = false, hdMissing = 0)
        }
    }

    /** Band, step, limits and de-emphasis of [r] for the native library (chip thread). */
    private fun applyRegion(r: Region) {
        if (FmNative.loadError != null) return
        FmNative.setRegion(r.chipBand, r.step, r.min, r.max, r.deemphasis75)
        Log.i(TAG, "band plan ${r.name}: ${Band.format(r.min)}-${Band.format(r.max)} MHz, step ${r.step * 100} kHz, " +
            "de-emphasis ${if (r.deemphasis75) 75 else 50} µs")
    }

    private fun setBusy(busy: Boolean) = _state.update { it.copy(busy = busy) }

    private fun fail(message: String) {
        Log.e(TAG, message)
        _state.update { it.copy(busy = false, error = message) }
    }

    // --- RDS -----------------------------------------------------------------------------------------------------

    private fun startRds() {
        if (!settings.value.rds || FmNative.isRdsSupport() != 1) return
        var lastPs = ""
        // Last radiotext, one character per byte: the RT+ tags give positions in it.
        var rt = ""
        // Enhanced RadioText, rebuilt from the raw groups; preferred to the radiotext once the station sent one.
        val ert = Ert()
        var ertFrequency = state.value.frequency
        // Last TA and alarm states seen, to act on their changes only.
        var traffic = false
        var alarm = false
        rdsThread =
            Thread({
                while (rdsThread === Thread.currentThread()) {
                    val events = FmNative.readRds().toInt()
                    val set = settings.value
                    if (state.value.frequency != ertFrequency) {
                        ert.reset()
                        ertFrequency = state.value.frequency
                    }
                    if (events and FmNative.RDS_EVENT_PROGRAMNAME != 0) {
                        val ps = FmNative.getPs()?.let { RdsText.clean(RdsText.decode(it)) }.orEmpty()
                        _state.update { it.copy(ps = ps) }
                        // Same name twice in a row: not a half-received or scrolling one.
                        if (set.rdsPresetNames && ps.isNotBlank() && ps == lastPs) namePreset(ps)
                        lastPs = ps
                    }
                    if ((set.radioText || set.rtPlus) && events and FmNative.RDS_EVENT_LAST_RADIOTEXT != 0) {
                        FmNative.getLrText()?.let(RdsText::decode)?.let { text ->
                            // A new text: the tags received for the last one do not fit it, wait for its own.
                            if (text != rt) _state.update { it.copy(song = "", artist = "") }
                            rt = text
                            if (set.radioText && ert.text.isEmpty()) _state.update { it.copy(radioText = RdsText.clean(text)) }
                        }
                    }
                    if (set.radioText || set.rtPlus) {
                        FmNative.readRdsGroups()?.let { groups ->
                            if (ert.feed(groups)) {
                                if (set.radioText && ert.text.isNotBlank()) _state.update { it.copy(radioText = ert.text) }
                                // eRT+: artist and title tagged in the eRT, preferred to those of the RT+.
                                if (set.rtPlus && (ert.title.isNotEmpty() || ert.artist.isNotEmpty())) {
                                    _state.update { it.copy(song = ert.title, artist = ert.artist) }
                                    heard(ert.title, ert.artist)
                                }
                            }
                        }
                    }
                    // RT+ (tags given by the driver once the radiotext is stable): artist and title of the song.
                    val ertPlus = ert.title.isNotEmpty() || ert.artist.isNotEmpty()
                    if (set.rtPlus && !ertPlus && events and FmNative.RDS_EVENT_RTP_TAG != 0) {
                        val item = FmNative.getRtPlus()?.let { RdsText.rtPlus(rt, it) }
                        _state.update { it.copy(song = item?.first.orEmpty(), artist = item?.second.orEmpty()) }
                        if (item != null) heard(item.first, item.second)
                    }
                    if (set.rdsClock && events and FmNative.RDS_EVENT_UTCDATETIME != 0) {
                        FmNative.getClockTime()?.let(::clockTime)
                    }
                    val infoEvents =
                        FmNative.RDS_EVENT_FLAGS or FmNative.RDS_EVENT_PI_CODE or FmNative.RDS_EVENT_PTY_CODE or
                            FmNative.RDS_EVENT_PROGRAMNAME
                    if (events and infoEvents != 0) {
                        FmNative.getRdsInfo()?.takeIf { it.size >= 4 }?.let { info ->
                            // US stations: call letters from the PI code (RBDS, NRSC-4-B annex D).
                            val call = if (Rbds.appliesTo(set.countryCode)) Rbds.callSign(info[0]) else ""
                            // PTY 31: alarm (RDS) / emergency (RBDS), whatever the PTY display setting.
                            val nowAlarm = info[1] == PTY_ALARM
                            _state.update {
                                it.copy(
                                    callSign = call,
                                    pty = if (set.pty) info[1].coerceIn(0, 31) else 0,
                                    tp = info[2] != 0,
                                    ta = info[3] != 0,
                                    alarm = nowAlarm,
                                )
                            }
                            if (nowAlarm != alarm) {
                                alarm = nowAlarm
                                val st = state.value
                                scope.launch { if (nowAlarm) showAlarm(st) else cancelAlarm() }
                            }
                            // Traffic announcement: TP and TA together.
                            val nowTraffic = info[2] != 0 && info[3] != 0
                            if (nowTraffic != traffic) {
                                traffic = nowTraffic
                                chip.execute { trafficAnnouncement(nowTraffic) }
                            }
                        }
                    }
                    if (set.af && events and FmNative.RDS_EVENT_AF != 0) followAf()
                    try {
                        Thread.sleep(RDS_POLL_MS)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }, "fm-rds").apply { start() }
    }

    /** Signal too weak: the chip tries the RDS alternative frequencies and keeps the best one. */
    private fun followAf() =
        chip.execute {
            if (!state.value.poweredOn) return@execute
            val raw = FmNative.activeAf().toInt() and 0xFFFF
            val f = if (raw > Band.MAX * 2) raw / 10 else raw
            if (f in Band.MIN..Band.MAX && f != state.value.frequency) {
                Log.i(TAG, "RDS AF: ${state.value.frequency} -> $f")
                store.frequency = f
                // Same programme: name and logo stay.
                _state.update { it.copy(frequency = f) }
            }
        }

    /** A song tagged by the station (RT+ / eRT+): into the history of the titles heard. */
    private fun heard(
        title: String,
        artist: String,
    ) {
        val s = state.value
        TitleHistory.add(this, HeardTitle(System.currentTimeMillis(), s.frequency, s.title, artist, title))
    }

    /** Names the current favourite with the RDS name when it has none. */
    private fun namePreset(ps: String) {
        val s = state.value
        if (s.presets.none { it.frequency == s.frequency && it.name.isBlank() }) return
        val presets = s.presets.map { if (it.frequency == s.frequency && it.name.isBlank()) it.copy(name = ps) else it }
        store.presets = presets
        _state.update { it.copy(presets = presets) }
    }

    private fun stopRds() {
        val t = rdsThread
        rdsThread = null
        t?.interrupt()
        t?.join(500)
    }

    // --- Audio focus ---------------------------------------------------------------------------------------------

    private val focusListener =
        AudioManager.OnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    Log.i(TAG, "audio focus lost: radio stopped")
                    powerOff()
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    focusVolume(0f)
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    focusVolume(DUCK_VOLUME)
                }

                AudioManager.AUDIOFOCUS_GAIN -> {
                    focusVolume(1f)
                }
            }
        }

    /** Volume asked by the focus; during a traffic announcement it is the one given back after it. */
    private fun focusVolume(v: Float) {
        if (state.value.announcing && !standby) taVolume = v else audio.volume = v
    }

    private fun requestFocus(): Boolean {
        val req =
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                ).setOnAudioFocusChangeListener(focusListener)
                .build()
        focusRequest = req
        val granted = audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        // Stopped while a call silenced it or a prompt lowered it: that focus is gone, its "gain" never comes.
        if (granted) audio.volume = 1f
        return granted
    }

    private fun abandonFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    // --- Media session, notification -----------------------------------------------------------------------------

    private val sessionCallback =
        object : MediaSession.Callback() {
            override fun onPlay() = play()

            override fun onPause() = pause()

            override fun onStop() {
                web.stop()
                if (dab.wanted || state.value.dabWanted) pauseDab()
                if (state.value.hdWanted || state.value.pmrWanted) pauseStick()
                powerOff(keepTa = false)
                chip.execute { if (standby) powerDownChip() }
            }

            override fun onSkipToNext() = next(true)

            override fun onSkipToPrevious() = next(false)
        }

    /** Station name for the session and the notification, with a fallback per source. */
    private fun shownName(s: RadioState): String =
        s.shownTitle.ifBlank {
            when (s.source) {
                Source.WEB -> getString(R.string.web_radio)
                Source.DAB -> getString(R.string.dab_radio)
                Source.HD -> getString(R.string.source_hd)
                Source.PMR -> pmrTitle(this, s)
                Source.FM -> "FM ${Band.format(s.frequency)}"
            }
        }

    private fun shownLine(s: RadioState): String =
        s.shownNowPlaying.ifBlank {
            when (s.source) {
                Source.WEB -> webLine(s)
                Source.DAB -> dabLine(this, s)
                Source.HD -> hdLine(this, s)
                Source.PMR -> pmrLine(this, s)
                Source.FM -> "FM ${Band.format(s.frequency)} MHz"
            }
        }

    /** Internet station without a song title: its state (connection, reconnection) or the stream's audio. */
    private fun webLine(s: RadioState): String =
        when {
            s.webRetrying -> getString(R.string.web_reconnecting)
            s.webBuffering -> getString(R.string.web_connecting)
            else -> listOf(s.webCodec, if (s.webBitrate > 0) "${s.webBitrate} kbit/s" else "").filter { it.isNotBlank() }
                .joinToString(" ").ifBlank { getString(R.string.web_radio) }
        }

    private fun updateSession(s: RadioState) {
        session.setMetadata(
            MediaMetadata
                .Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, shownName(s))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, shownLine(s))
                .putString(MediaMetadata.METADATA_KEY_ALBUM, getString(R.string.app_name))
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, s.shownLogo)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, s.shownLogo)
                .build(),
        )
        session.setPlaybackState(
            PlaybackState
                .Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP,
                ).setState(
                    if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    1f,
                ).build(),
        )
        session.isActive = s.playing
    }

    private fun buildNotification(s: RadioState): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW),
        )

        fun action(
            icon: Int,
            title: Int,
            act: String,
        ) = Notification.Action
            .Builder(
                android.graphics.drawable.Icon
                    .createWithResource(this, icon),
                getString(title),
                servicePending(this, act),
            ).build()
        return Notification
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_radio)
            .setContentTitle(
                when {
                    s.announcing -> getString(R.string.ta_announcing)
                    s.standby -> getString(R.string.ta_standby)
                    else -> shownName(s)
                },
            ).setContentText(
                if (s.standby && !s.announcing) {
                    s.title.ifBlank { "FM ${Band.format(s.frequency)}" }
                } else {
                    shownLine(s)
                },
            )
            .setLargeIcon(s.shownLogo)
            .setContentIntent(session.controller.sessionActivity)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(R.drawable.ic_skip_previous, R.string.previous, ACTION_PREVIOUS))
            .addAction(
                if (s.playing) {
                    action(R.drawable.ic_pause, R.string.pause, ACTION_PAUSE)
                } else {
                    action(R.drawable.ic_play, R.string.play, ACTION_PLAY)
                },
            ).addAction(action(R.drawable.ic_skip_next, R.string.next, ACTION_NEXT))
            .apply { if (s.standby) addAction(action(R.drawable.ic_pause, R.string.ta_stop, ACTION_STOP_STANDBY)) }
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun startForegroundCompat(s: RadioState) {
        val n = buildNotification(s)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun notify(s: RadioState) = getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(s))

    companion object {
        private const val TAG = "LibreHU-FM"
        private const val POWER_UP_RETRY_MS = 600L
        private const val CHANNEL_ID = "radio"
        private const val NOTIFICATION_ID = 1
        private const val RDS_POLL_MS = 200L
        private const val DUCK_VOLUME = 0.3f
        private const val LOGO_NAME_STABLE_MS = 3000L

        /** An internet station listened to this long counts as heard. */
        private const val HEARD_MS = 20_000L
        private const val FM_PRESTOP_CLEARS = 8

        /** HD Radio is looked for on a frequency kept this long, and given up this long after the FM stopped. */
        private const val HD_SETTLE_MS = 700L
        private const val HD_REST_MS = 5_000L
        private const val SIGNAL_POLL_MS = 1000L
        private const val TA_MAX_MS = 10 * 60_000L
        private const val CLOCK_TOLERANCE_MS = 30_000L
        private const val CLOCK_MAX_OFFSET_MS = 60_000L
        private const val PTY_ALARM = 31
        private const val ALERT_CHANNEL_ID = "alerts"
        private const val ALERT_NOTIFICATION_ID = 2

        const val ACTION_PLAY = "org.librehu.fm.PLAY"
        const val ACTION_PAUSE = "org.librehu.fm.PAUSE"
        const val ACTION_TOGGLE = "org.librehu.fm.TOGGLE"
        const val ACTION_NEXT = "org.librehu.fm.NEXT"
        const val ACTION_PREVIOUS = "org.librehu.fm.PREVIOUS"
        const val ACTION_SEEK_UP = "org.librehu.fm.SEEK_UP"
        const val ACTION_SEEK_DOWN = "org.librehu.fm.SEEK_DOWN"
        const val ACTION_STEP_UP = "org.librehu.fm.STEP_UP"
        const val ACTION_STEP_DOWN = "org.librehu.fm.STEP_DOWN"
        const val ACTION_TUNE = "org.librehu.fm.TUNE"
        const val ACTION_SCAN = "org.librehu.fm.SCAN"
        const val ACTION_STOP_SCAN = "org.librehu.fm.STOP_SCAN"
        const val ACTION_TOGGLE_PRESET = "org.librehu.fm.TOGGLE_PRESET"
        const val ACTION_STOP_STANDBY = "org.librehu.fm.STOP_STANDBY"
        const val ACTION_RETRY_AUDIO = "org.librehu.fm.RETRY_AUDIO"
        const val EXTRA_FREQUENCY = "frequency"

        /** Plays the internet station [EXTRA_STATION] (its id; the last one played without it). */
        const val ACTION_PLAY_WEB = "org.librehu.fm.PLAY_WEB"

        /** Back to FM (the internet stream stops). */
        const val ACTION_PLAY_FM = "org.librehu.fm.PLAY_FM"
        const val ACTION_PLAY_DAB = "org.librehu.fm.PLAY_DAB"
        const val ACTION_DAB_SCAN = "org.librehu.fm.DAB_SCAN"
        const val ACTION_DAB_FAVOURITE = "org.librehu.fm.DAB_FAVOURITE"

        /** Plays the program [EXTRA_PROGRAM] (0 = HD1) of the FM station in HD Radio. */
        const val ACTION_PLAY_HD = "org.librehu.fm.PLAY_HD"
        const val EXTRA_PROGRAM = "program"

        /** Listens to the walkie-talkies on [EXTRA_CHANNEL]: 1..16, 0 for all of them (the one chosen last without it). */
        const val ACTION_PLAY_PMR = "org.librehu.fm.PLAY_PMR"
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_STATION = "station"
        const val EXTRA_STATION_JSON = "station_json"
        const val EXTRA_FROM_FM = "from_fm"

        /** Codec label from a MIME type ("audio/mp4a-latm" -> "AAC"). */
        fun codecLabel(mime: String): String =
            when (mime.lowercase(Locale.ROOT)) {
                "" -> ""
                "audio/mpeg", "audio/mpeg-l2", "audio/mpeg-l1" -> "MP3"
                "audio/mp4a-latm", "audio/aac" -> "AAC"
                "audio/opus" -> "Opus"
                "audio/vorbis" -> "Vorbis"
                "audio/flac" -> "FLAC"
                else -> mime.substringAfter('/').uppercase(Locale.ROOT)
            }

        /** Internet stations added (by hand or from a playlist file): kept, shown at once. Same process as the UI. */
        fun addWebStations(
            context: Context,
            added: List<WebStation>,
        ) {
            if (added.isEmpty()) return
            val store = RadioStore(context)
            val known = store.webStations
            val list = known + added.filter { a -> known.none { it.url == a.url } }
            store.webStations = list
            _state.update { it.copy(webStations = list, web = it.web ?: list.firstOrNull()) }
        }

        fun removeWebStation(
            context: Context,
            id: String,
            keepLogo: Boolean = false,
        ) {
            val store = RadioStore(context)
            val list = store.webStations.filterNot { it.id == id }
            store.webStations = list
            if (!keepLogo) Thread({ WebLogos.forget(context.applicationContext, id) }, "web-logo").start()
            _state.update { it.copy(webStations = list, web = if (it.web?.id == id && !it.webWanted) list.firstOrNull() else it.web) }
        }

        fun playWeb(
            context: Context,
            id: String,
        ) {
            context.startForegroundService(Intent(context, FmService::class.java).setAction(ACTION_PLAY_WEB).putExtra(EXTRA_STATION, id))
        }

        /** Plays the DAB station [key] (null: the last one played). */
        fun playDab(
            context: Context,
            key: String?,
        ) {
            context.startForegroundService(Intent(context, FmService::class.java).setAction(ACTION_PLAY_DAB).putExtra(EXTRA_STATION, key))
        }

        fun playHd(
            context: Context,
            program: Int,
        ) {
            context.startForegroundService(Intent(context, FmService::class.java).setAction(ACTION_PLAY_HD).putExtra(EXTRA_PROGRAM, program))
        }

        fun playPmr(
            context: Context,
            channel: Int,
        ) {
            context.startForegroundService(Intent(context, FmService::class.java).setAction(ACTION_PLAY_PMR).putExtra(EXTRA_CHANNEL, channel))
        }

        /** The list the station was started from (catalogue as it was shown): next / previous go through it. */
        @Volatile
        private var webQueue: List<WebStation> = emptyList()

        /**
         * Plays a station that may not be saved (catalogue, offer of an FM station's stream from [fromFm]); [queue]:
         * the list it was touched in, null to keep the one in use.
         */
        fun playWebStation(
            context: Context,
            st: WebStation,
            fromFm: Int = 0,
            queue: List<WebStation>? = null,
        ) {
            if (queue != null) webQueue = queue
            context.startForegroundService(
                Intent(context, FmService::class.java)
                    .setAction(ACTION_PLAY_WEB)
                    .putExtra(EXTRA_STATION, st.id)
                    .putExtra(EXTRA_STATION_JSON, st.toJson().toString())
                    .putExtra(EXTRA_FROM_FM, fromFm),
            )
        }

        private val _state = MutableStateFlow(RadioState())

        /** Radio state, shared with the activity and the widget (same process). */
        val state: StateFlow<RadioState> = _state.asStateFlow()

        fun send(
            context: Context,
            action: String,
            frequency: Int? = null,
        ) {
            val i = Intent(context, FmService::class.java).setAction(action)
            if (frequency != null) i.putExtra(EXTRA_FREQUENCY, frequency)
            context.startForegroundService(i)
        }

        fun servicePending(
            context: Context,
            action: String,
        ): PendingIntent =
            PendingIntent.getForegroundService(
                context,
                action.hashCode(),
                Intent(context, FmService::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}
