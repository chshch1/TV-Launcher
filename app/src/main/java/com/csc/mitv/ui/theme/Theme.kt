package com.csc.mitv.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.text.TextPaint
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.concurrent.thread

/**
 * Pixels per dp of Aerial's 960×540 design canvas on this screen: 2 for a 1080p UI, 4 for a TV
 * that draws its UI at 4K. Anything rasterized ahead of time (tile art, wallpapers) is sized from
 * this too, so it stays as sharp as the text drawn live.
 */
fun canvasDensity(metrics: android.util.DisplayMetrics): Float =
    minOf(metrics.widthPixels, metrics.heightPixels * 16 / 9) / 960f

/** tvOS dark appearance. Values follow Apple's system colors for the dark, elevated context. */
object Palette {
    val Background = Color(0xFF000000)
    val Label = Color(0xFFFFFFFF)
    val SecondaryLabel = Color(0x99EBEBF5)
    val TertiaryLabel = Color(0x4DEBEBF5)
    val Glass = Color(0xE6202022)
    val Fill = Color(0x2E787880)
    val FillStrong = Color(0x52787880)
    val Hairline = Color(0x1AFFFFFF)
    val Green = Color(0xFF30D158)
    val Orange = Color(0xFFFF9F0A)
    val Red = Color(0xFFFF453A)
    val Blue = Color(0xFF0A84FF)

    /** tvOS draws a focused control as a near-white plate with dark content. */
    val Focus = Color(0xFFF5F5F7)
    val OnFocus = Color(0xFF1D1D1F)
}

object Motion {
    /** Strong ease-out: entrances, anything that answers the user. */
    val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** On-screen movement between two resting places. */
    val EaseInOut = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    /** iOS sheet curve, for panels sliding in. */
    val Drawer = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
}

/** True when the TV's animator scale is 0 ("remove animations"). Motion collapses to fades. */
val LocalReducedMotion = staticCompositionLocalOf { false }

// The system font: the bundled Inter is gone. It is a variable font, which needs Android 8.0, and
// every TV this builds for runs Android 6 -- they were drawing the system font through the fallback
// below all along, so the file never reached the screen and only weighed down the APK.
val UiFont = FontFamily.SansSerif

// These TVs have two weights, regular and bold: the three or four steps of a webfont collapse onto
// them, and asking for 500 or 600 only hid that. Every set below picks one of these two.
private val UiRegular = FontWeight.Normal
private val UiBold = FontWeight.Bold

object Type {
    val Clock = TextStyle(
        fontFamily = UiFont, fontWeight = UiBold,
        fontSize = 104.sp, letterSpacing = (-0.04).em, color = Palette.Label,
    )
    /** Over and under the large clock: the date, and the weather. */
    val ClockDate = TextStyle(
        fontFamily = UiFont, fontWeight = UiBold,
        fontSize = 19.sp, letterSpacing = (-0.005).em, color = Palette.Label,
    )
    val ClockDetail = TextStyle(
        fontFamily = UiFont, fontWeight = UiBold,
        fontSize = 16.sp, color = Palette.Label,
    )
    /**
     * The smaller clocks (Home's small clock, Control Center, the screensaver). The big clock's
     * tight tracking made their digits run together at these sizes (#494), so they open it instead.
     * Size is set where used.
     */
    val SmallClock = TextStyle(
        fontFamily = UiFont, fontWeight = UiBold,
        letterSpacing = 0.05.em, color = Palette.Label,
    )
    val LargeTitle = TextStyle(
        fontFamily = UiFont, fontWeight = UiBold,
        fontSize = 26.sp, letterSpacing = (-0.015).em, color = Palette.Label,
    )
    val Title = TextStyle(
        fontFamily = UiFont, fontWeight = UiBold,
        fontSize = 19.sp, letterSpacing = (-0.01).em, color = Palette.Label,
    )
    val Headline = TextStyle(
        fontFamily = UiFont, fontWeight = UiBold,
        fontSize = 15.sp, letterSpacing = (-0.005).em, color = Palette.Label,
    )
    val Body = TextStyle(
        fontFamily = UiFont, fontWeight = UiRegular,
        fontSize = 14.sp, color = Palette.Label,
    )
    val Callout = TextStyle(
        fontFamily = UiFont, fontWeight = UiRegular,
        fontSize = 13.sp, color = Palette.SecondaryLabel,
    )
    val Caption = TextStyle(
        fontFamily = UiFont, fontWeight = UiRegular,
        fontSize = 11.sp, letterSpacing = 0.01.em, color = Palette.SecondaryLabel,
    )
}

/**
 * Loads the fonts Home needs on a background thread while the activity is still being created. The
 * expensive part is not the typeface but the fallback chain behind it: shaping a line of Chinese
 * pulls in the system's CJK fonts, which took 58 ms of the first frame on a cold start
 * (Xiaomi MiTV-MFTR0, release build, perfetto). Compose keeps resolved typefaces in a cache shared
 * by every resolver, and the system keeps the fonts it loaded, so the main thread finds them ready.
 * If the main thread gets there first it simply loads them itself, as before.
 */
object FontWarmup {
    @Volatile private var started = false

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        thread(name = "AerialFonts", priority = Thread.NORM_PRIORITY) {
            runCatching {
                val resolver = createFontFamilyResolver(app)
                // Shaping a line with Latin, digits and CJK loads the fallback fonts Home's names,
                // clock and weather need.
                val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 28f }
                for (weight in listOf(UiRegular, UiBold)) {
                    paint.typeface = resolver.resolve(UiFont, weight).value as? Typeface
                        ?: Typeface.DEFAULT
                    paint.measureText(SAMPLE)
                }
            }
        }
    }

    private const val SAMPLE = "MiTV 0123456789:° 设置天气相册应用"
}
