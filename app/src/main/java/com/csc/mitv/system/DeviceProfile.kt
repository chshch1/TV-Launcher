package com.csc.mitv.system

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import android.app.ActivityManager

/**
 * Per-model corrections the framework cannot tell us, as data: `assets/devices.json` holds the
 * ones found on reporters' TVs (each entry says where), and a TV can carry its own over ADB
 * (`ConfigReceiver --es device_profile '<json>'`, what site/adapt.md has an agent do). The TV's
 * own one replaces the built-in entry whole, so what was tried on the TV is exactly what goes
 * into `devices.json` once it is sent in.
 *
 * Inputs are keyed by the hardware id at the end of their TvInputInfo id (`.../HW5` is 5).
 */
class DeviceProfile(
    val hiddenHardware: Set<Int> = emptySet(),
    val labels: Map<Int, String> = emptyMap(),
    /** Xiaomi tvplayer source ids for inputs that have no rule or another one, by hardware id. */
    val xiaomiSourceIds: Map<Int, Int> = emptyMap(),
    /** Like [xiaomiSourceIds], but only where the firmware has no hdmiN_order of its own. */
    val xiaomiFallbackSourceIds: Map<Int, Int> = emptyMap(),
    /**
     * The TV keeps `global picture_backlight` but does not follow it (MiTV-MFTP0, two owners write
     * its panel, issues #284 and #335): Control Center leaves brightness to the TV's own slider.
     * Nothing on the TV tells this apart, hence a profile entry.
     */
    val ignoresPictureBacklight: Boolean = false,
    /**
     * The TV takes `screen_brightness` and moves `mActualBacklight`, yet the panel stays as it was:
     * its picture middleware owns the backlight (Coocaa 5S09_A3, MStar, Android 6, issue #895,
     * checked by the owner in front of the TV). Control Center opens the TV's picture settings
     * instead of a slider that changes nothing. Nothing on the TV tells this apart.
     */
    val ignoresScreenBrightness: Boolean = false,
) {
    val isEmpty get() = hiddenHardware.isEmpty() && labels.isEmpty() && xiaomiSourceIds.isEmpty() &&
        xiaomiFallbackSourceIds.isEmpty() && !ignoresPictureBacklight && !ignoresScreenBrightness

    /** The same fields `devices.json` uses, without the matching ones (models, buildMajorBelow, buildAtLeast). */
    fun toJson(): JSONObject = JSONObject().apply {
        if (hiddenHardware.isNotEmpty()) put("hidden", JSONArray(hiddenHardware.sorted()))
        if (labels.isNotEmpty()) put("labels", JSONObject(labels.toSortedMap().mapKeys { it.key.toString() }))
        if (xiaomiSourceIds.isNotEmpty()) put("xiaomiSources", JSONObject(xiaomiSourceIds.toSortedMap().mapKeys { it.key.toString() }))
        if (xiaomiFallbackSourceIds.isNotEmpty()) put("xiaomiFallbackSources", JSONObject(xiaomiFallbackSourceIds.toSortedMap().mapKeys { it.key.toString() }))
        if (ignoresPictureBacklight) put("ignoresPictureBacklight", true)
        if (ignoresScreenBrightness) put("ignoresScreenBrightness", true)
    }

    /** Where the profile in use came from, for the diagnostics. */
    enum class Origin { BuiltIn, ThisTv, None }

    companion object {
        private const val PREFS = "system"
        private const val KEY = "device_profile"

        @Volatile private var cached: Pair<DeviceProfile, Origin>? = null

        fun current(context: Context): DeviceProfile = load(context).first

        fun origin(context: Context): Origin = load(context).second

        private fun load(context: Context): Pair<DeviceProfile, Origin> = cached ?: run {
            val own = ownJson(context)?.let { runCatching { parse(JSONObject(it)) }.getOrNull() }
            val result = when {
                own != null -> own to Origin.ThisTv
                else -> builtIn(context)?.let { it to Origin.BuiltIn } ?: (DeviceProfile() to Origin.None)
            }
            cached = result
            result
        }

        /** This model's entry in devices.json, ignoring the TV's own profile. */
        fun builtIn(context: Context): DeviceProfile? = runCatching {
            val json = context.assets.open("devices.json").bufferedReader().use { it.readText() }
            match(json, Build.MODEL, buildMajor(), buildMinor())
        }.getOrNull()

        /** The TV's own profile as stored, or null when it uses the built-in one. */
        fun ownJson(context: Context): String? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)

        /**
         * Stores the TV's own profile ([json] null or blank goes back to the built-in one). Returns
         * false, storing nothing, when [json] is not a profile.
         */
        fun setOwn(context: Context, json: String?): Boolean {
            val text = json?.trim()?.takeIf { it.isNotEmpty() }
            val normalized = if (text == null) null else runCatching { parse(JSONObject(text)).toJson().toString() }.getOrNull() ?: return false
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
                if (normalized == null) remove(KEY) else putString(KEY, normalized)
            }.commit()
            cached = null
            return true
        }

        /** The first entry of [json] (devices.json) for [model] whose firmware condition holds. */
        fun match(json: String, model: String, buildMajor: Int, buildMinor: Int = 0): DeviceProfile? {
            val entries = JSONObject(json).getJSONArray("profiles")
            for (i in 0 until entries.length()) {
                val entry = entries.getJSONObject(i)
                val models = entry.getJSONArray("models")
                if ((0 until models.length()).none { models.getString(it) == model }) continue
                if (entry.has("buildMajorBelow") && buildMajor >= entry.getInt("buildMajorBelow")) continue
                // "22.11": Mi TV 4 numbers its HDMI ports differently from firmware 22.11 on (#584).
                if (entry.has("buildAtLeast")) {
                    val (major, minor) = entry.getString("buildAtLeast").split('.').map { it.toInt() } + listOf(0)
                    if (buildMajor < major || buildMajor == major && buildMinor < minor) continue
                }
                return parse(entry)
            }
            return null
        }

        fun parse(o: JSONObject): DeviceProfile {
            fun ints(key: String): Map<Int, Int> = o.optJSONObject(key)?.let { m ->
                m.keys().asSequence().associate { it.trim().toInt() to m.getInt(it) }
            } ?: emptyMap()
            return DeviceProfile(
                hiddenHardware = o.optJSONArray("hidden")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() } ?: emptySet(),
                labels = o.optJSONObject("labels")?.let { m ->
                    m.keys().asSequence().associate { it.trim().toInt() to m.getString(it).take(24) }
                } ?: emptyMap(),
                xiaomiSourceIds = ints("xiaomiSources"),
                xiaomiFallbackSourceIds = ints("xiaomiFallbackSources"),
                ignoresPictureBacklight = o.optBoolean("ignoresPictureBacklight", false),
                ignoresScreenBrightness = o.optBoolean("ignoresScreenBrightness", false),
            )
        }

        /** The first number of a build id such as Xiaomi's 22.4.15.3234, or 0. */
        private fun buildMajor(): Int = Build.DISPLAY.substringBefore('.').toIntOrNull() ?: 0

        /** The second number of such a build id (4 in 22.4.15.3234), or 0. */
        private fun buildMinor(): Int = Build.DISPLAY.split('.').getOrNull(1)?.toIntOrNull() ?: 0
    }
}

/**
 * Whether this TV is one of the slow ones, for the Effects setting's Auto (AerialSettings.lite).
 * Read from what the system says about itself, not from a list of models:
 * - the firmware's own low-RAM flag (`ro.config.low_ram`): Xiaomi MiTV-MFTP0, Konka U86V9, Coocaa
 *   C10 and OPPO K9 set it; the system already trims itself there;
 * - under 1.8 GB of memory: the 1.5-1.7 GB Xiaomi MiTV4 / ASTP0 boards and old boxes;
 * - Android 6 and older: these are all several years old (Xiaomi MiTV4, Letv, Konka, Whaley);
 * - two cores or fewer.
 * TVs with 2-4 GB on Android 9-14 (Xiaomi MFTR0, TCL MT5879, Hisense) are not counted.
 */
object DeviceClass {
    @Volatile private var known: Boolean? = null

    fun lowEnd(context: Context): Boolean = known ?: run {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        val mb = info.totalMem / (1 shl 20)
        (am.isLowRamDevice || mb < 1800 || Build.VERSION.SDK_INT < 24 || Runtime.getRuntime().availableProcessors() <= 2)
            .also { known = it }
    }

    /** One line for diagnostics: what the check saw. */
    fun describe(context: Context): String {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        return "low-end=${lowEnd(context)} (low-RAM flag ${am.isLowRamDevice}, ${info.totalMem / (1 shl 20)} MB, " +
            "${Runtime.getRuntime().availableProcessors()} cores, memory class ${am.memoryClass} MB)"
    }
}
