package app.orchard.tv.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import app.orchard.tv.BuildConfig
import app.orchard.tv.R
import app.orchard.tv.guard.HomeGuardService

/**
 * What the system tells Aerial: network, volume, whether Aerial is Home, the settings pages and the
 * TV's inputs.
 *
 * Aerial now supports Xiaomi TVs only (MiTV / Redmi, Mi Box), so the vendor integrations here are
 * Xiaomi's: the MiTV settings component and its backlight popup, the tvplayer's [EXTSRC_PLAY]
 * source ids and its droidlogic ports, and the 高清播放器 for USB drives. Everything else is the
 * framework's own path (TvInputManager, ACTION_SETTINGS, Settings.System), which is what the boxes
 * that run plain Android TV use.
 */

enum class NetKind { Wifi, Ethernet, Offline }

/** The network apps use by default. ConnectivityManager.activeNetwork only exists from Android 6.0. */
fun ConnectivityManager.currentNetwork(): Network? {
    if (Build.VERSION.SDK_INT >= 23) return activeNetwork
    @Suppress("DEPRECATION")
    val type = activeNetworkInfo?.takeIf { it.isConnected }?.type ?: return null
    @Suppress("DEPRECATION")
    return allNetworks.firstOrNull { getNetworkInfo(it)?.type == type }
}

/** [vpn]: a VPN is up, shown beside the network as iOS does. */
data class NetworkStatus(val kind: NetKind = NetKind.Offline, val name: String? = null, val level: Float = 1f, val vpn: Boolean = false)

/** [external]: the steps go to a sound system over HDMI-CEC and [level] says nothing. */
data class VolumeStatus(val level: Int = 0, val max: Int = 100, val muted: Boolean = false, val external: Boolean = false) {
    val fraction: Float get() = if (max == 0) 0f else level / max.toFloat()
}

enum class SourceKind { Hdmi, DisplayPort, Tuner, Av, Usb, Other }

data class TvSource(
    val id: String,
    val label: String,
    val kind: SourceKind,
    val connected: Boolean,
    /** What HDMI-CEC says is plugged in, e.g. "Apple TV". */
    val deviceName: String?,
    val intent: Intent,
    /** The hardware id a framework input ends in (`.../HW5`), which DeviceProfile keys on. */
    val hardware: Int? = null,
    /** The framework's own label, before DeviceProfile renames it. */
    val firmwareLabel: String? = null,
    /** Hidden by DeviceProfile; only in [SystemProbe.inputsToCheck]. */
    val hidden: Boolean = false,
) {
    /** The Xiaomi tvplayer source id this input opens, or null when it does not go through it. */
    val xiaomiInput: Int? get() = intent.takeIf { it.component?.packageName == SystemProbe.XIAOMI_PLAYER && it.hasExtra("input") }?.getIntExtra("input", 0)
}

enum class HomeStatus { Default, Guarded, NotDefault }

object SystemProbe {

    fun network(context: Context): NetworkStatus {
        val cm = context.getSystemService<ConnectivityManager>() ?: return NetworkStatus()
        var caps = cm.getNetworkCapabilities(cm.currentNetwork() ?: return NetworkStatus()) ?: return NetworkStatus()
        // Also one that leaves Aerial out (a proxy app's per-app list), which is not the default here.
        @Suppress("DEPRECATION")
        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || runCatching {
            cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true && cm.getNetworkInfo(it)?.isConnected == true }
        }.getOrDefault(false)
        // Under a VPN the default network is the VPN's, which carries no Wi-Fi or Ethernet transport
        // on Android 8, and would be shown as Ethernet over Wi-Fi.
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) {
            @Suppress("DEPRECATION")
            val physicalNetworks = runCatching { cm.allNetworks }.getOrDefault(emptyArray()).mapNotNull { network ->
                runCatching {
                    cm.getNetworkCapabilities(network)?.takeIf {
                        !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                            (it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) || it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) &&
                            cm.getNetworkInfo(network)?.isConnected == true
                    }
                }.getOrNull()
            }
            // Match the display priority below, independent of enumeration order. This does not
            // identify the VPN's actual uplink when both physical transports are connected.
            caps = physicalNetworks.firstOrNull { it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) }
                ?: physicalNetworks.firstOrNull() ?: caps
        }
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkStatus(NetKind.Ethernet, vpn = vpn)
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                val wm = context.applicationContext.getSystemService<WifiManager>()
                @Suppress("DEPRECATION")
                val info = wm?.connectionInfo
                val ssid = info?.ssid?.trim('"')?.takeUnless { it.isBlank() || it == WifiManager.UNKNOWN_SSID.trim('<', '>') || it == "<unknown ssid>" }
                val level = if (info == null) 1f else if (Build.VERSION.SDK_INT >= 30) {
                    wm.calculateSignalLevel(info.rssi) / wm.maxSignalLevel.coerceAtLeast(1).toFloat()
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.calculateSignalLevel(info.rssi, 4) / 3f
                }
                NetworkStatus(NetKind.Wifi, ssid, level, vpn)
            }
            else -> NetworkStatus(NetKind.Ethernet, vpn = vpn)
        }
    }

    fun volume(context: Context): VolumeStatus {
        val am = context.getSystemService<AudioManager>() ?: return VolumeStatus()
        return VolumeStatus(
            level = am.getStreamVolume(AudioManager.STREAM_MUSIC),
            max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
            muted = if (Build.VERSION.SDK_INT >= 23) am.isStreamMute(AudioManager.STREAM_MUSIC) else legacyMuted,
            external = externalVolume,
        )
    }

    /** Steps in a row that left the level where it was; see [stuckStep]. */
    private var stuckSteps = 0
    @Volatile private var externalVolume = false

    /**
     * Whether a step from [before] to [after] went somewhere else: the level stayed though it was
     * not at the end it moved towards and not muted. A TV with an eARC soundbar under System Audio
     * Control turns each step into a CEC volume key and keeps STREAM_MUSIC where it was, so the row
     * would show a level that does not move.
     */
    internal fun stuckStep(before: Int, after: Int, max: Int, muted: Boolean, direction: Int): Boolean =
        before == after && !muted && (if (direction > 0) before < max else before > 0)

    /** Android 5.x has no way to read the mute state, so remember what Aerial last set. */
    private var legacyMuted = false

    /**
     * Control Center's slider asks for no volume UI: it is its own. [fromKey]: the guard repeating a
     * held volume key. [showUi]: a step for a key the firmware did nothing with, which would have
     * shown Android's bar.
     */
    private fun volumeFlags(context: Context, fromKey: Boolean, showUi: Boolean = false) =
        if (showUi) AudioManager.FLAG_SHOW_UI else 0

    /**
     * Firmware that throws on adjustStreamVolume (battery-stats note needs a system permission on
     * some boards; some reject ADJUST_RAISE / ADJUST_LOWER outright) is handled by setting the level
     * instead, so a volume step never ends Aerial.
     */
    fun adjustVolume(context: Context, direction: Int, fromKey: Boolean = false, showUi: Boolean = false) {
        val am = context.getSystemService<AudioManager>() ?: return
        val flags = volumeFlags(context, fromKey, showUi)
        val before = runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        stepVolume(am, direction, flags)
        if (before != null) runCatching {
            val after = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val muted = Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC)
            // Two in a row, so one step the firmware held back for its own reasons does not count.
            stuckSteps = if (stuckStep(before, after, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), muted, direction)) stuckSteps + 1 else 0
            val external = stuckSteps >= 2 || (externalVolume && before == after)
            if (external != externalVolume) DiagLog.i("volume: steps ${if (external) "go to a sound system; the level stays at $after" else "move the level again"}")
            externalVolume = external
        }
    }

    private fun stepVolume(am: AudioManager, direction: Int, flags: Int) {
        try {
            am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (direction > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                flags,
            )
        } catch (e: RuntimeException) {
            if (e !is SecurityException && e !is IllegalArgumentException) throw e
            runCatching {
                val level = am.getStreamVolume(AudioManager.STREAM_MUSIC) + if (direction > 0) 1 else -1
                am.setStreamVolume(AudioManager.STREAM_MUSIC, level.coerceIn(0, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), flags)
            }
        }
    }

    fun toggleMute(context: Context) {
        val am = context.getSystemService<AudioManager>() ?: return
        if (Build.VERSION.SDK_INT >= 23) {
            runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, volumeFlags(context, fromKey = false)) }
        } else {
            // Not left to throw: an exception here would end Aerial on OK at the volume row.
            val want = !legacyMuted
            runCatching {
                @Suppress("DEPRECATION")
                am.setStreamMute(AudioManager.STREAM_MUSIC, want)
                legacyMuted = want
            }.onFailure { DiagLog.i("mute: setStreamMute($want) threw ${it.javaClass.simpleName}: ${it.message}") }
        }
    }

    // ---- Home ----

    fun homeStatus(context: Context): HomeStatus {
        val resolved = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName
        return when {
            resolved == context.packageName -> HomeStatus.Default
            HomeGuardService.isRunning -> HomeStatus.Guarded
            else -> HomeStatus.NotDefault
        }
    }

    // ---- Settings entries ----

    /** Whether [pkg] is the TV's settings app (behind the parental PIN when one is set). */
    fun isSettingsApp(context: Context, pkg: String): Boolean =
        pkg in SETTINGS_PACKAGES ||
            context.packageManager.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)?.activityInfo?.packageName == pkg

    private val SETTINGS_PACKAGES = setOf("com.android.settings", "com.android.tv.settings", "com.xiaomi.mitv.settings")

    /**
     * Xiaomi's settings menu as the popup its settings app shows on a broadcast, for where its
     * activity closes at once. On Android 6 (Mi TV 4 MiTV4-ANSM0, issue #834; Mi Box 3S) entry.
     * MainActivity only hosts that popup over PatchWall and finishes with any other Home in front,
     * no crash; the broadcast showed it over Aerial with the remote working. MiTV-MFTR0 (Android
     * 14) has the receiver too, but its activity opens.
     */
    private val XIAOMI_SETTINGS_POPUP = Intent("com.xiaomi.intent.action.show.globalsetting").setPackage("com.xiaomi.mitv.settings")

    /** What to open when the settings page just opened closes at once (LaunchFallback). */
    fun settingsFallbacks(context: Context): List<Intent> =
        listOfNotNull(
            XIAOMI_SETTINGS_POPUP.takeIf { i ->
                runCatching { context.packageManager.queryBroadcastReceivers(i, 0).any { it.activityInfo.exported } }.getOrDefault(false)
            }?.let(::Intent),
        )

    fun settingsIntent(context: Context): Intent = settingsActivityIntent(context)

    /**
     * The TV's settings. Xiaomi's own activity first: on Android 6 firmware ACTION_SETTINGS lands on
     * the AOSP page, which has none of the TV's own settings. Redmi Projector Lite (Projector_10,
     * CVTE/ASU Android 9) answers no activity for ACTION_SETTINGS, but its vendor main activity is
     * launchable; AOSP's page is the last try.
     */
    private fun settingsActivityIntent(context: Context): Intent =
        firstResolvable(
            context,
            Intent("com.xiaomi.mitv.settings.SETTINGS").setComponent(ComponentName("com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.entry.MainActivity")),
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName(
                "com.android.settings", "com.asu.settings.TvMainActivity")),
            Intent(Settings.ACTION_SETTINGS),
        )

    /**
     * Where a viewer who installed only the APK (from a USB stick, issue #213) can make Aerial Home
     * without a computer, or null where the TV has no such page: Accessibility for Home Guard (Xiaomi
     * MiTV-MFTR0 has it), the Home picker (only the standard build is a Home; Xiaomi's firmware
     * ignores the choice), and notification access, which brings Aerial back after a standby kill.
     */
    fun guardSettingsIntent(context: Context): Intent? = resolvable(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    fun homeSettingsIntent(context: Context): Intent? =
        if (BuildConfig.FLAVOR == "standard") resolvable(context, Intent(Settings.ACTION_HOME_SETTINGS)) else null

    fun revivalSettingsIntent(context: Context): Intent? =
        resolvable(context, Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))

    private fun resolvable(context: Context, intent: Intent): Intent? =
        intent.takeIf { startable(context, it) }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Whether [intent] resolves to an activity Aerial may start: exported, and any permission it
     * asks for held.
     */
    private fun startable(context: Context, intent: Intent): Boolean {
        val info = context.packageManager.resolveActivity(intent, 0)?.activityInfo ?: return false
        if (info.packageName == context.packageName) return true
        if (!info.exported) return false
        val permission = info.permission ?: return true
        return context.checkCallingOrSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * The network page and, after it, the ones to try if it closes at once. Xiaomi MiTV-ANSP0
     * (Android 9) starts MitvWifiActivity and its MitvActivityManagerService destroys it 0.2 s later,
     * while TV Settings' own network page opens fine (issue #331; MiTV-MFTP0 "flashes", #335). On a
     * wired connection Xiaomi's Ethernet page comes first: the Wi-Fi page with Wi-Fi off is what a
     * MiTV-MFTP0 (Android 9) viewer saw "crash" (issue #369); MiTV-MFTR0 has the page too.
     */
    fun networkSettingsIntents(context: Context, ethernet: Boolean = false): List<Intent> =
        networkSettingsActivityIntents(context, ethernet)

    private fun networkSettingsActivityIntents(context: Context, ethernet: Boolean = false): List<Intent> {
        val wired = listOfNotNull(
            Intent("com.xiaomi.mitv.settings.ETHERNET_SETTINGS").setPackage("com.xiaomi.mitv.settings").takeIf { ethernet },
        )
        return allResolvable(
            context,
            *wired.toTypedArray(),
            Intent("com.xiaomi.mitv.settings.WIFI_SETTINGS").setComponent(ComponentName("com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.wifi.MitvWifiActivity")),
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.android.tv.settings", "com.android.tv.settings.connectivity.NetworkActivity")),
            Intent(Settings.ACTION_WIFI_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
    }

    fun startSettingsIntent(context: Context, intent: Intent) {
        if (intent.action == XIAOMI_SETTINGS_POPUP.action && intent.`package` == XIAOMI_SETTINGS_POPUP.`package`) {
            context.sendBroadcast(intent)
            return
        }
        context.startActivity(settingsLaunchIntent(context, intent))
    }

    /**
     * Opens the TV's own picture settings where brightness lives, for Xiaomi TVs whose backlight
     * Aerial cannot set itself, and where Android's display page is what the firmware offers.
     * Xiaomi's settings app shows its backlight slider on a broadcast: older Xiaomi TVs have no
     * picture_backlight setting and no display settings screen to open (MiTV-ASTP0, Android 9,
     * found in PR #85; MiTV-MFTP0, Mi TV 4A, #23, #130, #185), and MiTV-MFTR0 has the receiver too.
     */
    fun openPictureSettings(context: Context): Boolean {
        val backlight = Intent("com.xiaomi.mitv.settings.BACKLIGHT_POPUP")
            .setComponent(ComponentName("com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.SettingsBroadcastReceiver"))
        if (context.packageManager.queryBroadcastReceivers(backlight, 0).any { it.activityInfo.exported }) {
            val shown = runCatching { context.sendBroadcast(backlight) }.isSuccess
            if (shown) return true
        }
        return runCatching {
            context.startActivity(
                firstResolvable(
                    context,
                    Intent(Settings.ACTION_DISPLAY_SETTINGS),
                    settingsActivityIntent(context),
                ),
            )
        }.isSuccess
    }

    private fun firstResolvable(context: Context, vararg intents: Intent): Intent {
        // Not Intent.resolveActivity: it returns an explicit component unchecked, so Xiaomi's
        // component was picked on a TV without it.
        return (intents.firstOrNull { startable(context, it) } ?: intents.last())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .let { settingsLaunchIntent(context, it) }
    }

    /** Every one of [intents] that resolves, each to a different activity; the last one if none does. */
    private fun allResolvable(context: Context, vararg intents: Intent): List<Intent> {
        val pm = context.packageManager
        val seen = HashSet<String>()
        return intents
            .filter { intent ->
                val info = pm.resolveActivity(intent, 0)?.activityInfo ?: return@filter false
                if (!startable(context, intent)) return@filter false
                seen.add("${info.packageName}/${info.name}")
            }
            .ifEmpty { listOf(intents.last()) }
            .map { settingsLaunchIntent(context, Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---- Inputs ----

    const val XIAOMI_PLAYER = "com.xiaomi.mitv.tvplayer"
    private const val DROIDLOGIC_PLAYER = "com.droidlogic.tvsource"

    /** CEC logical-device placeholders some input services report instead of the device's name. */
    private val GENERIC_CEC_NAME = Regex("^(Playback|Recorder|Tuner|Audio ?System|Audio|TV|Reserved)[ _]?\\d*$", RegexOption.IGNORE_CASE)

    /** The framework's inputs, plus the MiTV player's where the firmware lists no HDMI input. */
    fun sources(context: Context): List<TvSource> = frameworkSources(context)
        .let { listed -> (listed + xiaomiSources(context, listed)).sortedWith(compareBy({ it.kind.ordinal }, { it.label })) }
        .let { it + listOfNotNull(usbSource(context)) }

    /**
     * The TV's own player for USB drives, offered as one more input: owners switch the TV on to
     * watch what is on a drive, and look for it with the HDMI ports. Xiaomi's 高清播放器 lists the
     * drives plugged in on its first page (verified on MiTV-MFTR0).
     */
    private fun usbSource(context: Context): TvSource? {
        val player = USB_PLAYERS.firstOrNull { runCatching { context.packageManager.getActivityInfo(it, 0) }.isSuccess } ?: return null
        return TvSource(
            id = USB_SOURCE_ID,
            label = "USB",
            kind = SourceKind.Usb,
            // Whether a drive is in is not followed: the list is read once with the apps.
            connected = false,
            deviceName = null,
            intent = Intent(Intent.ACTION_MAIN).setComponent(player)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
        )
    }

    const val USB_SOURCE_ID = "usb"

    private val USB_PLAYERS = listOf(
        ComponentName("com.xiaomi.mitv.mediaexplorer", "com.xiaomi.mitv.mediaexplorer.NewScraperMainEntryActivity"),
    )

    /**
     * Every framework input with a hardware id, hidden ones too: what DeviceProfile can correct
     * (ConfigReceiver list_sources and open_source, for agents adapting a TV).
     */
    fun inputsToCheck(context: Context): List<TvSource> =
        frameworkSources(context, withHidden = true).filter { it.hardware != null }

    private fun frameworkSources(context: Context, withHidden: Boolean = false): List<TvSource> {
        val tim = context.getSystemService<TvInputManager>() ?: return emptyList()
        val infos = runCatching { tim.tvInputList }.getOrNull() ?: return emptyList()
        val xiaomi = isInstalled(context, XIAOMI_PLAYER)
        val profile = DeviceProfile.current(context)

        return infos
            .filter { it.parentId == null && (it.isPassthroughInput || it.type == TvInputInfo.TYPE_TUNER && fromSystem(it)) }
            .filter { Build.VERSION.SDK_INT < 24 || runCatching { !it.isHidden(context) }.getOrDefault(true) }
            .filter { info -> withHidden || hw(info.id).let { it == null || it !in profile.hiddenHardware } }
            .mapNotNull { info ->
                val kind = when (info.type) {
                    TvInputInfo.TYPE_HDMI -> SourceKind.Hdmi
                    TvInputInfo.TYPE_DISPLAY_PORT -> SourceKind.DisplayPort
                    TvInputInfo.TYPE_TUNER -> SourceKind.Tuner
                    TvInputInfo.TYPE_COMPOSITE, TvInputInfo.TYPE_SVIDEO, TvInputInfo.TYPE_COMPONENT -> SourceKind.Av
                    else -> SourceKind.Other
                }
                val label = runCatching { info.loadLabel(context).toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val state = runCatching { tim.getInputState(info.id) }.getOrDefault(TvInputManager.INPUT_STATE_DISCONNECTED)
                // CEC devices register as child inputs of the port they are plugged into. Opening
                // the device's input rather than the port's has the TV select the device over CEC,
                // which wakes it from standby as picking it in the TV's own list does; the port's
                // only switches the picture.
                val cec = infos.firstOrNull { it.parentId == info.id }
                val generic = toTheTvApp(context, genericRoute(cec ?: info, kind))
                // Mi TV 4's droidlogic ports, numbered by the firmware itself (see droidlogicSource).
                val firmwareSource = if (xiaomi && kind == SourceKind.Hdmi) droidlogicSource(info.id, label, ::xiaomiHdmiOrder) else null
                val intent = (if (xiaomi) xiaomiRoute(info, kind, label, profile, firmwareSource)?.takeIf { resolves(context, it) } else null)
                    ?: generic.takeIf { resolves(context, it) }
                    ?: droidLogicRoute(context, info)
                    ?: generic
                val device = cec
                    ?.let { runCatching { it.loadLabel(context).toString() }.getOrNull() }
                    ?.takeIf { it.isNotBlank() && !GENERIC_CEC_NAME.matches(it) }
                TvSource(
                    id = info.id,
                    label = firmwareSource?.let { "HDMI ${it - 22}" } ?: hw(info.id)?.let { profile.labels[it] } ?: label,
                    kind = kind,
                    connected = device != null || state == TvInputManager.INPUT_STATE_CONNECTED && kind != SourceKind.Tuner,
                    deviceName = device,
                    intent = intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    hardware = hw(info.id),
                    firmwareLabel = label,
                    hidden = hw(info.id)?.let { it in profile.hiddenHardware } == true,
                )
            }
            .let { tunersApart(context, it) }
            .sortedWith(compareBy({ it.kind.ordinal }, { it.label }))
    }

    /**
     * Whether a tuner input belongs to the TV rather than to an app the owner installed. VLC
     * registers a tuner-type input for its preview channels; listed as the only input, it kept
     * the Xiaomi player's HDMI ports from showing (MiTV-MFTP0, Android 9, issue #882). Hardware
     * inputs come from system packages on every TV seen.
     */
    private fun fromSystem(info: TvInputInfo): Boolean = runCatching {
        info.serviceInfo.applicationInfo.flags and
            (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    }.getOrDefault(true)

    /**
     * Two tuners under one name, told apart by their services: ATV and DTV share the label 电视 on
     * more than one Xiaomi board, and listed two the same.
     */
    private fun tunersApart(context: Context, sources: List<TvSource>): List<TvSource> {
        val shared = sources.filter { it.kind == SourceKind.Tuner }.groupBy { it.label }.filterValues { it.size > 1 }.keys
        if (shared.isEmpty()) return sources
        return sources.map { source ->
            if (source.kind != SourceKind.Tuner || source.label !in shared) return@map source
            val service = source.id.substringBefore("/HW").lowercase()
            when {
                "analog" in service || "atv" in service -> source.copy(label = context.getString(R.string.input_antenna))
                "dvb" in service || "dtv" in service || "dtmb" in service || "digital" in service ->
                    source.copy(label = context.getString(R.string.input_digital))
                else -> source
            }
        }
    }

    /**
     * Amlogic's DroidLogic player, for firmware where nothing handles the framework's passthrough
     * VIEW intent: it takes the input id as an extra. Xiaomi's Amlogic boards register their HDMI
     * ports through droidlogic's tvinput, and the app is on the firmware.
     */
    private fun droidLogicRoute(context: Context, info: TvInputInfo): Intent? {
        if (info.type != TvInputInfo.TYPE_HDMI) return null
        val intent = Intent(Intent.ACTION_MAIN).setComponent(
            ComponentName(DROIDLOGIC_PLAYER, "$DROIDLOGIC_PLAYER.DroidLogicTv"),
        ).putExtra("id", info.id)
        val activity = context.packageManager.resolveActivity(intent, 0)?.activityInfo ?: return null
        return intent.takeIf {
            activity.exported && activity.enabled && activity.applicationInfo.enabled &&
                (activity.permission == null || ContextCompat.checkSelfPermission(context, activity.permission) == PackageManager.PERMISSION_GRANTED)
        }
    }

    private fun resolves(context: Context, intent: Intent) =
        runCatching { context.packageManager.resolveActivity(intent, 0) != null }.getOrDefault(false)

    /**
     * Xiaomi TVs whose framework lists no HDMI input, switched through the firmware's own player.
     * Old firmwares with no tv_input service at all (MiTV4C / L32M5-AD, MStar "mainz", Android 6,
     * issue #665): its source ids there are 23 = HDMI 1 and 24 = HDMI 2, as the reporter found
     * port by port. Mi TV 3 (MiTV3, MStar "inception", Android 5.1.1) has the service but lists
     * nothing; 23–25 are its HDMI 1–3 (#309, #787, switched with adb by the reporters). Mi TV 2
     * (MiTV2-55, MStar, Android 5.1.1) the same: 23 opened HDMI 1, 24 and 25 were accepted (#599).
     * Mi TV 4 on firmware 20.3.6 (MiTV4-ANSM0, Amlogic, Android 6.0.1) lists only its ATV and DTV
     * tuners (#874); the device profile's numbers come first where it has them, else 23 counts up
     * from HDMI 1 as on the others. Not the player's hdmiN_order: it numbers droidlogic's ports
     * (HdmiNInputService), which run the other way round from the panel's on Mi TV 4 boards, so
     * hdmi1_order was 25 and the tile for HDMI 1 opened HDMI 3 (20.3.9.2061, #874; 22.8.15, #923).
     * Not on boxes, which have no HDMI inputs, and only for the ports the TV can have: two on
     * MiTV4C, three elsewhere.
     * CLEAR_TOP: a player task left in the background is otherwise only brought to the front, and
     * the new `input` is dropped, so going from one port to the other seemed to do nothing.
     */
    private fun xiaomiSources(context: Context, framework: List<TvSource>): List<TvSource> {
        if (framework.any { it.kind == SourceKind.Hdmi } || !isInstalled(context, XIAOMI_PLAYER)) return emptyList()
        if (isBox()) return emptyList()
        val player = ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.ExternalSourceActivity")
        if (runCatching { context.packageManager.getActivityInfo(player, 0) }.isFailure) return emptyList()
        val ports = if (Build.MODEL == "MiTV4C") 2 else 3
        val profile = DeviceProfile.current(context)
        return (1..ports).map { port ->
            val known = profile.labels.entries.firstOrNull { it.value == "HDMI $port" }
                ?.let { profile.xiaomiSourceIds[it.key] }
            val input = known ?: (22 + port)
            TvSource(
                // The id home-screen tiles keep: the player's number, as in 1.68.
                id = "xiaomi:$input",
                label = "HDMI $port",
                kind = SourceKind.Hdmi,
                connected = false,
                deviceName = null,
                intent = Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY")
                    .setComponent(player)
                    .putExtra("input", input)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
    }

    /** A set-top box rather than a TV: no panel and no HDMI inputs of its own. */
    fun isBox(): Boolean = prop("ro.build.characteristics").orEmpty().let { "stb" in it || "mbx" in it }

    private fun prop(key: String): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, key) as String
    }.getOrNull()

    fun hw(id: String): Int? = Regex("/HW(\\d+)$").find(id)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * The player's source id for one of droidlogic's HDMI inputs on a Xiaomi TV, from the
     * firmware's own hdmiN_order for the port the input's service names (Hdmi1InputService,
     * labelled "HDMI1"), or null. Mi TV 4 boards wire droidlogic's ports to the panel's in
     * different orders, even on one firmware: Hdmi3InputService/HW7 is panel HDMI 1 (source 23)
     * on 22.8.15 and 22.11 (#592 #584 #514), Hdmi1InputService/HW5 is on a 22.10.20.3354 board
     * (MiTV4-ANSM0, #1906: hdmi1_order 23, source 23 shows that port's picture, the profile's 25
     * found nothing), and hdmi1_order was 25 = panel HDMI 3 on 20.3.9 and 22.8.15 (#874 #923).
     * Every one of those agrees with the order, so it goes ahead of the model's profile. Only
     * 23–25, the three ports these TVs have.
     */
    internal fun droidlogicSource(id: String, label: String, order: (Int) -> String?): Int? {
        if (!id.startsWith("com.droidlogic.tvinput/") || hw(id) == null) return null
        val port = Regex("HDMI\\s*(\\d+)", RegexOption.IGNORE_CASE).find(label)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return order(port)?.trim()?.toIntOrNull()?.takeIf { it in 23..25 }
    }

    private fun xiaomiRoute(info: TvInputInfo, kind: SourceKind, label: String, profile: DeviceProfile, firmwareSource: Int? = null): Intent? {
        val n = hw(info.id) ?: return null
        return when (kind) {
            // MediaTek hardware ids HW5.. map onto Xiaomi's source ids 23.. for HDMI. Models whose
            // numbers were found on the TV have them in their profile (MiTV-ANTL0, #64); else the
            // firmware's own hdmiN_order, where it has one, beats the general rule (PR #571).
            SourceKind.Hdmi -> Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY")
                .setComponent(ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.ExternalSourceActivity"))
                .putExtra(
                    "input",
                    firmwareSource ?: profile.xiaomiSourceIds[n] ?: xiaomiConfiguredSource(label)
                        ?: profile.xiaomiFallbackSourceIds[n] ?: (n + 18),
                )
            // DP and USB-C numbers do not follow the HDMI ones (#62), so only models whose numbers
            // are known get a route; the rest fall back to the generic intent.
            SourceKind.DisplayPort -> profile.xiaomiSourceIds[n]?.let {
                Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY")
                    .setComponent(ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.ExternalSourceActivity"))
                    .putExtra("input", it)
            }
            SourceKind.Av -> Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY")
                .setComponent(ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.ExternalSourceActivity"))
                .putExtra("input", 2)
            // MediaTek has the digital tuner at HW0 and the analogue one at HW1 (MiTV-MFTP0 labels
            // them "Tuner(DTV)" and "Tuner(ATV)"); Amlogic has "ATV" at HW0 and "DTV" at HW10
            // (MiTV4-ANSM0, issue #291), so the label decides where it names one.
            SourceKind.Tuner -> if (isDigitalTuner(label, n)) {
                Intent("com.xiaomi.mitv.tvplayer.DTMB_PLAY").setComponent(ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.dtmb.DTMBActivity"))
            } else {
                Intent("com.xiaomi.mitv.tvplayer.ATV_PLAY").setComponent(ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.AtvActivity"))
            }
            SourceKind.Usb, SourceKind.Other -> null
        }
    }

    /**
     * Some Xiaomi firmwares number the sources by board, even within one model: their own player
     * asks mitv.common.ConfigurationManager for hdmiN_order (MiTV4-ANSM0 8.9.19.854: hdmi3_order
     * is 25, and source 25 opens HDMI 3; PR #571, #492). Read by reflection, so TVs without the
     * vendor framework return null. [label] is the framework's own label, which names the port.
     */
    private fun xiaomiConfiguredSource(label: String): Int? {
        val port = Regex("HDMI\\s*(\\d+)", RegexOption.IGNORE_CASE)
            .find(label)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return xiaomiHdmiOrder(port)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * The firmware's raw hdmiN_order, or null without the vendor framework. Diagnostics print it so
     * boards of one model can be told apart (MiTV4-ANSM0 22.10.20.3354 numbers its ports the other
     * way round from 22.8.15 and 22.11, #943).
     */
    fun xiaomiHdmiOrder(port: Int): String? = runCatching {
        val configuration = Class.forName("mitv.common.ConfigurationManager")
        val manager = configuration.getMethod("getInstance").invoke(null)
        configuration.getMethod("queryTvConfigByKey", String::class.java)
            .invoke(manager, "hdmi${port}_order") as? String
    }.getOrNull()

    private fun isDigitalTuner(label: String, hw: Int): Boolean = when {
        label.contains("ATV", ignoreCase = true) -> false
        label.contains("DTV", ignoreCase = true) || label.contains("DTMB", ignoreCase = true) -> true
        // Novatek's framework label names the standard instead: "NovatekDVBT" at HW1 is the
        // digital tuner the profile shows as DTMB (Redmi X50 MiTV-NSOP0, #738).
        label.contains("DVB", ignoreCase = true) -> true
        else -> hw == 0
    }

    /**
     * The TV's own app for [intent] where an installed app answers it too: a file manager takes
     * any content:// VIEW, so the tuners' channel link asked which app to use. Only where exactly
     * one of those answering is a system app; unchanged otherwise.
     */
    private fun toTheTvApp(context: Context, intent: Intent): Intent {
        val all = runCatching { context.packageManager.queryIntentActivities(intent, 0) }.getOrNull().orEmpty()
        if (all.size < 2) return intent
        val system = all.map { it.activityInfo.applicationInfo }.filter { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { it.packageName }.distinct()
        return if (system.size == 1) intent.setPackage(system.single()) else intent
    }

    private fun genericRoute(info: TvInputInfo, kind: SourceKind): Intent =
        if (kind == SourceKind.Tuner) {
            Intent(Intent.ACTION_VIEW, TvContract.buildChannelsUriForInput(info.id))
        } else {
            Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(info.id))
        }

    private fun isInstalled(context: Context, pkg: String) =
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
}