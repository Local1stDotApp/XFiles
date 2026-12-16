package app.local1st.files.core.media

import java.time.LocalDateTime
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class MediaTextTest {

    private val locale = Locale.getDefault()

    @Before
    fun inEnglish() = Locale.setDefault(Locale.US)

    @After
    fun restoreLocale() = Locale.setDefault(locale)

    @Test
    fun exposureTimesAreFractionsAsOnADial() {
        assertEquals("1/120 s", exposureTime(1 / 120.0))
        assertEquals("1/120 s", exposureTime(0.008341))
        assertEquals("1/8000 s", exposureTime(0.000125))
        assertEquals("1/4 s", exposureTime(0.25))
        assertEquals("1/3 s", exposureTime(1 / 3.0))
        assertEquals("1/2 s", exposureTime(0.5))
        // Neither of these is one over anything.
        assertEquals("0.4 s", exposureTime(0.4))
        assertEquals("0.8 s", exposureTime(0.8))
        assertEquals("1 s", exposureTime(1.0))
        assertEquals("2.5 s", exposureTime(2.5))
        assertEquals("30 s", exposureTime(30.0))
        Locale.setDefault(Locale.GERMANY)
        assertEquals("2,5 s", exposureTime(2.5))
    }

    @Test
    fun exposureBiasHasASignUnlessThereIsNone() {
        assertEquals("+0.3 EV", exposureBias(1 / 3.0))
        assertEquals("−0.7 EV", exposureBias(-2 / 3.0))
        assertEquals("+1 EV", exposureBias(1.0))
        assertEquals("0 EV", exposureBias(0.0))
        assertEquals("0 EV", exposureBias(-0.01))
    }

    @Test
    fun sizesAndRates() {
        assertEquals("12 MP", megapixels(4000, 3000))
        assertEquals("2.1 MP", megapixels(1920, 1080))
        assertEquals("200 MP", megapixels(16320, 12240))
        assertNull(megapixels(200, 200))
        assertEquals("320 kbps", bitRate(320_000))
        assertEquals("8.2 Mbps", bitRate(8_212_345))
        assertEquals("64 kbps", bitRate(63_999))
    }

    @Test
    fun cameraClocks() {
        val taken = LocalDateTime.of(2026, 12, 1, 14, 3, 22)
        assertEquals(taken, clockTime("2026:12:01 14:03:22"))
        assertEquals(taken, clockTime("2026-12-01T14:03:22+0800"))
        assertNull(clockTime("0000:00:00 00:00:00"))
        assertNull(clockTime("    :  :     :  :  "))
        assertNull(clockTime("2026:13:45 25:61:00"))
        assertNull(clockTime(""))
    }

    @Test
    fun aBrandIsNamedOnce() {
        assertEquals("Canon EOS R6", deviceName("Canon", "Canon EOS R6"))
        assertEquals("NIKON D850", deviceName("NIKON CORPORATION", "NIKON D850"))
        assertEquals("Google Pixel 10 Pro", deviceName("Google", "Pixel 10 Pro"))
        assertEquals("samsung SM-S918B", deviceName("samsung", "SM-S918B"))
        assertEquals("iPhone 17", deviceName(null, "iPhone 17"))
        assertEquals("Apple", deviceName("Apple", null))
        assertNull(deviceName(null, null))
    }

    @Test
    fun places() {
        assertEquals("48.85837, 2.29448", geoPoint(48.8583701, 2.2944813, 35.0)!!.text())
        Locale.setDefault(Locale.GERMANY)
        assertEquals("-33.85678, 151.21530", geoPoint(-33.8567844, 151.2152967, null)!!.text())
        // Taken out of the file, and never in it.
        assertNull(geoPoint(0.0, 0.0, null))
        assertNull(geoPoint(Double.NaN, 2.0, null))
        assertNull(geoPoint(91.0, 2.0, null))
        assertEquals(GeoPoint(31.2304, 121.4737, 10.0), geoPoint("+31.2304+121.4737+010.000/"))
        assertEquals(GeoPoint(-33.8568, 151.2153, null), geoPoint("-33.8568+151.2153/"))
        assertNull(geoPoint("somewhere"))
    }

    @Test
    fun aPictureIsCalledWhatItIs() {
        assertEquals("image/webp", actualImageType("image/jpeg", "image/webp"))
        assertEquals("image/jpeg", actualImageType(null, "image/jpeg"))
        assertEquals("image/png", actualImageType("image/png", null))
        // Other words for the same, and what Android has names of its own for.
        assertEquals("image/jpg", actualImageType("image/jpg", "image/jpeg"))
        assertEquals("image/heic", actualImageType("image/heic", "image/heif"))
        assertEquals("image/x-adobe-dng", actualImageType("image/x-adobe-dng", "image/x-sony-arw"))
    }

    @Test
    fun codecsGoByTheirCommonNames() {
        assertEquals("H.264", codecName("video/avc", "avc1.640028"))
        assertEquals("AAC", codecName("audio/mp4a-latm", "mp4a.40.2"))
        assertEquals("HE-AAC", codecName("audio/mp4a-latm", "mp4a.40.5"))
        assertEquals("AAC", codecName("audio/mp4a-latm", null))
        // One that nobody told it of.
        assertEquals("MHM1", codecName("audio/mhm1", null))
        assertEquals("MP42", codecName("video/mp42", null))
    }

    @Test
    fun colorSpacesAreShort() {
        assertEquals("sRGB", colorSpaceName("sRGB IEC61966-2.1"))
        assertEquals("Display P3", colorSpaceName("Display P3"))
        assertEquals("BT.2020", colorSpaceName("Rec. ITU-R BT.2020-1"))
        assertNull(colorSpaceName("Unknown"))
    }

    @Test
    fun exifTextEndsAtItsMark() {
        val reader = listOf(Locale.US)
        assertEquals("Lightroom 14", tagText("Lightroom 14\u0000\u0000junk".toByteArray(), reader))
        assertEquals("北京", tagText("北京\u0000".toByteArray(), reader))
        assertEquals("北京", tagText("北京\u0000".toByteArray(charset("GB18030")), reader))
        assertNull(tagText("      \u0000".toByteArray(), reader))
        assertNull(tagText("----\u0000".toByteArray(), reader))
        assertNull(tagText(ByteArray(0), reader))
    }

    @Test
    fun onlyTextThatCanBeLatin1IsReadAgain() {
        fun misread(text: String, charset: String) = String(text.toByteArray(charset(charset)), Charsets.ISO_8859_1)
        val reader = listOf(Locale.US)
        assertEquals(
            listOf("七里香", "周杰伦", "", "Pop"),
            latin1Mended(listOf(misread("七里香", "GBK"), misread("周杰伦", "GBK"), "", "Pop"), reader),
        )
        // One tag in Unicode does not stop the other from being mended, nor is it touched.
        assertEquals(listOf("七里香", "周杰伦"), latin1Mended(listOf("七里香", misread("周杰伦", "GBK")), reader))
        assertEquals(listOf("Café", "Björk"), latin1Mended(listOf("Café", "Björk"), reader))
        // It may have come in Unicode and be right already, so a Western name is nobody's but its own.
        val western = listOf("Señorita", "Très", "Mylène Farmer")
        for (tag in listOf("pl", "tr", "ru", "ja", "el")) {
            assertEquals(tag, western, latin1Mended(western, listOf(Locale.forLanguageTag(tag))))
        }
        // Except for the signs that Latin-1 does not have, and whoever wrote these thought it did.
        assertEquals(listOf("Don’t – Stop"), latin1Mended(listOf(misread("Don’t – Stop", "windows-1252")), reader))
        val polish = listOf(Locale.forLanguageTag("pl"))
        assertEquals(listOf("Miłość"), latin1Mended(listOf(misread("Miłość", "windows-1250")), polish))
    }

    @Test
    fun frameRatesAreMeasuredWhereTheFileDoesNotSay() {
        fun shownAt(rate: Double, count: Int = 100, round: Long = 1) =
            List(count) { (it * 1e6 / rate / round).toLong() * round + 7_000_000 }
        for (rate in listOf(24000 / 1001.0, 25.0, 30000 / 1001.0, 30.0, 60.0)) {
            // Exactly, and in the whole milliseconds that Matroska keeps.
            assertEquals(rate, frameRate(shownAt(rate))!!, 1e-9)
            assertEquals(rate, frameRate(shownAt(rate, round = 1000))!!, 0.04)
        }
        // Nobody's usual rate stays what it is.
        assertEquals(12.5, frameRate(shownAt(12.5))!!, 0.01)
        // As they are in a file: each group's last picture ahead of those that need it.
        val inFile = shownAt(25.0).chunked(4).flatMap { listOf(it.last()) + it.dropLast(1) }
        assertEquals(25.0, frameRate(inFile)!!, 1e-9)
        assertNull(frameRate(shownAt(25.0, count = 3)))
        assertNull(frameRate(List(50) { 0L }))
        assertNull(frameRate(emptyList()))
    }
}
