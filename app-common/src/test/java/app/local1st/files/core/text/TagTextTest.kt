package app.local1st.files.core.text

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class TagTextTest {

    private fun readBack(tags: List<String>, charset: String, vararg reader: Locale) =
        decodeTags(tags.map { it.toByteArray(charset(charset)) }, reader.toList())

    private val english = Locale.US
    private val chinese = Locale.SIMPLIFIED_CHINESE
    private val russian = Locale.forLanguageTag("ru")
    private val polish = Locale.forLanguageTag("pl")

    @Test
    fun utf8IsReadAsThat() {
        val tags = listOf("七里香", "Café", "Мумий Тролль", "plain")
        for (reader in listOf(english, chinese, Locale.JAPAN, russian)) assertEquals(tags, readBack(tags, "UTF-8", reader))
    }

    @Test
    fun chineseTagsAreReadByEverybody() {
        val tags = listOf("晴天", "周杰伦", "叶惠美")
        for (reader in listOf(english, chinese, Locale.GERMANY)) assertEquals(tags, readBack(tags, "GBK", reader))
        // Mixed with Latin letters, and with an album that is all of those.
        val mixed = listOf("Love Story 爱情故事", "S.H.E", "Super Star")
        assertEquals(mixed, readBack(mixed, "GBK", english))
    }

    @Test
    fun theReadersOwnCodePageComesFirst() {
        val japanese = listOf("さくら（独唱）", "森山直太朗")
        assertEquals(japanese, readBack(japanese, "Shift_JIS", Locale.JAPAN))
        val korean = listOf("강남스타일", "싸이")
        assertEquals(korean, readBack(korean, "EUC-KR", Locale.KOREA))
        val cyrillic = listOf("Группа крови", "Кино")
        assertEquals(cyrillic, readBack(cyrillic, "windows-1251", russian))
        val traditional = listOf("月亮代表我的心", "鄧麗君")
        assertEquals(traditional, readBack(traditional, "Big5", Locale.TRADITIONAL_CHINESE))
        val central = listOf("Będę", "Łódź")
        assertEquals(central, readBack(central, "windows-1250", polish))
    }

    @Test
    fun accentsStayAccentsWhoeverReads() {
        val readers = listOf(english, chinese, Locale.JAPAN, Locale.KOREA, russian, Locale.FRANCE, Locale.GERMANY) +
            listOf("th", "ar", "zh-Hant-TW").map(Locale::forLanguageTag)
        for (
            tags in listOf(
                listOf("Jóga", "Björk", "Homogénic"),
                // Two in a row, which make a character each in GBK.
                listOf("Größenwahn", "Die große Liebe"),
                listOf("Jäätelöä", "Pää kii"),
                listOf("Créée", "À la vie"),
                // And a word of two, beside one that could be nothing else.
                listOf("Þú og ég"),
                // A quotation mark takes the next letter along in Shift_JIS.
                listOf("Don’t Stop", "Guns N’ Roses"),
                listOf("Motörhead’s Best – Live…"),
                listOf("“Été indien”", "L’été"),
                // Signs that are letters in the code pages of Japanese and Thai.
                listOf("© 2024 John Smith"),
                listOf("©John Smith® 20°"),
                listOf("¿Qué pasa?", "«Voilà»"),
            )
        ) {
            for (reader in readers) assertEquals("$reader", tags, readBack(tags, "windows-1252", reader))
        }
    }

    @Test
    fun shortWordsOfOtherScriptsAreNotTakenForAccents() {
        assertEquals(listOf("爱"), readBack(listOf("爱"), "GBK", english))
        assertEquals(listOf("朱镕基", "Jay周"), readBack(listOf("朱镕基", "Jay周"), "GBK", chinese))
        assertEquals(listOf("Я и ты", "В лесу"), readBack(listOf("Я и ты", "В лесу"), "windows-1251", russian))
        assertEquals(listOf("鄧麗君"), readBack(listOf("鄧麗君"), "Big5", Locale.TRADITIONAL_CHINESE))
        assertEquals(listOf("東京", "大"), readBack(listOf("東京", "大"), "Shift_JIS", Locale.JAPAN))
        assertEquals(listOf("봄"), readBack(listOf("봄"), "EUC-KR", Locale.KOREA))
        // Accents of their own are no mark of the West.
        assertEquals(listOf("Miłość", "Będę"), readBack(listOf("Miłość", "Będę"), "windows-1250", polish))
        val turkish = Locale.forLanguageTag("tr")
        assertEquals(listOf("Işığım", "Barış Manço"), readBack(listOf("Işığım", "Barış Manço"), "windows-1254", turkish))
    }

    @Test
    fun nothingIsLostWhenNothingFits() {
        // A lead byte with nothing after it is an error in all of the double-byte code pages.
        val odd = byteArrayOf(0x41, 0xC4.toByte(), 0xFF.toByte())
        assertEquals(3, decodeTags(listOf(odd), listOf(Locale.KOREA)).single().length)
        assertEquals(listOf(""), decodeTags(listOf(ByteArray(0)), listOf(english)))
        assertEquals(emptyList<String>(), decodeTags(emptyList(), listOf(english)))
    }
}
