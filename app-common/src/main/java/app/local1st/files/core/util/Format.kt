package app.local1st.files.core.util

import java.text.DateFormat
import java.text.NumberFormat
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object Format {

    /**
     * The formatters for one locale and time zone. A browser row formats its date (and a file its
     * size) each time it is composed, and building a DateFormat costs about a millisecond on an
     * Android 9 phone: closing a folder brings half a screen of rows in within one frame. They
     * are not thread-safe, so each thread keeps its own.
     */
    private class Formatters(val locale: Locale, val zone: String, val builtAt: Long) {
        val dateTime: DateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale)
        val size: NumberFormat = NumberFormat.getNumberInstance(locale).apply { minimumFractionDigits = 0 }
        val count: NumberFormat = NumberFormat.getIntegerInstance(locale)
        val plain: NumberFormat = NumberFormat.getNumberInstance(locale).apply { isGroupingUsed = false }
    }

    private val cache = ThreadLocal<Formatters>()

    private const val KEEP_NANOS = 5_000_000_000L

    /**
     * This thread's formatters, built again when the default locale or time zone changes, and every
     * few seconds: a DateFormat takes the phone's 12 or 24-hour setting only as it is built.
     */
    private fun formatters(): Formatters {
        val locale = Locale.getDefault()
        val zone = TimeZone.getDefault().id
        val now = System.nanoTime()
        cache.get()?.let {
            if (it.locale == locale && it.zone == zone && now - it.builtAt < KEEP_NANOS) return it
        }
        return Formatters(locale, zone, now).also(cache::set)
    }

    fun bytes(bytes: Long): String {
        if (bytes < 0) return ""
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        val number = formatters().size.apply {
            maximumFractionDigits = if (value >= 100) 0 else 1
        }.format(value)
        return "$number ${units[unit]}"
    }

    fun dateTime(epochMillis: Long): String =
        if (epochMillis <= 0) "" else formatters().dateTime.format(Date(epochMillis))

    /** A time off a clock of which the zone is not known, such as a camera's: it shows as it stands. */
    fun dateTime(clockTime: LocalDateTime): String {
        val format = formatters().dateTime.clone() as DateFormat
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date(clockTime.toInstant(ZoneOffset.UTC).toEpochMilli()))
    }

    /** A count with the locale's digit grouping, e.g. 182,340. */
    fun count(n: Int): String = count(n.toLong())

    fun count(n: Long): String = formatters().count.format(n)

    /** A measurement such as 4000 or 2.5: no grouping, and no more than [decimals] digits after the point. */
    fun number(value: Double, decimals: Int): String =
        formatters().plain.apply { maximumFractionDigits = decimals }.format(value)

    /** Browser row subtitle: size or item count plus date. */
    fun details(vararg parts: String): String =
        parts.filter { it.isNotEmpty() }.joinToString(" · ")
}
