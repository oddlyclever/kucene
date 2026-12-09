package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.snowball.SnowballFilter as LuceneSnowballFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneSnowballAll30ParityTest {
    private fun luceneSnowball(language: String, words: List<String>): List<String> {
        val joined = words.joinToString(" ")
        val tokenizer = WhitespaceTokenizer().apply { setReader(StringReader(joined)) }
        val result = ArrayList<String>(words.size)
        LuceneSnowballFilter(tokenizer, language).use { ts ->
            val attr = ts.addAttribute(CharTermAttribute::class.java)
            ts.reset()
            while (ts.incrementToken()) {
                result.add(attr.toString())
            }
            ts.end()
        }
        return result
    }

    @Test
    fun eightNewlyPortedSnowballLanguagesMatchLucene106Exactly() {
        val corpus = mapOf(
            "Italian" to listOf(
                "abbandonata", "abbandonate", "abbandonati", "abbandonato", "abbassamento",
                "abbastanza", "abbigliamento", "abbonamenti", "abbracci", "nazionali",
                "organizzazioni", "glieli", "glielo", "gliela", "gliele", "gliene",
                "portamelo", "dammelo", "facendolo", "amiamo", "amavano", "avrebbero",
                "felicità", "virtù", "città", "università", "giornali", "cani",
                "bambini", "ragazze", "casalingo", "casalinghi", "casalinghe", "c", "a", "",
            ),
            "Spanish" to listOf(
                "corriendo", "comiendo", "viviendo", "trabajando", "nacionalidades",
                "organizaciones", "ciudades", "felicidad", "amabilidad", "logísticamente",
                "rápidamente", "fácilmente", "comunicación", "información", "construcción",
                "dámelo", "dímelo", "habiéndolo", "estudiábamos", "pensarían", "quisieron",
                "árboles", "canciones", "corazones", "niños", "niñas", "pequeños",
                "haciendo", "dijeron", "fuimos", "hayamos", "tendremos", "verdadero", "y", "el",
            ),
            "Portuguese" to listOf(
                "nacionalidades", "organizações", "informações", "comunicações", "cidades",
                "felicidade", "amabilidade", "rapidamente", "facilmente", "correndo",
                "comendo", "vivendo", "trabalhando", "estudávamos", "pensariam",
                "fizeram", "disseram", "livros", "irmãos", "irmãs", "coração",
                "corações", "leões", "cães", "pães", "alemães", "capitães",
                "fazê-lo", "amá-la", "vendê-los", "comprá-las", "pequenos", "pequenas", "e", "o",
            ),
            "Yiddish" to listOf(
                "ביכער", "קינדער", "שענסטע", "ווערטער", "לידער", "הײַזער", "מענטשן",
                "שפּראַכן", "געשריבן", "געלערנט", "געמאַכט", "אַרבעטן", "לערנען",
                "גוטע", "גרויסע", "קלענערע", "פֿרײַנדלעך", "שענקייט", "ייִדישע",
                "פֿאַרשטיין", "זאָגן", "זאָגט", "געזאָגט", "באַקומען", "אונדזערע",
                "טאָג", "טעג", "יאָרן", "חבֿרים", "בלייבן", "און", "אַ",
            ),
            "Arabic" to listOf(
                "المكتبات", "والعلم", "يكتبون", "تكتبين", "مدارسهم", "جامعاتكم",
                "بالقلم", "للمدرسة", "كالأسد", "فالمعلمون", "ومعلمات", "الطالبات",
                "استخراج", "مستخرج", "استعمال", "معلومات", "تطبيقات", "برمجة",
                "المتصفح", "السيارات", "بيوتنا", "كتبها", "قلمهم", "مكتبة",
                "يلعبون", "سيكتبون", "لنكتب", "فليكتب", "اقرأ", "قرأوا",
                "الكتاب", "الكتب", "المدينة", "المدن", "في", "من",
            ),
            "Greek" to listOf(
                "ανθρωπος", "ανθρωπου", "ανθρωπων", "ανθρωπους", "ανθρωποι",
                "πολις", "πολεις", "πολεως", "πολεων", "γραμμα", "γραμματα", "γραμματων",
                "ελληνικα", "ελληνικος", "ελληνικη", "ελληνικο", "ελληνικων",
                "μεγαλος", "μεγαλη", "μεγαλο", "μεγαλοι", "μεγαλες", "μεγαλων",
                "γραφω", "γραφεις", "γραφει", "γραφουμε", "γραφετε", "γραφουν",
                "εγραψα", "γραμμενος", "αγαπη", "αγαπες", "αγαπων", "το", "και",
            ),
            "Hindi" to listOf(
                "किताब", "किताबें", "किताबों", "लड़का", "लड़के", "लड़कों",
                "लड़की", "लड़कियाँ", "लड़कियों", "जाना", "जाता", "जाती", "जाते",
                "जाएगा", "जाएगी", "जाएँगे", "आया", "आयी", "आए", "आऊँगा",
                "करना", "करता", "करती", "करते", "किया", "करकर", "बनाकर",
                "भारतीय", "नदियाँ", "नदियों", "महिलाएँ", "महिलाओं", "पेड़ों", "है", "मैं",
            ),
            "Indonesian" to listOf(
                "mempermainkan", "permainan", "bermain", "bermainlah", "mainkan",
                "memukul", "pemukul", "dipukul", "terpukul", "pukulan",
                "menyapu", "penyapuan", "menulis", "penulisan", "tulisan",
                "memperhatikan", "perhatian", "belajar", "pelajar", "pelajaran",
                "mengajar", "pengajar", "pengajaran", "pekerjaan", "bekerja",
                "kerjakan", "makanan", "dimakannya", "rumahku", "rumahmu",
                "rumahnya", "apakah", "tidaklah", "pun", "dan", "yang",
            ),
        )

        for ((lang, rawWords) in corpus) {
            val words = rawWords.filter { it.isNotEmpty() }
            val expected = luceneSnowball(lang, words)
            val actual = SnowballFilter(lang)
                .filter(WhitespaceAnalyzer.tokenize("f", words.joinToString(" ")))
                .map { it.term }
            assertEquals(expected.size, actual.size, "Token count mismatch for $lang")
            for (i in expected.indices) {
                assertEquals(expected[i], actual[i], "Snowball($lang) mismatch for '${words[i]}'")
            }
        }
    }

    @Test
    fun allThirtySupportedSnowballLanguagesMatchLucene106Sweep() {
        val perLanguage = mapOf(
            "Arabic" to listOf("المكتبات", "والعلم", "يكتبون", "مدارسهم"),
            "Armenian" to listOf("գրքեր", "տներ", "մարդիկ", "սիրել"),
            "Basque" to listOf("etxeak", "etxeetan", "liburuak", "mendietan"),
            "Catalan" to listOf("ciutats", "nacionalitats", "organitzacions", "treballant"),
            "Danish" to listOf("hundene", "skovene", "bøgerne", "arbejdede"),
            "Dutch" to listOf("lichamelijk", "kinderen", "huizen", "oppaassen"),
            "English" to listOf("generously", "communism", "skies", "dying"),
            "Estonian" to listOf("raamatud", "majades", "inimesed", "töötab"),
            "Finnish" to listOf("taloissa", "kirjoista", "koirien", "juoksemassa"),
            "French" to listOf("continua", "chevaux", "éducation", "simplement"),
            "German" to listOf("äpfel", "lehrerinnen", "häuser", "verständigung"),
            "Greek" to listOf("ανθρωπους", "πολεις", "γραμματων", "ελληνικα"),
            "Hindi" to listOf("किताबें", "लड़कों", "जाएगा", "करती"),
            "Hungarian" to listOf("házakban", "könyveket", "emberek", "barátok"),
            "Indonesian" to listOf("mempermainkan", "berlari", "pekerjaan", "makanan"),
            "Irish" to listOf("bhaile", "tithe", "leabhair", "mhóra"),
            "Italian" to listOf("nazionali", "giornali", "abbiamo", "città"),
            "Lithuanian" to listOf("knygos", "namuose", "žmonės", "dirbti"),
            "Nepali" to listOf("किताबहरू", "घरमा", "मानिसहरू", "गरेको"),
            "Norwegian" to listOf("hundene", "bøkene", "husene", "arbeidende"),
            "Porter" to listOf("caresses", "ponies", "relational", "hopping"),
            "Portuguese" to listOf("nacionalidades", "cidades", "fazendo", "corações"),
            "Romanian" to listOf("cărțile", "orașele", "oamenii", "lucrând"),
            "Russian" to listOf("бегать", "домами", "городах", "книгами"),
            "Serbian" to listOf("књигама", "градовима", "људима", "радити"),
            "Spanish" to listOf("corriendo", "nacional", "ciudades", "trabajar"),
            "Swedish" to listOf("jakten", "hundar", "böcker", "skogar"),
            "Tamil" to listOf("புத்தகங்கள்", "வீடுகள்", "மனிதர்கள்", "செய்தார்"),
            "Turkish" to listOf("kitaplar", "evlerden", "gözlerimiz", "geliyorlar"),
            "Yiddish" to listOf("ביכער", "קינדער", "שענסטע", "ווערטער"),
        )

        assertEquals(30, SnowballFilter.SUPPORTED_LANGUAGES.size)
        assertEquals(SnowballFilter.SUPPORTED_LANGUAGES, perLanguage.keys)

        for (lang in SnowballFilter.SUPPORTED_LANGUAGES) {
            val words = perLanguage.getValue(lang)
            val expected = luceneSnowball(lang, words)
            val actual = SnowballFilter(lang)
                .filter(WhitespaceAnalyzer.tokenize("f", words.joinToString(" ")))
                .map { it.term }
            assertEquals(expected, actual, "Sweep parity mismatch for Snowball($lang)")
        }
    }
}
