package com.csc.mitv.weather

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import kotlin.math.roundToInt

enum class WeatherKind { Clear, PartlyCloudy, Cloudy, Fog, Rain, Snow, Thunder }

/** [high] and [low] are today's, shown under the large clock; null in a reading saved by an older version. */
data class WeatherNow(
    val celsius: Int, val kind: WeatherKind, val day: Boolean, val high: Int? = null, val low: Int? = null,
    /** When it was read, in wall-clock millis. */
    val readAt: Long = 0L,
)

/**
 * The weather beside the home clock, from Open-Meteo: no key, reachable from China.
 *
 * This build is for one household, so the place is fixed: Cangzhou, Hebei. Nothing is guessed from
 * the network's public address (a guess behind a proxy puts the whole home in another province) and
 * nothing is set from the phone page, which is why the city list and its geocoding are gone.
 *
 * Fetched when Home comes to the front, at most once an hour, and on the same terms while Home stays
 * in front ([whileShown]); nothing runs while Aerial is in the back. Compose state, written on the
 * main thread only.
 */
object Weather {
    private const val TAG = "AerialWeather"
    private const val PREFS = "weather"
    private const val REFRESH_MS = 60 * 60 * 1000L
    /**
     * After a failed reading, doubled after each further failure up to [REFRESH_MS] (issue #1576:
     * a line that blocks Open-Meteo's address for a while, then lets it through).
     */
    private const val RETRY_MS = 3 * 60 * 1000L
    /** A reading older than this is shown with its age ([hoursOld]). */
    private const val STALE_MS = 3 * 60 * 60 * 1000L
    /** A reading older than this is not shown at all. */
    private const val SHOWN_MS = 12 * 60 * 60 * 1000L
    /** Stands for "no high or low" in the prefs. */
    private const val NONE = Int.MIN_VALUE

    /** Cangzhou, Hebei: the one place this build's weather is for. */
    private const val CITY = "沧州"
    private const val LAT = 38.3112f
    private const val LON = 116.8533f

    var now by mutableStateOf<WeatherNow?>(null); private set

    /** Where the weather is for, as a name to show: always [CITY] here. */
    var place by mutableStateOf<String?>(CITY); private set

    private lateinit var prefs: SharedPreferences
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false
    private var lastAttempt = 0L
    private var lastAttemptElapsed = Long.MIN_VALUE / 2
    private var job: Job? = null

    fun init(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val readAt = prefs.getLong("fetched_at", 0)
        if (System.currentTimeMillis() - readAt < SHOWN_MS) {
            val kind = runCatching { WeatherKind.valueOf(prefs.getString("kind", null) ?: "") }.getOrNull()
            if (kind != null) now = WeatherNow(
                prefs.getInt("celsius", 0), kind, prefs.getBoolean("day", true),
                high = prefs.getInt("high", NONE).takeIf { it != NONE },
                low = prefs.getInt("low", NONE).takeIf { it != NONE },
                readAt = readAt,
            )
        }
    }

    /**
     * The reading to show at [atMs], or null once it is over [SHOWN_MS] old. Up to that it stays,
     * with its age beside it past [STALE_MS] ([hoursOld]): a line that blocks Open-Meteo for a few
     * hours left the row blank, and a blank row read as broken (issue #1576, two reporters).
     */
    fun shown(atMs: Long): WeatherNow? = now?.takeIf { atMs - it.readAt < SHOWN_MS }

    /** Whole hours since [w] was read, once that is over [STALE_MS]; else null. */
    fun hoursOld(w: WeatherNow, atMs: Long): Int? =
        (atMs - w.readAt).takeIf { it >= STALE_MS }?.let { (it / (60 * 60 * 1000L)).toInt() }

    private var failed = false

    /** Failed readings in a row, for the retry's back-off. */
    private var failures = 0

    private fun retryMs(): Long = (RETRY_MS shl (failures - 1).coerceIn(0, 5)).coerceAtMost(REFRESH_MS)

    /** How long until [refreshIfStale] would fetch, at the earliest. */
    private fun dueInMs(): Long {
        if (lastAttemptElapsed < 0L) return 0L
        val since = android.os.SystemClock.elapsedRealtime() - lastAttemptElapsed
        return ((if (failed) retryMs() else REFRESH_MS) - since).coerceAtLeast(0L)
    }

    /** Like the daily photos: a failed reading is retried when the network connects (issue #129). */
    fun refreshIfStale(networkCameUp: Boolean = false) {
        if (!started) return
        if (job?.isActive == true) return
        val since = if (lastAttemptElapsed < 0L) REFRESH_MS else android.os.SystemClock.elapsedRealtime() - lastAttemptElapsed
        if (since >= REFRESH_MS || (failed && (networkCameUp || since >= retryMs()))) refresh()
    }

    private var ticker: Job? = null

    /**
     * Checks again whenever a reading falls due while Home stays in front. Home was only looked at as
     * it came to the front: left on Home or its screensaver, a TV whose reading had failed tried once
     * in 13 hours, and the old reading went off the screen after [STALE_MS] (issue #1576, TCL 65T8E
     * and MiTV-MFTR0, both on lines that blocked Open-Meteo for a while).
     */
    fun whileShown(shown: Boolean) {
        ticker?.cancel()
        ticker = null
        if (!shown || !started) return
        ticker = scope.launch {
            while (isActive) {
                delay(dueInMs() + 1_000L)
                job?.join()
                refreshIfStale()
            }
        }
    }

    private var lastResult = "none"

    /**
     * For the diagnostics report: weather gone after an update and back only once Aerial was
     * restarted, with nothing in the log (MiTV-MFTR0 1.86 -> 1.96 and Xiaomi TV 2, issue #1506).
     * No place name or coordinates: the report is posted in public.
     */
    fun diagnostics(): String {
        if (!started) return "not started in this process"
        fun ago(at: Long) = if (at == 0L) "never" else "${(System.currentTimeMillis() - at) / 60_000} min ago"
        return "shown=${shown(System.currentTimeMillis()) != null} place=$place; " +
            "read ${ago(prefs.getLong("fetched_at", 0))}; attempt ${ago(lastAttempt)}, result=$lastResult, " +
            "inFlight=${job?.isActive == true}"
    }

    private fun refresh() {
        lastAttempt = System.currentTimeMillis()
        lastAttemptElapsed = android.os.SystemClock.elapsedRealtime()
        lastResult = "pending"
        job?.cancel()
        job = scope.launch {
            var why: String? = null
            val reading = withContext(Dispatchers.IO) {
                runCatching { fetch() }.onFailure { Log.w(TAG, "weather unavailable", it); why = reasonOf(it) }.getOrNull()
            }
            failed = reading == null
            failures = if (reading == null) failures + 1 else 0
            lastResult = if (reading != null) "success" else "failed ($why)"
            if (reading != null) {
                Log.i(TAG, "weather read")
                val at = System.currentTimeMillis()
                now = reading.copy(readAt = at)
                prefs.edit {
                    putLong("fetched_at", at)
                    putInt("celsius", reading.celsius)
                    putString("kind", reading.kind.name)
                    putBoolean("day", reading.day)
                    putInt("high", reading.high ?: NONE)
                    putInt("low", reading.low ?: NONE)
                }
            }
        }
    }

    /**
     * Why a reading failed, for the diagnostics: the HTTP status or the exception's kind, never its
     * message, which can hold the URL and so the coordinates. Two 1.97 reports showed only
     * "failed" for hours while our TVs read the weather (issues #1538 #1548).
     */
    private fun reasonOf(e: Throwable): String = (e as? HttpStatus)?.message ?: e.javaClass.simpleName

    private class HttpStatus(code: Int) : java.io.IOException("HTTP $code")

    /** Off the main thread. */
    private fun fetch(): WeatherNow {
        val json = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=$LAT&longitude=$LON&current=temperature_2m,weather_code,is_day&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto"))
        val current = json.getJSONObject("current")
        val daily = json.optJSONObject("daily")
        fun today(key: String) = daily?.optJSONArray(key)?.optDouble(0)?.takeIf { !it.isNaN() }?.roundToInt()
        return WeatherNow(
            celsius = current.getDouble("temperature_2m").roundToInt(),
            kind = kindOf(current.getInt("weather_code")),
            day = current.optInt("is_day", 1) == 1,
            high = today("temperature_2m_max"),
            low = today("temperature_2m_min"),
        )
    }

    /** WMO weather interpretation codes, as Open-Meteo reports them. */
    private fun kindOf(code: Int): WeatherKind = when (code) {
        0 -> WeatherKind.Clear
        1, 2 -> WeatherKind.PartlyCloudy
        3 -> WeatherKind.Cloudy
        45, 48 -> WeatherKind.Fog
        in 71..77, 85, 86 -> WeatherKind.Snow
        in 95..99 -> WeatherKind.Thunder
        else -> WeatherKind.Rain // drizzle, rain and showers: 51..67, 80..82
    }

    /**
     * Android before 7.1 does not trust the Let's Encrypt root these hosts use; they answer the
     * same over plain HTTP (allowed for them in network_security_config.xml). A handshake that
     * never answers goes the same way: MiTV-MFTR0 on 1.98 timed out in the TLS handshake to
     * open-meteo for hours, while a PC on the same network read it in a second (issue #1576, also
     * #1555 #1487 #1538).
     */
    private fun get(url: String): String = try {
        read(url)
    } catch (e: IOException) {
        if (e !is SSLException && e !is SocketTimeoutException) throw e
        read(url.replaceFirst("https://", "http://"))
    }

    private fun read(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 10_000
        return try {
            val code = c.responseCode
            if (code !in 200..299) throw HttpStatus(code)
            c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_WEATHER_BYTES) error("weather response too large")
                    out.write(buf, 0, n)
                }
                out.toByteArray().decodeToString()
            }
        } finally {
            c.disconnect()
        }
    }

    private const val MAX_WEATHER_BYTES = 1024 * 1024
}
