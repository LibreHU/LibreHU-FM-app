package org.librehu.fm.web

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.librehu.fm.lruMap

/**
 * The station lists kept in memory, shared by the screens and the service (same process): read from the head unit
 * once, shown at once at every opening, downloaded again in the background when older than a week. Leaving the screen
 * does not stop a download.
 */
object Catalogs {
    data class State(
        val country: String = "",
        val index: CatalogIndex? = null,
        /** The list is being downloaded (reading the kept one does not count: a fraction of a second). */
        val loading: Boolean = false,
        /** The last download failed (no internet, or the server does not answer). */
        val failed: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** The country of the list and the one of the FM stations: two at most. */
    private val memory = lruMap<String, CatalogIndex>(2)
    private var job: Job? = null

    /** The list of [country] from the memory, else from the disk (null: never downloaded). Blocking. */
    fun kept(
        context: Context,
        country: String,
    ): CatalogIndex? =
        memory[country] ?: synchronized(memory) {
            memory[country] ?: CatalogStore(context.applicationContext).read(country)?.also { memory[country] = it }
        }

    /** Shows the list of [country] in [state]; downloads it when missing, older than a week or [refresh]. Main thread. */
    fun open(
        context: Context,
        server: String,
        country: String,
        refresh: Boolean = false,
    ) {
        if (job?.isActive == true && _state.value.country == country) return
        val known = memory[country]
        if (known != null && known.fresh() && !refresh) {
            job?.cancel()
            _state.value = State(country, known)
            return
        }
        val app = context.applicationContext
        job?.cancel()
        _state.value = State(country, known)
        job =
            scope.launch {
                val old = kept(app, country)
                val good = old != null && old.fresh() && !refresh
                show(country) { it.copy(index = old, loading = !good) }
                if (good) return@launch
                val new = CatalogStore(app).download(server, country)
                if (new != null) memory[country] = new
                show(country) { it.copy(index = new ?: old, loading = false, failed = new == null) }
            }
    }

    /** On the main thread, as [open]. Another country may have been asked for in the meantime. */
    private suspend fun show(
        country: String,
        change: (State) -> State,
    ) = withContext(Dispatchers.Main) { _state.update { if (it.country == country) change(it) else it } }

    private fun CatalogIndex.fresh() = System.currentTimeMillis() - savedAt < CatalogStore.MAX_AGE_MS
}
