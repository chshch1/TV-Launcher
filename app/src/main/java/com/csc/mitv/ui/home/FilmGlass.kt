package com.csc.mitv.ui.home

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.core.graphics.createBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.csc.mitv.ui.components.FilmSlot
import com.csc.mitv.settings.AerialSettings
import com.csc.mitv.system.DiagLog
import com.csc.mitv.ui.theme.Motion
import com.csc.mitv.wallpaper.ScreensaverMode
import com.csc.mitv.wallpaper.Wallpapers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** How long Home sits still before the owner's videos start moving, unless set to keep moving. */
internal const val START_AFTER_MS = 10_000L

/** A stopped film keeps its player this long, so it moves on again without loading. */
internal const val KEEP_STOPPED_MS = 2 * 60 * 1000L

/**
 * Runs [letGo] the moment Aerial stops (an app, a dream or standby in front) and returns how many
 * times it let something go, a key for the film's LaunchedEffect so it starts again on Home.
 * LaunchedEffect(play) lets the player go only at the next recomposition, and none comes once the
 * activity is stopped (Compose pauses its frame clock): on TCL MT5879, with no frame between
 * onPause and onStop, the 4K film went on decoding behind Quark's player, which lost its hardware
 * decoder to it and stuttered in software; the film's error retry then took a decoder again.
 */
@Composable
internal fun rememberStops(letGo: () -> Boolean): Int {
    var stops by remember { mutableIntStateOf(0) }
    val letGoNow by rememberUpdatedState(letGo)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && letGoNow()) stops++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return stops
}

/**
 * The film's current frame, at the screen's size, or null: PixelCopy needs Android 7.0, and some
 * TVs put video on a plane apps cannot read, which comes back black, or green where the copy holds
 * brightness without colour (Hisense VIDAA_TV T963, Xiaomi MiTV-MTEQ0: the wallpaper turned green
 * at the first key press, issue #256).
 */
private suspend fun capture(view: SurfaceView): Bitmap? {
    // The same TV gives the same answer: where it fails, later stops go straight to the film's
    // file; where it works, the file is not needed at all.
    return captureOnce(view).also { pixelCopy = it != null && !copySlow }
}

/** A moving wallpaper's current frame where this TV lets PixelCopy read its video plane; else null. */
internal suspend fun copyFrame(view: SurfaceView): Bitmap? = if (pixelCopy == false) null else capture(view)

/**
 * A small copy of the moving film for the plate's glass, where PixelCopy reads it; else null. Three
 * unreadable copies in a row settle that it does not, not one: a night film can read as black.
 */
internal suspend fun copyGlass(view: SurfaceView): Bitmap? {
    if (pixelCopy == false) return null
    val frame = captureOnce(view, 320, 180)
    if (frame != null) pixelCopy = !copySlow
    else if (++glassMisses >= 3 && pixelCopy == null) pixelCopy = false
    if (frame != null) glassMisses = 0
    return frame
}

private var glassMisses = 0

/** Whether [copyGlass] may still read the film here: not where PixelCopy has been found not to. */
internal val copyGlassPossible: Boolean get() = pixelCopy != false

/** Whether PixelCopy read the film green here: the video plane loses its colour when composited. */
private var copyLostColour = false

/**
 * The plate may come up over the stopped film: two frames on, once Home's plate has taken the
 * new glass while still out of sight, rather than fading it in over the last film's.
 */
/**
 * Waits until no key has come for [KEEP_STOPPED_MS] ([lastInputAt], uptimeMillis), true, or until
 * [showing] turns false first (an app or a frosting panel over Home), false.
 */
internal suspend fun untilQuietOrLeft(showing: () -> Boolean, lastInputAt: () -> Long): Boolean = kotlinx.coroutines.coroutineScope {
    val left = async { snapshotFlow { showing() }.first { !it }; false }
    val quiet = async {
        while (true) {
            val since = android.os.SystemClock.uptimeMillis() - lastInputAt()
            if (since >= KEEP_STOPPED_MS) break
            delay(KEEP_STOPPED_MS - since)
        }
        true
    }
    kotlinx.coroutines.selects.select<Boolean> {
        left.onAwait { it }
        quiet.onAwait { it }
    }.also {
        left.cancel()
        quiet.cancel()
    }
}


/** Where PixelCopy calls back, off the main thread as the copy itself is. */
private val copyCallbacks: Handler by lazy { Handler(android.os.HandlerThread("film-copy").apply { start() }.looper) }

/** Whether a copy of the film has taken longer than [COPY_SLOW_MS] here: PixelCopy is then not used again. */
private var copySlow = false

private const val COPY_SLOW_MS = 150L

/** The longest a panel takes to come in (Personalize's sheet, 380 ms), and a little more. */
private const val PANEL_IN_MS = 450L

/** Whether PixelCopy read the film in this process; null until it has been tried. */
private var pixelCopy: Boolean? = null

/**
 * Whether reading frames from a film's file can jam the media server here: TCL's own MP4 extractor
 * (see FilmFrames.tclExtractor), whatever PixelCopy did, or Amlogic's decoder (FilmFrames.inAppOnly). Reads a library once per firmware: call it
 * off the main thread.
 */
internal fun fileFramesJam(context: android.content.Context): Boolean {
    FilmFrames.load(context)
    return FilmFrames.inAppOnly || FilmFrames.tclExtractor(context)
}

/**
 * Where the glass over a moving wallpaper gets the film's frames, for the diagnostics. Owners who
 * saw the plate turn milky after 1.77 (issues #1140 #589) sent photos, and nothing said which of
 * these had shut the frames out.
 */
internal fun filmGlassReport(context: android.content.Context): String {
    FilmFrames.load(context)
    return "copy=${pixelCopy ?: "untried"} copy_slow=$copySlow copy_crashed=${FilmFrames.copyCrashed} tcl_extractor=${FilmFrames.tclExtractor(context)} " +
        "file_stuck=${FileFramesStuck.now(context)} in_app_only=${FilmFrames.inAppOnly} glassless=${Wallpapers.filmGlassless}"
}

/**
 * How often a small frame is taken for the glass while the film moves on Home. Each is a key frame
 * decoded from the film's file on Xiaomi MiTV-MFTR0, 0.4-0.6 s of a core: every 2.5 s (until
 * issue #727) was more than the soft glass needs.
 */
internal const val GLASS_EVERY_MS = 4_000L

/** The same under the screensaver, where only the glass for wherever it stops is wanted. */
private const val SAVER_GLASS_EVERY_MS = 10_000L

/**
 * How often the glass gets a frame decoded in the app (FilmKeyFrame) while the film moves: each is
 * a read of some 300 KB and 0.2 s of one core beside the 4K film (TCL MT5879), so less often than
 * a copy. The glass follows the film within that.
 */
private const val IN_APP_GLASS_EVERY_MS = 15_000L

/**
 * How far from where the film stopped a frame of it still makes its glass: past one taken under the
 * screensaver, while the next is being decoded, which can take seconds there (Xiaomi MiTV-MFTR0:
 * the last one 14.5 s back, the next not done; the glass then took 6 s more).
 */
private const val SAME_SHOT_MS = 30_000L

/** How long the film waits for its picture to catch up before it shows anyway (MFTR0: 1.4-3.5 s). */
private const val CATCH_UP_MS = 5_000L

/** How long the film has moved before its picture catches up beneath it: its own start is done. */
private const val CATCH_UP_UNDER_FILM_MS = 5_000L

/** How long Home stays black for the film after a screensaver in another format before showing the picture. */
private const val FRESH_WAIT_MS = 4_000L

/** The screensaver's fade in (Screensaver), and a little: Home is covered by then. */
private const val SAVER_COVERS_MS = 1_400L

/**
 * The longest the film holds its decoder past Home's pause, stopped on its frame, for that frame
 * to become the picture: the key frame took 0.96-1.44 s with Xiaomi's settings opening (MiTV-MFTR0).
 */
internal const val LEAVE_FRAME_MS = 2_500L

/**
 * Under a screensaver in another format (saverPictures): how often a picture of its film is made,
 * and how much less often once it has been on for a while. Each is
 * a read of some 300 KB and about 0.5 s of one core (decode and glass; TCL MT5879, Xiaomi MiTV-MFTR0).
 */
private const val SAVER_PICTURE_EVERY_MS = 5_000L
/** About what reading and decoding one takes beside the screensaver (0.6-1.3 s on TCL MT5879, Xiaomi MiTV-MFTR0). */
private const val SAVER_PICTURE_DECODE_MS = 800L

/** How often saverPictures looks for the screensaver having gone on to another film. */
private const val SAVER_FILM_LOOK_MS = 500L
private const val SAVER_PICTURE_FAST_FOR_MS = 10 * 60_000L
private const val SAVER_PICTURE_SLOW_MS = 15_000L

/** How near where the screensaver starts the frame made ahead must be to stand as its first. */
private const val SAVER_START_SLACK_MS = 3_000L

/** How far behind the screensaver's moment its picture may be for Home to go on from it (goOnFromPicture). */
private const val SAVER_PICTURE_SLACK_MS = 30_000L

/** How long behind an app before the picture catches up: its launch has the CPU first. */
private const val BEHIND_CATCH_UP_MS = 3_000L

/**
 * Whether frames are taken for the glass while a film moves. Not on a TV set to Lite effects, and
 * not once taking one has cost the film frames of its own: on TCL MT5879 each copy of a 4K film
 * (PixelCopy), and each key frame decoded from its file beside it, held the film up 0.5-0.6 s
 * every time, 16 frames dropped each (frames of 4K reaching the screen: 24 a second, 30 with none
 * taken; 1080p films were not held up). Remembered for the process, as [pixelCopy] is.
 */
internal val glassFrames: Boolean get() = !glassCostly && !AerialSettings.lite

private var glassCostly = false

/**
 * While the film moves, a frame from [take] every [GLASS_EVERY_MS] becomes the plate's glass
 * (Wallpapers.filmFrost). Where none can be taken, or taking them would hold the film up
 * ([glassFrames]), the plate keeps a still glass of the frame the film started from, blurred down
 * to its broad colours so that what has moved on does not show twice through it.
 */
internal suspend fun sampleGlass(
    player: () -> ExoPlayer?,
    canTake: () -> Boolean = { true },
    every: () -> Long = { GLASS_EVERY_MS },
    take: suspend (atMs: Long) -> Bitmap?,
) {
    // The first soon, for a film stopped moments after it moved.
    var wait = 800L
    var costly = 0
    while (glassFrames && canTake()) {
        // In steps, so a shorter [every] (out of the screensaver) is kept to at once.
        var waited = 0L
        while (waited < minOf(wait, every())) {
            delay(250)
            waited += 250
        }
        wait = Long.MAX_VALUE
        val p = player() ?: return
        val before = droppedFrames(p)
        val frame = take(p.currentPosition)
        // The frames the film dropped while one was taken, and just after: the copy or the decode held it up.
        delay(GLASS_SETTLE_MS)
        // Twice in a row, as the film can drop a few once for something else (Xiaomi MiTV-MFTR0:
        // 26 once, as Home came back from its screensaver; none in minutes either side).
        val cost = droppedFrames(p) - before
        costly = if (cost >= GLASS_COST_FRAMES) costly + 1 else 0
        if (costly >= 2) {
            DiagLog.i("wallpaper glass: the film dropped $cost frames while one was taken, twice running; a still glass from now on")
            glassCostly = true
            break
        }
        frame?.let { Wallpapers.useFilmFrost(it) }
    }
    if (wait == 800L) delay(wait)
    Wallpapers.useStillFilmFrost()
}

/**
 * Past the end of its film: played on through a standby that never paused Home, a film without
 * sound keeps time by elapsedRealtime, which counts the sleep (Hisense VIDAA_TV T963D4, Android 11,
 * issue #1789: 15.9 h into a video of a few minutes, every frame then dropped as late and the
 * picture stuck). Back into the film at the same point of its loop; the screen-off stop
 * (HomeViewModel.screenOff) keeps this from happening where the firmware says the screen went off.
 */
internal fun afterSleep(p: ExoPlayer, what: String) {
    val duration = p.duration
    val at = p.currentPosition
    if (duration <= 0 || at <= duration + 1_000L) return
    DiagLog.i("$what was at $at ms of $duration ms (slept while playing); back to ${at % duration} ms")
    p.seekTo(p.currentMediaItemIndex, at % duration)
}

private fun droppedFrames(p: ExoPlayer): Int = p.videoDecoderCounters?.let { it.ensureUpdated(); it.droppedBufferCount } ?: 0

private const val GLASS_SETTLE_MS = 600L

/** Frames dropped around one frame taken that make it too costly; with none taken, 0 here (TCL MT5879, Xiaomi MiTV-MFTR0). */
private const val GLASS_COST_FRAMES = 5

/** A small key frame of [film] near [atMs], kept for the glass. */
private class GlassSample(val film: String, val atMs: Long, val frame: Bitmap)

private suspend fun captureOnce(view: SurfaceView, w: Int = view.width, h: Int = view.height): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || view.width <= 0 || !view.holder.surface.isValid) return null
    val surface = view.holder.surface
    val bitmap = createBitmap(w, h)
    // PixelCopy copies on the thread that asks, before it calls back. Asked on the main thread, a
    // 4K film held it 0.5-1 s (TCL MT5879), and the keys pressed meanwhile all landed at once:
    // a Down that stopped the film moved focus down several rows.
    val started = android.os.SystemClock.elapsedRealtime()
    val result: Int = withContext(Dispatchers.IO) {
        // A copy that once took the whole process down is not asked again (FilmFrames.copyCrashed).
        FilmFrames.load(view.context)
        if (FilmFrames.copyCrashed || FilmFrames.inAppOnly) return@withContext null
        FilmFrames.copyStarting()
        try {
            suspendCancellableCoroutine<Int> { done ->
                runCatching {
                    PixelCopy.request(surface, bitmap, { done.resume(it) }, copyCallbacks)
                }.onFailure { done.resume(-1) }
            }
        } finally {
            FilmFrames.copyEnded()
        }
    } ?: run {
        pixelCopy = false
        return null
    }
    // The copy is made on the render thread, which the main thread waits on to draw: asked from
    // another thread, a 4K copy still held keys up 0.6 s (TCL MT5879). A copy this slow is the
    // last, kept for the TV's next starts too (FilmFrames): frames come from the film's file
    // instead, except where that would jam the media server (fileFramesShut), and there the glass
    // goes without the film's frames (Wallpapers.filmGlassless).
    val took = android.os.SystemClock.elapsedRealtime() - started
    val unread = if (result == PixelCopy.SUCCESS) unreadable(bitmap) else null
    // Only a copy that read the film counts as slow. One that came back black is not used again
    // anyway (pixelCopy), and the TV takes its frames from the file; counted, a slow black copy
    // shut the file out too, for good, and the plate lost its frosted glass (Xiaomi MiTV-MFTR0,
    // whose copies read black: `copy false` with no copy tried, 2026-11-01).
    if (result == PixelCopy.SUCCESS && unread == null && took > COPY_SLOW_MS) {
        DiagLog.i("wallpaper frame copy took $took ms; not copied again")
        FilmFrames.copyWasSlow()
    }
    if (unread == "green") copyLostColour = true
    if (result != PixelCopy.SUCCESS || unread != null) {
        DiagLog.i("wallpaper frame copy: result $result, $unread, $took ms")
        bitmap.recycle()
        return null
    }
    return bitmap
}

/**
 * Frames of the film on screen, from its 1080p H.264 file, for TVs whose video plane PixelCopy
 * cannot read (Xiaomi MiTV-MFTR0, MStar: the copy comes back black) or reads too slowly (TCL MT5879).
 * One MediaMetadataRetriever is opened on the film while it plays: opening is most of the cost (a
 * connection to Apple, then the index at the end of the file), 1.4 to 6.6 s on MFTR0 when it was
 * done only once the film stopped. Open, a frame is the stretch of file it needs and a decode. One
 * thread, as the retriever is not safe to share; each call fetches only the index and the stretch it needs.
 *
 * A call that does not return in [DECODE_TIMEOUT_MS] is left behind with its thread and retriever,
 * and the next call gets a new pair: on TCL MT5879 a frame never came back, every call after it
 * waited behind it, and the picture and the glass stayed on a frame minutes old while the paused
 * film showed another (2026-10-30). A timeout around the call alone could not end that wait: the
 * call blocks its thread and cannot be cancelled.
 *
 * One left behind and the file is not read again until the TV restarts ([FileFramesStuck]). The
 * retriever runs in the media server, whose retrievers all wait on one lock: on TCL MT5879 a frame
 * stuck inside TCL's own MP4 extractor (TclMPEG4Extractor, waiting on a feed that never came) held
 * it, every later frame queued behind it, and once a new reader was tried after each one (the first
 * version of this, 2026-10-30), 17 of the server's binder threads were stuck. Then MediaCodecList,
 * which asks the media server, held Home's main thread at its start: black Home, ANRs, until the TV
 * restarted. Stock 1.69 had stuck there once as well (one call, Apple's host slow). Opening the
 * file still worked; every frame stuck, playing or paused.
 */
private class FrameReader(private val context: android.content.Context) {
    /** A thread and the retriever opened on it. Its thread goes after a while idle. */
    private class Worker {
        val executor = java.util.concurrent.ThreadPoolExecutor(
            0, 1, 30L, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(),
        ) { Thread(it, "film-frames").apply { isDaemon = true } }
        var retriever: MediaMetadataRetriever? = null
        var openFor: String? = null
        @Volatile var abandoned = false

        fun close() {
            retriever?.let { runCatching { it.release() } }
            retriever = null
            openFor = null
        }
    }

    @Volatile private var worker = Worker()

    /** Whether the retriever has refused an address here, so files go [RangedHttpSource]'s way. */
    @Volatile private var urlRefused = false

    /**
     * [block] on the worker's thread, or null after [DECODE_TIMEOUT_MS], when the worker is left
     * behind. The caller cancelled returns at once, and the block finishes unseen.
     */
    private suspend fun <T : Any> onWorker(what: String, block: (Worker) -> T?): T? {
        // Where PixelCopy reads the film, if slowly, and the media server parses MP4 with TCL's
        // extractor, the file is not used: on TCL MT5879 its frames jammed the media server
        // (above). Its frame waits for quiet instead (LiveWallpaper).
        if (fileFramesShut(context)) return null
        val w = worker
        val result = kotlinx.coroutines.CompletableDeferred<T?>()
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            w.executor.execute { result.complete(if (w.abandoned) null else block(w)) }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            return null
        }
        val value = withTimeoutOrNull(DECODE_TIMEOUT_MS) { result.await() }
        if (value == null && !result.isCompleted) abandon(w, what, started)
        return value
    }

    private fun abandon(w: Worker, what: String, started: Long) {
        synchronized(this) {
            if (worker !== w) return
            worker = Worker()
        }
        w.abandoned = true
        FileFramesStuck.mark(context)
        FilmFrames.update()
        DiagLog.i("wallpaper film file stuck ($what, ${android.os.SystemClock.elapsedRealtime() - started} ms); not read again until it returns or the TV restarts")
        // Its retriever goes once the call stuck on it returns, if it ever does; what queued behind
        // it returns null at once. Returned, it was only slow (a slow network, a busy TV), not the
        // media server jammed (TCL MT5879, where it never returns): the file may be read again.
        // Kept for the whole boot, one slow frame took the plate's frosted glass for days
        // (Xiaomi MiTV-MFTR0, 2026-11-01).
        runCatching {
            w.executor.execute {
                w.close()
                FileFramesStuck.clear(context)
                DiagLog.i("wallpaper film file returned after ${android.os.SystemClock.elapsedRealtime() - started} ms; read again")
                android.os.Handler(android.os.Looper.getMainLooper()).post { FilmFrames.update() }
            }
            w.executor.shutdown()
        }
    }

    /** Lets the file go; the next frame opens it again. */
    fun close() {
        val w = worker
        runCatching { w.executor.execute { w.close() } }
        runCatching { w.executor.shutdown() }
    }

    /** The film's file not opened either way, this many times in a row. */
    @Volatile private var openFailures = 0

    /**
     * Neither way opens the file, twice running, while the film itself plays from it: the retriever
     * will not read it here. TCL sugarcane (MStar m7221, Android 8.0) refused both with a
     * RuntimeException at every stop, each try 0.2-7.6 s of the TV's time, and the picture fell
     * back to the last one every time (issue #1456). For the rest of the process the frames are
     * read and decoded in the app instead, as where the file is shut (fileFramesShut).
     */
    private fun openFailed() {
        if (++openFailures < 2 || FilmFrames.retrieverRefused) return
        FilmFrames.refuseRetriever()
        DiagLog.i("wallpaper film file: the retriever opened it neither way, twice running; frames decoded in the app from now on")
    }

    private fun open(url: String, ranged: Boolean): MediaMetadataRetriever? {
        val mmr = MediaMetadataRetriever()
        return try {
            if (ranged && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) mmr.setDataSource(RangedHttpSource(url))
            else mmr.setDataSource(url, emptyMap())
            mmr
        } catch (e: Exception) {
            DiagLog.i("wallpaper film file not opened${if (ranged) " through the app" else ""}: ${e.javaClass.simpleName}")
            runCatching { mmr.release() }
            null
        }
    }
}

/**
 * Pictures of a screensaver in another format than the wallpaper's film (Dolby Vision chosen), so
 * Home comes back on what the screensaver showed (issue #1238): the frame it starts on, made a few
 * seconds ahead where its start is known ([prepareAhead]), else as it starts; then every
 * SAVER_PICTURE_EVERY_MS one a little ahead of where it is. Kept in memory with their glass made,
 * so the nearest becomes the picture at once (Wallpapers.applyLiveFrame), and the film goes on
 * from that frame's own moment. Decoded in the app on every TV: by software, off the video path
 * the screensaver's Dolby Vision decoder holds (Xiaomi MiTV-MFTR0 has one).
 */

private const val DECODE_TIMEOUT_MS = 10_000L

/**
 * What this TV allows for the film's frames, kept across starts: a PixelCopy found slow stays slow
 * on the same firmware, so the next start neither tries it (another 0.6-1.7 s held, TCL MT5879) nor
 * shows the frosted glass of an old frame meanwhile. Sets [Wallpapers.filmGlassless].
 */
private object FilmFrames {
    @Volatile private var app: android.content.Context? = null

    fun load(context: android.content.Context) {
        if (app != null) return
        val c = context.applicationContext
        app = c
        val prefs = prefs(c)
        if (prefs.getString(SLOW_KEY, null) == Build.FINGERPRINT) {
            copySlow = true
            pixelCopy = false
        }
        // A copy was under way when the last process ended: it died in the copy itself.
        if (prefs.getString(COPYING_KEY, null) == Build.FINGERPRINT) {
            prefs.edit().remove(COPYING_KEY).putString(CRASHED_KEY, Build.FINGERPRINT).commit()
            DiagLog.i("wallpaper frame copy: the last process ended inside a copy; not copied again on this firmware")
        }
        if (prefs.getString(CRASHED_KEY, null) == Build.FINGERPRINT) {
            copyCrashed = true
            pixelCopy = false
        }
        val forced = DiagLog.filmInApp(c)
        inAppOnly = forced ?: amlogicDecoder(c)
        if (inAppOnly) {
            pixelCopy = false
            DiagLog.i("wallpaper film: frames decoded in the app only, no copies and no retriever (${if (forced != null) "film_in_app set" else "Amlogic's video decoder"})")
        }
        update()
    }

    /**
     * Whether the film's frames are only ever decoded in the app (FilmKeyFrame): never copied off
     * the screen (PixelCopy) nor read by the media server's retriever. Where the video decoder is
     * Amlogic's: on Redmi A85 Pro (MiTV-ASTR0, Android 11, issues #1485 #1517) and Hisense VIDAA_TV
     * T963D4 (Android 11, issue #1759) every copy of the film read black, a retriever frame took
     * 10-22 s while the film played (ACodec omxError 0x90000001), SurfaceFlinger timed out taking
     * Aerial's frames ("DequeueBuffer time out"), and Home froze: the focus stayed put with keys
     * arriving. Only with Full effects, which take a frame for the glass every few seconds; with
     * Smooth, which take none while the film moves, it did not. Set by film_in_app over ADB too.
     */
    @Volatile var inAppOnly = false
        private set

    /**
     * Whether the TV's media codecs list Amlogic's hardware decoders (OMX.amlogic.* before Codec2,
     * c2.amlogic.* after), read from the codec lists once per firmware: not by MediaCodecList,
     * which asks the media server and so could wait on it from wherever this is first asked.
     */
    private fun amlogicDecoder(context: android.content.Context): Boolean {
        val prefs = prefs(context)
        val known = prefs.getString(AMLOGIC_KEY, null)
        if (known?.substringBeforeLast('|') == Build.FINGERPRINT) return known.endsWith("|true")
        val dirs = listOf("/vendor/etc", "/odm/etc", "/system/etc", "/system/vendor/etc")
        val lists = dirs.flatMap { dir ->
            runCatching { java.io.File(dir).listFiles { f -> f.name.startsWith("media_codecs") && f.name.endsWith(".xml") }?.toList() }.getOrNull().orEmpty()
        }
        val found = lists.any { list -> runCatching { containsAscii(list, "OMX.amlogic.") || containsAscii(list, "c2.amlogic.") }.getOrDefault(false) }
        prefs.edit().putString(AMLOGIC_KEY, "${Build.FINGERPRINT}|$found").apply()
        DiagLog.i("wallpaper film: ${lists.size} codec lists read, Amlogic's decoder $found")
        return found
    }

    /**
     * Whether a PixelCopy of the film ended this process on this firmware: Hisense VIDAA_TV MTK9632
     * (m7332, Android 9) crashes in its own YUV detiling (libstagefrighthw_yuv.so, SIGSEGV on the
     * render thread) copying the film, after one copy that came back green; Aerial died every 30 s
     * and Android put its guard's restart off for 4 hours (issue #1447). A native crash cannot be
     * caught, so each copy is marked on disk while under way ([copyStarting]), and a mark found by
     * the next process means it died there.
     */
    @Volatile var copyCrashed = false
        private set

    /** Whether the media server's retriever has opened the film's file neither way (FrameReader.openFailed), in this process. */
    @Volatile var retrieverRefused = false
        private set

    fun refuseRetriever() {
        retrieverRefused = true
        android.os.Handler(android.os.Looper.getMainLooper()).post { update() }
    }

    /** Before a copy: written at once, as the process may not live to write anything after it. */
    fun copyStarting() {
        app?.let { prefs(it).edit().putString(COPYING_KEY, Build.FINGERPRINT).commit() }
    }

    fun copyEnded() {
        app?.let { prefs(it).edit().remove(COPYING_KEY).apply() }
    }

    fun copyWasSlow() {
        copySlow = true
        app?.let { prefs(it).edit().putString(SLOW_KEY, Build.FINGERPRINT).apply() }
        update()
    }

    fun update() {
        val c = app ?: return
        Wallpapers.filmGlassless = fileFramesShut(c)
    }

    /**
     * Whether the media server reads MP4 with TCL's own extractor (TclMPEG4Extractor, built into
     * libmp4extractor.so on TCL MT5879), whose frames never came back and jammed it (FrameReader).
     * Only there does a slow PixelCopy shut the film's file out as well. Elsewhere the file stands
     * in for the slow copy: Xiaomi MiTV-MFFU1 copies a 4K film in 0.7 s, sometimes green, and
     * decodes its key frames from the file in 2-3 s; shut out with the copy, its plate and panels
     * lost their frosted glass the day it first played 4K (2026-11-01). Read once per firmware;
     * an extractor that cannot be read counts as TCL's.
     */
    fun tclExtractor(context: android.content.Context): Boolean {
        tcl?.let { return it }
        val prefs = prefs(context)
        val known = prefs.getString(TCL_KEY, null)
        val found = if (known?.substringBeforeLast('|') == Build.FINGERPRINT) known.endsWith("|true") else {
            val dirs = listOf("/apex/com.android.media/lib64", "/apex/com.android.media/lib", "/system/lib64", "/system/lib")
            // Extractors are plugins of their own from Android 9; before, they are built into
            // libstagefright. Looked for only in the plugins, Android 6-8 found none and counted
            // as TCL's, and a LeTV X4-55 (Android 6) read "no MP4 extractor found" (issue #1444).
            val name = if (Build.VERSION.SDK_INT >= 28) "extractors/libmp4extractor.so" else "libstagefright.so"
            val libs = dirs.map { java.io.File("$it/$name") }.filter { it.exists() }
            val tclFound = libs.isEmpty() || libs.any { lib -> runCatching { containsAscii(lib, "TclMPEG4Extractor") }.getOrDefault(true) }
            prefs.edit().putString(TCL_KEY, "${Build.FINGERPRINT}|$tclFound").apply()
            DiagLog.i("wallpaper film file: ${libs.joinToString { it.path }.ifEmpty { "no MP4 extractor found" }}, TCL's extractor $tclFound")
            tclFound
        }
        tcl = found
        return found
    }

    @Volatile private var tcl: Boolean? = null

    private fun prefs(context: android.content.Context) = context.getSharedPreferences("wallpaper_frames", android.content.Context.MODE_PRIVATE)
    // A new key: "copy_slow" also took slow copies that read black (captureOnce), so each TV tries
    // PixelCopy once more. Where it is truly slow (TCL MT5879) that is one more held copy, then kept.
    private const val SLOW_KEY = "copy_slow_read"
    private const val COPYING_KEY = "copy_under_way"
    private const val CRASHED_KEY = "copy_crashed"
    // A new key: before 1.94 Android 6-8 were read in the wrong place and kept as TCL's.
    private const val TCL_KEY = "tcl_extractor_lib"
    private const val AMLOGIC_KEY = "amlogic_decoder"
}

/**
 * Whether the film's file is not read here: frames are decoded in the app only (FilmFrames.inAppOnly),
 * PixelCopy reads the film but slowly on a TV whose media server would jam on the file
 * (FilmFrames.tclExtractor), or a frame of it has stuck since the TV started (FileFramesStuck). The plate and panels then go without the film's frames
 * (Wallpapers.filmGlassless).
 */
private fun fileFramesShut(context: android.content.Context): Boolean {
    // The platform retriever cannot use the app's Apple TLS connection on Android 5 and 6.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return true
    FilmFrames.load(context)
    return FilmFrames.inAppOnly || (copySlow && FilmFrames.tclExtractor(context)) || FileFramesStuck.now(context) || FilmFrames.retrieverRefused
}

/** Whether [file] holds the ASCII text [text], read in pieces. */
private fun containsAscii(file: java.io.File, text: String): Boolean {
    val needle = text.toByteArray(Charsets.US_ASCII)
    val buffer = ByteArray(64 * 1024 + needle.size)
    file.inputStream().use { input ->
        var kept = 0
        while (true) {
            val read = input.read(buffer, kept, buffer.size - kept)
            if (read <= 0) return false
            val end = kept + read
            outer@ for (i in 0..end - needle.size) {
                for (j in needle.indices) if (buffer[i + j] != needle[j]) continue@outer
                return true
            }
            kept = minOf(needle.size - 1, end)
            System.arraycopy(buffer, end - kept, buffer, 0, kept)
        }
    }
}

/**
 * Whether a frame of the film's file has stuck since the TV started (see FrameReader): the media
 * server stays stuck until then, and every frame asked of it adds a thread to the stuck ones. Kept
 * on disk, so Home started again in the same boot does not ask.
 */
private object FileFramesStuck {
    @Volatile private var stuck: Boolean? = null

    /**
     * A mark from before 1.77 (versionCode 99) is not taken: those versions never cleared one when
     * the call came back, and an update over them kept the plate without frosted glass until the
     * TV restarted (Xiaomi MiTV-MFTR0, 2.8 days up, issue #1140). TCL MT5879, where the call never
     * comes back, has a slow PixelCopy noted as well, which keeps the file out by itself.
     *
     * A mark left by an earlier process counts only where the media server parses MP4 with TCL's
     * extractor (FilmFrames.tclExtractor), the one known to stay jammed until the TV restarts.
     * Elsewhere a slow call comes back in the end, but the process that waited for it may be gone
     * first (updated, killed) and its mark then held for the rest of the boot: Xiaomi MiTV-MFTR0,
     * 2 days up, 1.81 installed that morning, had no frosted plate, top right buttons or panels over
     * the film (2026-11-03, file_stuck=true with no stuck call in that process).
     */
    fun now(context: android.content.Context): Boolean = stuck ?: run {
        val prefs = prefs(context)
        val marked = prefs.getLong(KEY, Long.MIN_VALUE) == bootId(context) &&
            prefs.getInt(KEY_VERSION, 0) >= MARKS_CLEARED_SINCE
        if (marked && !FilmFrames.tclExtractor(context)) {
            prefs.edit().remove(KEY).apply()
            DiagLog.i("wallpaper film file: a stuck mark from an earlier process dropped; read again")
            false
        } else marked
    }.also { stuck = it }

    fun mark(context: android.content.Context) {
        stuck = true
        prefs(context).edit().putLong(KEY, bootId(context)).putInt(KEY_VERSION, com.csc.mitv.BuildConfig.VERSION_CODE).apply()
    }

    /** The stuck call came back: the media server is not jammed. */
    fun clear(context: android.content.Context) {
        stuck = false
        prefs(context).edit().remove(KEY).apply()
    }

    /** The boot count where the TV keeps one (Android 7.0+), else the minute the TV started. */
    private fun bootId(context: android.content.Context): Long {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val count = android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
            if (count >= 0) return count.toLong()
        }
        return -(System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()) / 60_000L
    }

    private fun prefs(context: android.content.Context) = context.getSharedPreferences("wallpaper_frames", android.content.Context.MODE_PRIVATE)
    private const val KEY = "stuck_boot"
    private const val KEY_VERSION = "stuck_version"
    private const val MARKS_CLEARED_SINCE = 99
}

/**
 * A film file read over HTTP by the app, for a retriever that will not open the address itself:
 * fixed blocks fetched with Range requests, the last few kept, as the retriever goes back and forth
 * between the index and the stretch it decodes.
 */
@androidx.annotation.RequiresApi(Build.VERSION_CODES.M)
private class RangedHttpSource(private val url: String) : android.media.MediaDataSource() {
    private val blocks = object : LinkedHashMap<Long, ByteArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = size > MAX_BLOCKS
    }
    private val length: Long = fetch(0).let { (first, total) -> blocks[0] = first; total }

    override fun getSize(): Long = length

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= length) return -1
        var done = 0
        while (done < size && position + done < length) {
            val at = position + done
            val index = at / BLOCK
            val block = blocks[index] ?: fetch(index).first.also { blocks[index] = it }
            val from = (at - index * BLOCK).toInt()
            if (from >= block.size) break
            val n = minOf(size - done, block.size - from)
            System.arraycopy(block, from, buffer, offset + done, n)
            done += n
        }
        return if (done == 0) -1 else done
    }

    @Synchronized
    override fun close() = blocks.clear()

    /** Block [index], and the file's whole length from the Content-Range header. */
    private fun fetch(index: Long): Pair<ByteArray, Long> {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        try {
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            c.setRequestProperty("Range", "bytes=${index * BLOCK}-${(index + 1) * BLOCK - 1}")
            if (c.responseCode != 206) throw java.io.IOException("HTTP ${c.responseCode}")
            val total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                ?: throw java.io.IOException("no length")
            return c.inputStream.use { it.readBytes() } to total
        } finally {
            c.disconnect()
        }
    }

    private companion object {
        const val BLOCK = 512 * 1024L
        const val MAX_BLOCKS = 12
    }
}

/**
 * Why a copied frame is not the film, or null if it looks like one: black; one flat colour; or
 * green, which is what video with its colour planes left at zero reads as: red and blue clip to 0,
 * except that red comes back in the brightest parts (Y above 180), which a test for red under 12
 * missed on bright films. Leaves and grass stay well short of 60 between green and the others.
 */
internal fun unreadable(b: Bitmap): String? {
    var lit = 0
    var green = 0
    var lo = 255
    var hi = 0
    for (y in 1..8) for (x in 1..8) {
        val c = b.getPixel(b.width * x / 9, b.height * y / 9)
        val r = c shr 16 and 0xFF
        val g = c shr 8 and 0xFF
        val bl = c and 0xFF
        if (r + g + bl > 24) lit++
        if (r < 48 && bl < 24 && g > r + 60 && g > bl + 60) green++
        val luma = (r * 3 + g * 6 + bl) / 10
        lo = minOf(lo, luma)
        hi = maxOf(hi, luma)
    }
    return when {
        lit < 3 -> "black"
        green > 32 -> "green"
        hi - lo < 6 -> "flat"
        else -> null
    }
}
