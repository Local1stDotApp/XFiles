package app.local1st.files.core.util

import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FormatTest {

    private val locale = Locale.getDefault()
    private val zone = TimeZone.getDefault()

    @After
    fun restoreDefaults() {
        Locale.setDefault(locale)
        TimeZone.setDefault(zone)
    }

    @Test
    fun detailsJoinsNonEmptyParts() {
        assertEquals("12 items · 2026/7/19", Format.details("12 items", "2026/7/19"))
        assertEquals("12 items", Format.details("12 items", ""))
        assertEquals("2026/7/19", Format.details("", "2026/7/19"))
        assertEquals("", Format.details("", ""))
        assertEquals("217 KB · 2026/7/19", Format.details("217 KB", "2026/7/19"))
    }

    @Test
    fun dateTimeFollowsTheDefaultLocaleAndTimeZone() {
        val at = 1_766_000_000_000L
        fun fresh() =
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault()).format(Date(at))
        Locale.setDefault(Locale.US)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        val utc = Format.dateTime(at)
        assertEquals(fresh(), utc)

        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        val tokyo = Format.dateTime(at)
        assertEquals(fresh(), tokyo)
        assertNotEquals(utc, tokyo)

        Locale.setDefault(Locale.GERMANY)
        assertEquals(fresh(), Format.dateTime(at))
        assertNotEquals(tokyo, Format.dateTime(at))
    }

    @Test
    fun bytesShowOneDecimalBelowAHundred() {
        Locale.setDefault(Locale.US)
        // One formatter writes them all: what one size sets must not show in the next.
        assertEquals("1.5 KB", Format.bytes(1536))
        assertEquals("150 KB", Format.bytes(150 * 1024 + 500))
        assertEquals("1.5 KB", Format.bytes(1536))
        assertEquals("2 MB", Format.bytes(2L * 1024 * 1024))

        Locale.setDefault(Locale.GERMANY)
        assertEquals("1,5 KB", Format.bytes(1536))
    }
}
