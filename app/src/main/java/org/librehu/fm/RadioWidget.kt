package org.librehu.fm

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import org.librehu.fm.pmr.pmrChannelName
import org.librehu.fm.pmr.pmrLine
import org.librehu.fm.pmr.pmrShown
import org.librehu.fm.ui.ThemeFollower
import org.librehu.fm.ui.appScheme

/** Home screen / launcher widget: station, RDS text and previous / play / next. */
class RadioWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val s = FmService.state.value.let { if (it.presets.isEmpty() && !it.playing) withStore(context, it) else it }
        for (id in appWidgetIds) manager.updateAppWidget(id, views(context, s, heightOf(manager, id)))
    }

    /** Resized: what no longer fits is hidden, the keys stay whole. */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) = onUpdate(context, manager, intArrayOf(appWidgetId))

    companion object {
        /** Redraws the widgets with the last known state (theme change while the radio is off). */
        fun refresh(context: Context) {
            val s = FmService.state.value
            updateAll(context, if (!s.playing) withStore(context, s) else s)
        }

        fun updateAll(
            context: Context,
            s: RadioState,
        ) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, RadioWidget::class.java))
            for (id in ids) manager.updateAppWidget(id, views(context, s, heightOf(manager, id)))
        }

        /** Height (dp) the home screen gives to the widget in landscape, 0 when it does not say. */
        private fun heightOf(
            manager: AppWidgetManager,
            id: Int,
        ): Int = manager.getAppWidgetOptions(id)?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) ?: 0

        /** Height (dp) of the widget's content without its margins, with or without the second line of text. */
        private fun contentHeight(
            context: Context,
            line: Boolean,
        ): Float {
            val font = context.resources.configuration.fontScale
            return maxOf(44f, 28f * LINE * font) + KEYS + (if (line) 4f + 20f * LINE * font else 0f)
        }

        /** The keys' row, a line of text (times its size), and the margins: usual, then for a low widget. */
        private const val KEYS = 76f
        private const val LINE = 1.35f
        private const val MARGIN = 16f
        private const val LOW_MARGIN = 6f

        /** Before the service ever ran, show the last frequency saved. */
        private fun withStore(
            context: Context,
            s: RadioState,
        ): RadioState {
            val store = RadioStore(context)
            return s.copy(frequency = store.frequency, presets = store.presets)
        }

        private fun views(
            context: Context,
            s: RadioState,
            height: Int,
        ): RemoteViews {
            // The same colours as the app's screens: light / dark and accent of LibreHU Launcher.
            val (dark, launcherAccent) = ThemeFollower.current(context)
            val colors = appScheme(context, dark, launcherAccent)
            val text = colors.onSurface.toArgb()
            val accent = colors.primary.toArgb()
            return RemoteViews(context.packageName, R.layout.widget_radio).apply {
                // A low widget: first without its second line, then with small margins. The keys are never squeezed.
                val line = height <= 0 || height >= contentHeight(context, true) + 2 * MARGIN
                val low = !line && height < contentHeight(context, false) + 2 * MARGIN
                setViewVisibility(R.id.widget_text, if (line) View.VISIBLE else View.GONE)
                val density = context.resources.displayMetrics.density
                val side = (MARGIN * density).toInt()
                val edge = ((if (low) LOW_MARGIN else MARGIN) * density).toInt()
                setViewPadding(R.id.widget_content, side, edge, side, edge)
                // Backgrounds are pictures under the content: RemoteViews can only tint a background from Android 12.
                setInt(R.id.widget_background, "setColorFilter", colors.surfaceContainer.toArgb())
                setInt(R.id.widget_previous_disc, "setColorFilter", colors.secondaryContainer.toArgb())
                setInt(R.id.widget_next_disc, "setColorFilter", colors.secondaryContainer.toArgb())
                setTextColor(R.id.widget_title, text)
                setTextColor(R.id.widget_frequency, text)
                setTextColor(R.id.widget_text, colors.onSurfaceVariant.toArgb())
                setInt(R.id.widget_previous, "setColorFilter", colors.onSecondaryContainer.toArgb())
                setInt(R.id.widget_next, "setColorFilter", colors.onSecondaryContainer.toArgb())
                setInt(R.id.widget_toggle_disc, "setColorFilter", accent)
                setInt(R.id.widget_toggle, "setColorFilter", colors.onPrimary.toArgb())
                // Internet or DAB station: no frequency, the source is named instead.
                setTextViewText(
                    R.id.widget_frequency,
                    when (s.source) {
                        Source.WEB -> context.getString(R.string.source_web)
                        Source.DAB -> context.getString(R.string.source_dab)
                        Source.PMR -> "PMR"
                        Source.HD, Source.FM -> Band.format(s.frequency)
                    },
                )
                setTextViewText(R.id.widget_title, s.shownTitle.ifBlank { if (s.source == Source.PMR) pmrChannelName(context, s.pmrShown) else context.getString(R.string.app_name) })
                setTextViewText(
                    R.id.widget_text,
                    when {
                        s.shownNowPlaying.isNotBlank() -> s.shownNowPlaying
                        s.source == Source.WEB && s.webWanted -> context.getString(R.string.web_radio)
                        s.source == Source.DAB && s.dabWanted -> org.librehu.fm.dab.dabLine(context, s)
                        s.source == Source.HD && s.hdWanted -> org.librehu.fm.hd.hdLine(context, s)
                        s.source == Source.PMR && s.pmrWanted -> pmrLine(context, s)
                        s.poweredOn -> "FM ${Band.format(s.frequency)} MHz"
                        else -> context.getString(R.string.off)
                    },
                )
                if (s.shownLogo != null) {
                    setImageViewBitmap(R.id.widget_logo, s.shownLogo)
                    setInt(R.id.widget_logo, "setColorFilter", 0)
                } else {
                    setImageViewResource(R.id.widget_logo, R.drawable.ic_radio)
                    setInt(R.id.widget_logo, "setColorFilter", accent)
                }
                setImageViewResource(R.id.widget_toggle, if (s.playing) R.drawable.ic_pause else R.drawable.ic_play)
                setOnClickPendingIntent(R.id.widget_previous, FmService.servicePending(context, FmService.ACTION_PREVIOUS))
                setOnClickPendingIntent(R.id.widget_toggle, FmService.servicePending(context, FmService.ACTION_TOGGLE))
                setOnClickPendingIntent(R.id.widget_next, FmService.servicePending(context, FmService.ACTION_NEXT))
                setOnClickPendingIntent(
                    R.id.widget_root,
                    PendingIntent.getActivity(
                        context,
                        0,
                        Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }
        }
    }
}
