package com.csc.mitv.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Panel brightness. On the Xiaomi TVs Aerial supports the level lives in one of three places:
 *
 * - Settings.Global "picture_backlight", 0–100, applied by the firmware's TV menu service as soon as
 *   it changes. Writing it needs WRITE_SECURE_SETTINGS.
 * - MiTV China firmware without "picture_backlight" (MiTV-ASTP0, Mi TV 4A, recent Redmi): the panel
 *   is driven by the mitv middleware, which keeps the level in Settings.System
 *   "backLightForNormal" (0–100). The setting alone does not move the backlight: the value has to be
 *   pushed to TvService as well, and only once [MitvPanel.usable] has found that the transactions
 *   match this firmware (issues #23, #346).
 * - Mi Boxes and plain Android TV builds: the standard Settings.System screen brightness, 0–255.
 *   Writing it needs the "modify system settings" app-op. Both are granted by adb on install (see README);
 *   without them Control Center opens the TV's own picture settings instead.
 */
object Brightness {
    private const val XIAOMI_BACKLIGHT = "picture_backlight"

    /**
     * Where Xiaomi's own picture panel keeps the level on newer firmware. Redmi G Pro 27U
     * (MiTV-MFFU1, Android 14, OS3) keeps picture_backlight at 100 and follows only this one, 0–100
     * (issue #1752: the owner's panel moved it and backLightForNormal, and mirroring Aerial's write
     * into it moved the backlight). MiTV-MFTR0 has both keys at the same level and follows
     * picture_backlight, which does not copy itself into this one. So where it exists it is read,
     * and both are written, as Xiaomi's panel leaves them.
     */
    private const val XIAOMI_PANEL_BACKLIGHT = "xiaomi_picture_backlight"

    // MiTV-MFTP0 keeps picture_backlight without following it: DeviceProfile.ignoresPictureBacklight.

    private fun usesXiaomiBacklight(context: Context) =
        !DeviceProfile.current(context).ignoresPictureBacklight &&
            Settings.Global.getString(context.contentResolver, XIAOMI_BACKLIGHT) != null

    private fun isXiaomi(context: Context) =
        runCatching { context.packageManager.getPackageInfo("com.xiaomi.mitv.settings", 0) }.isSuccess

    /**
     * Level Aerial last pushed to the MiTV panel. The middleware's getter reports animated values
     * and the firmware refuses third-party writes to its own setting, so Aerial tracks the level it
     * set, seeded once per process from the panel itself when it has none.
     */
    @Volatile private var mitvLevel: Int? = null

    private const val PREFS = "aerial"
    private const val KEY_MITV_LEVEL = "mitv_backlight"

    private fun storedLevel(context: Context): Int? {
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MITV_LEVEL, -1)
        return if (value in 1..100) value else null
    }

    private fun stepPercent(percent: Int, direction: Int): Int =
        (if (direction > 0) (percent / 5 + 1) * 5 else ((percent + 4) / 5 - 1) * 5).coerceIn(1, 100)

    /** Current level as 0..1, or null when Aerial cannot change it on this TV. */
    fun level(context: Context): Float? {
        val r = context.contentResolver
        return when {
            usesXiaomiBacklight(context) -> {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return null
                Settings.Global.getString(r, XIAOMI_PANEL_BACKLIGHT)?.toIntOrNull()?.let { return it.coerceIn(0, 100) / 100f }
                Settings.Global.getInt(r, XIAOMI_BACKLIGHT, 50) / 100f
            }
            // The MiTV middleware is driven over its own binder and Aerial keeps the level in its own
            // preferences, so this path does not need WRITE_SETTINGS.
            MitvPanel.usable(context) -> (mitvLevel ?: MitvPanel.level(context) ?: storedLevel(context) ?: 50) / 100f
            // A Xiaomi TV where neither place works: open the TV's own backlight slider rather than
            // show one that changes nothing (issue #346).
            isXiaomi(context) -> null
            // Before Android 6.0 WRITE_SETTINGS is granted at install.
            DeviceProfile.current(context).ignoresScreenBrightness ||
                Build.VERSION.SDK_INT >= 23 && !Settings.System.canWrite(context) -> null
            else -> Settings.System.getInt(r, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
        }
    }

    /**
     * Steps brightness one notch up or down and returns the new level. Never to 0: Xiaomi turns the
     * backlight off at picture_backlight 0 and the screen goes black, with Control Center still open
     * on it (HyperOS, issue #174); its own slider stops at 1. So the lowest notch is 1, and the steps
     * stay on multiples of 5 above it (1, 5, 10 ...).
     */
    fun adjust(context: Context, direction: Int): Float? {
        val current = level(context) ?: return null
        val percent = Math.round(current * 100)
        val next = stepPercent(percent, direction)
        val r = context.contentResolver
        // The same order as level(): Xiaomi's own key first, so a TV that has both never has its
        // panel probed or moved this way.
        if (!usesXiaomiBacklight(context) && MitvPanel.usable(context)) {
            runCatching {
                // Start the relative step from the level Aerial set last: the middleware's getter is
                // animated, so a panel reading taken mid-step is only the seed of the first step
                // after a restart.
                val from = mitvLevel ?: MitvPanel.level(context) ?: storedLevel(context) ?: percent
                MitvPanel.setBacklight(context, from, next)
                mitvLevel = next
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putInt(KEY_MITV_LEVEL, next).apply()
            }
            // Return what was asked for rather than reading it back: the MiTV middleware animates
            // the panel and its getter reports the transient level, which made the slider jump.
            return next / 100f
        }
        runCatching {
            if (usesXiaomiBacklight(context)) {
                if (Settings.Global.getString(r, XIAOMI_PANEL_BACKLIGHT) != null) Settings.Global.putInt(r, XIAOMI_PANEL_BACKLIGHT, next)
                Settings.Global.putInt(r, XIAOMI_BACKLIGHT, next)
            } else {
                Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS, (next * 255 / 100).coerceAtLeast(1))
            }
        }
        return level(context)
    }
}