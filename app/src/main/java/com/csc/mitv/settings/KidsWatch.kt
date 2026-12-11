package com.csc.mitv.settings

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import com.csc.mitv.MainActivity
import com.csc.mitv.R
import com.csc.mitv.system.DiagLog
import com.csc.mitv.system.SystemProbe

/**
 * Kids and Elders mode while the TV is on, wherever it is (Restricted): counts the time spent in
 * apps and inputs (not on Home or its screensaver), starts breaks, warns 5 and 1 minutes before a
 * lock, and brings Home back over whatever is in front once locked.
 *
 * Where usage stats may be read, the app in front is looked at every few seconds and Home comes back
 * over one the mode keeps away; without them, only Home itself is limited and the time is counted
 * from Home's own pauses.
 *
 * Runs in the app's process on the main thread, started by Home.
 */
object KidsWatch {
    private const val TICK_MS = 10_000L

    /** How often usage stats are read for an app to keep away. */
    private const val USAGE_TICK_MS = 2_000L

    /** Events older than this are not read: only the newest MOVE_TO_FOREGROUND is wanted. */
    private const val FUTURE_SLACK_MS = 10_000L

    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var ticking = false
    private var lastTickAt = 0L
    private var idleMs = 0L

    /** The last warning's step (5 or 1 minutes), so each is said once; 0 when none is due. */
    private var warnedStep = 0
    private var broughtBackAt = Long.MIN_VALUE / 2

    /** Home is resumed (MainActivity): time there is not counted. */
    var homeInFront = false
        set(value) {
            field = value
            // Out to an app or back: look now rather than up to a tick later.
            if (app != null) handler.post { tick() }
        }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // A parent who left the mode is gone once the TV sleeps.
            Restricted.rearm()
        }
    }

    private val loop = Runnable { tickAndPlan() }

    fun start(context: Context) {
        if (app == null) {
            app = context.applicationContext
            AerialSettings.init(context)
            Restricted.init(context)
            ContextCompat.registerReceiver(app!!, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        poke()
    }

    /** The mode or its rules changed: look again now, and keep looking while it is on. */
    fun poke() {
        if (app == null) return
        handler.removeCallbacks(loop)
        handler.post(loop)
    }

    private fun tickAndPlan() {
        tick()
        if (!Restricted.enabled) {
            ticking = false
            Restricted.lock = null
            return
        }
        ticking = true
        handler.removeCallbacks(loop)
        handler.postDelayed(loop, if (watchesUsage()) USAGE_TICK_MS else TICK_MS)
    }

    private fun tick() {
        val ctx = app ?: return
        val now = System.currentTimeMillis()
        val at = SystemClock.elapsedRealtime()
        val since = if (lastTickAt == 0L) 0L else (at - lastTickAt).coerceAtLeast(0L)
        lastTickAt = at
        val interactive = ctx.getSystemService<PowerManager>()?.isInteractive != false
        val watching = Restricted.active && interactive && !homeInFront
        if (watching) {
            idleMs = 0
            // A gap longer than two ticks is the process held up (standby), not watching.
            Restricted.count(since.coerceAtMost(2 * TICK_MS), 0, now)
        } else {
            idleMs += since
            Restricted.count(0, idleMs, now)
        }

        val lock = Restricted.lockNow(now)
        if (lock != Restricted.lock) DiagLog.i("kids: ${lockName(lock)}${if (lock == null) unlockedBy(now) else ""}")
        Restricted.lock = lock
        if (lock != null && interactive && !homeInFront) bringBack(ctx, "locked (${lockName(lock)})")

        if (watching && lock == null) warnIfDue(ctx, now) else if (lock != null) warnedStep = 0
        if (watching && watchesUsage()) keepAwayByUsage(ctx)
    }

    private fun warnIfDue(ctx: Context, now: Long) {
        val until = Restricted.untilLockMs(now)
        val step = when {
            until == null || until > 5 * 60_000L -> 0
            until > 60_000L -> 5
            else -> 1
        }
        if (step != 0 && (warnedStep == 0 || step < warnedStep)) {
            val minutes = ((until!! + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
            val rules = Restricted.rules
            val usage = Restricted.usage
            val toBreak = rules.breakEvery > 0 && usage.allowUntil <= now &&
                rules.breakEvery * 60_000L - usage.continuousMs == until
            warn(ctx, ctx.getString(if (toBreak) R.string.kids_warn_break else R.string.kids_warn, minutes))
        }
        warnedStep = step
    }

    private fun warn(ctx: Context, text: String) {
        DiagLog.i("kids: warning \"$text\"")
        if (homeInFront) Restricted.warning = text to SystemClock.uptimeMillis()
        else runCatching { Toast.makeText(ctx, text, Toast.LENGTH_LONG).show() }
    }

    private fun bringBack(ctx: Context, why: String) {
        val now = SystemClock.uptimeMillis()
        if (now - broughtBackAt < 3_000) return
        broughtBackAt = now
        DiagLog.i("kids: bringing Home back, $why")
        runCatching { ctx.startActivity(MainActivity.bringBackIntent(ctx)) }
            .onFailure { DiagLog.i("kids: could not bring Home back: $it") }
    }

    private val appCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val usageWorker by lazy { java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "MiTVKidsUsage").apply { isDaemon = true } } }
    private val usageQueryInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    fun clearAppCache() { appCache.clear() }

    /**
     * Whether the mode keeps [pkg] off the screen: once locked every app, else whatever is not
     * allowed, when it is an app (it has a launcher entry), the TV's settings or an input's player.
     * Dialogs, keyboards, permission prompts and the system's own windows go through.
     */
    fun keepsAway(ctx: Context, pkg: String): Boolean {
        if (!Restricted.active || pkg == ctx.packageName) return false
        if (Restricted.lock == null && (!Restricted.blockOthers || pkg in Restricted.allowedPackages)) return false
        if (pkg == keyboard(ctx)) return false
        return pkg in Restricted.sourcePlayers || SystemProbe.isSettingsApp(ctx, pkg) || appCache.getOrPut(pkg) {
            val pm = ctx.packageManager
            runCatching { pm.getLeanbackLaunchIntentForPackage(pkg) != null || pm.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)
        }
    }

    private fun keyboard(ctx: Context): String? =
        runCatching { Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) }.getOrNull()
            ?.substringBefore('/')

    /** Home came back over [pkg], which the mode keeps away: Home names it. */
    fun noteKeptAway(ctx: Context, pkg: String) {
        val label = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        DiagLog.i("kids: kept $pkg away")
        // Locked, the lock screen says why; naming the app would only add to it.
        if (Restricted.lock == null) Restricted.blocked = label to SystemClock.uptimeMillis()
    }

    /** Whether usage stats may be read, so that the app in front is known without a service. */
    private fun usageStatsAllowed(ctx: Context): Boolean = runCatching {
        val ops = ctx.getSystemService<AppOpsManager>() ?: return@runCatching false
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** Usage stats say what is in front. */
    private fun watchesUsage(): Boolean =
        Restricted.active && (Restricted.blockOthers || Restricted.lock != null) && !homeInFront &&
            app?.let { usageStatsAllowed(it) } == true

    private fun keepAwayByUsage(ctx: Context) {
        if (!usageQueryInFlight.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext
        usageWorker.execute {
            val front = try {
                frontByUsage(appCtx)
            } finally {
                usageQueryInFlight.set(false)
            }
            if (front != null) {
                handler.post {
                    if (!watchesUsage()) return@post
                    if (!keepsAway(appCtx, front)) return@post
                    noteKeptAway(appCtx, front)
                    bringBack(appCtx, "$front in front (usage stats)")
                }
            }
        }
    }

    private fun frontByUsage(ctx: Context): String? = runCatching {
        if (Build.VERSION.SDK_INT < 22) return null
        val now = System.currentTimeMillis()
        val usm = ctx.getSystemService<UsageStatsManager>() ?: return null
        val events = usm.queryEvents(now - 60_000L, now) ?: return null
        val maxAt = now + FUTURE_SLACK_MS
        val e = UsageEvents.Event()
        var last: String? = null
        var lastAt = Long.MIN_VALUE
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND && e.timeStamp <= maxAt && e.timeStamp >= lastAt) {
                last = e.packageName
                lastAt = e.timeStamp
            }
        }
        last
    }.getOrNull()

    /** Spelled out: R8 renames the classes. */
    private fun lockName(lock: KidsLock?) = when (lock) { is KidsLock.Break -> "break"; KidsLock.DayUsed -> "day used"; KidsLock.Late -> "late"; null -> "unlocked" }

    /** Why a lock went: a parent's allowance or the mode left with the PIN look alike otherwise (issue #1724). */
    private fun unlockedBy(now: Long): String = when {
        !Restricted.active -> " (mode left)"
        Restricted.usage.allowUntil > now -> " (allowed for ${(Restricted.usage.allowUntil - now + 59_999) / 60_000} min)"
        else -> ""
    }

    /** What the lock says, for the diagnostics. */
    fun diagnosticState(): String {
        val r = Restricted
        if (!r.enabled) return "Kids mode off"
        val lock = lockName(r.lock)
        return "Kids mode ${r.kind.key} active=${r.active} allowed=${r.allowed.size} block=${r.blockOthers} rules=${r.rules} " +
            "used=${r.usage.usedMs / 60_000} min continuous=${r.usage.continuousMs / 60_000} min lock=$lock ticking=$ticking"
    }
}