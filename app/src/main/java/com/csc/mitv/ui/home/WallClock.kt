package com.csc.mitv.ui.home

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * A calendar date with its epoch day, the two things the lunar table needs.
 *
 * java.time would have given both, but only through core library desugaring, and its desugared copy
 * was 12,490 classes: a third of this APK's dex. Everything here is a few lines of arithmetic on top
 * of [java.util.Calendar], so the desugared library is not needed at all.
 */
class CivilDate(val year: Int, val month: Int, val day: Int) : Comparable<CivilDate> {
    /** Days since 1970-01-01, as LocalDate.toEpochDay: negative before it, no time zone involved. */
    val epochDay: Long = daysFromCivil(year, month, day)

    override fun compareTo(other: CivilDate): Int = epochDay.compareTo(other.epochDay)

    override fun equals(other: Any?): Boolean =
        other is CivilDate && other.year == year && other.month == month && other.day == day

    override fun hashCode(): Int = (year * 372 + month * 31 + day)

    override fun toString(): String = "$year-$month-$day"

    companion object {
        /** Today, as the TV's own clock and time zone put it. */
        fun now(): CivilDate = of(Calendar.getInstance())

        fun of(calendar: Calendar): CivilDate =
            CivilDate(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1, calendar.get(Calendar.DAY_OF_MONTH))

        /**
         * Howard Hinnant's days_from_civil: the proleptic Gregorian day number, the same value
         * LocalDate.toEpochDay gives, without any calendar object.
         */
        private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
            val y = if (month <= 2) year - 1 else year
            val era = (if (y >= 0) y else y - 399) / 400
            val yoe = y - era * 400
            val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
            val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
            return era.toLong() * 146097L + doe - 719468L
        }
    }
}

/**
 * The time on the wall, read once a minute: every field the clock, the date line, the lunar date and
 * the weather need, taken together so one frame cannot straddle two minutes.
 */
class WallClock private constructor(
    val epochMillis: Long,
    val year: Int,
    /** 1-12, as a reader says it, not Calendar's 0-11. */
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
) {
    /** Today's date, for the date line and the lunar table. */
    val date: CivilDate = CivilDate(year, month, day)

    /** Minutes since midnight: what the clock redraws on. */
    val minuteOfDay: Int get() = hour * 60 + minute

    /** "h:mm" with no AM/PM, or "H:mm", as chosen in Personalize. */
    fun time(twelveHour: Boolean): String = if (twelveHour) {
        "${if (hour % 12 == 0) 12 else hour % 12}:${pad(minute)}"
    } else {
        "$hour:${pad(minute)}"
    }

    /** [epochMillis] through an ICU pattern, for the localized date. */
    fun format(pattern: String, locale: Locale): String =
        SimpleDateFormat(pattern, locale).format(Date(epochMillis))

    override fun equals(other: Any?): Boolean = other is WallClock && other.epochMillis == epochMillis

    override fun hashCode(): Int = epochMillis.hashCode()

    companion object {
        fun now(): WallClock = of(System.currentTimeMillis())

        fun of(epochMillis: Long): WallClock {
            val c = Calendar.getInstance()
            c.timeInMillis = epochMillis
            return WallClock(
                epochMillis,
                c.get(Calendar.YEAR),
                c.get(Calendar.MONTH) + 1,
                c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY),
                c.get(Calendar.MINUTE),
                c.get(Calendar.SECOND),
            )
        }
    }
}

/** Two digits, for the time's minutes. */
private fun pad(value: Int): String = if (value < 10) "0$value" else value.toString()