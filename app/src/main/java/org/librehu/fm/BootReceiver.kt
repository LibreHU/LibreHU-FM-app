package org.librehu.fm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings.Global
import android.util.Log

/**
 * "Resume at start-up" (settings, off by default): plays the source played last when the head unit starts, if the
 * radio was playing when it went off ([RadioStore.wasPlaying]).
 *
 * Once per start of Android: LibreHU-service sends BOOT_COMPLETED again to the LibreHU apps after a standby
 * (QuickBootGuard), and resumes the media by itself then, only if it was playing.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || !SUPPORTED) return
        val prefs = context.getSharedPreferences("boot", Context.MODE_PRIVATE)
        val boot = Global.getInt(context.contentResolver, Global.BOOT_COUNT, 0)
        if (prefs.getInt(KEY_BOOT, -1) == boot) return
        // Noted with the option off too: turned on later, it must not play at the next wake up.
        prefs.edit().putInt(KEY_BOOT, boot).apply()
        if (!RadioSettings.get(context).value.playAtBoot || !RadioStore(context).wasPlaying) return
        try {
            FmService.send(context, FmService.ACTION_PLAY_BOOT)
        } catch (e: IllegalStateException) {
            Log.w("LibreHU-FM", "resume at start-up refused: ${e.message}")
        }
    }

    companion object {
        private const val KEY_BOOT = "boot_count"

        /** Android 15 refuses a media playback foreground service started from BOOT_COMPLETED: option hidden there. */
        val SUPPORTED = Build.VERSION.SDK_INT < 35
    }
}
