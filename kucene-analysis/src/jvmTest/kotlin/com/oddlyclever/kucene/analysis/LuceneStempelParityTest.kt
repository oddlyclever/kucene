package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.pl.PolishAnalyzer as LucenePolishAnalyzer
import org.apache.lucene.analysis.stempel.StempelStemmer as LuceneStempelStemmer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.egothor.stemmer.Diff as LuceneDiff
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneStempelParityTest {
    private fun loadLucenePolishTableBytes(): ByteArray =
        LucenePolishAnalyzer::class.java
            .getResourceAsStream(LucenePolishAnalyzer.DEFAULT_STEMMER_FILE)!!
            .use { it.readBytes() }

    private fun lucenePolishTokens(analyzer: LucenePolishAnalyzer, text: String): List<String> {
        val result = mutableListOf<String>()
        analyzer.tokenStream("f", text).use { ts ->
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
    fun polishStopWordsAndDiffMatchLucene106() {
        val luceneStops = LucenePolishAnalyzer.getDefaultStopSet()
            .map { String(it as CharArray) }
            .toSet()
        assertEquals(luceneStops, PolishStopWords)

        val lDiff = LuceneDiff()
        val kDiff = StempelDiff()
        val pairs = listOf(
            "samochodów" to "samochód",
            "książkami" to "książka",
            "universities" to "university",
            "biegać" to "bieg",
            "pisać" to "pisz",
            "domach" to "dom",
            "szkołami" to "szkoła",
            "abc" to "abc",
            "abc" to "xyz",
            "longerword" to "short",
            "short" to "muchlonger",
        )
        for ((a, b) in pairs) {
            assertEquals(lDiff.exec(a, b), kDiff.exec(a, b), "Diff mismatch for ($a, $b)")
        }
    }

    @Test
    fun stemmer20000AndPolishAnalyzerMatchLucene106Exactly() {
        val tableBytes = loadLucenePolishTableBytes()
        val kStemmer = StempelStemmer(tableBytes)
        val lStemmer = LuceneStempelStemmer(LucenePolishAnalyzer.getDefaultTable())

        val words = listOf(
            "dom", "domu", "domowi", "domem", "domach", "domami",
            "książka", "książki", "książce", "książkę", "książkami", "książkach",
            "samochód", "samochody", "samochodów", "samochodami",
            "polska", "polski", "polskiej", "polskim", "polskich",
            "wyszukiwarka", "wyszukiwarki", "wyszukiwania", "dokumenty", "dokumentów",
            "programowanie", "komputery", "komputerów", "komputerowych",
            "użytkownik", "użytkownicy", "użytkowników",
            "kot", "do", "za", "a", "nieznanesłowoxyz",
        )
        for (w in words) {
            assertEquals(lStemmer.stem(w)?.toString(), kStemmer.stem(w), "Stempel stem mismatch for '$w'")
        }

        val sentences = listOf(
            "Ala ma kota i trzy duże psy w ogrodzie.",
            "Nowoczesne wyszukiwarki internetowe indeksują miliardy dokumentów tekstowych.",
            "W Polsce językoznawstwo komputerowe rozwija się bardzo szybko oraz dynamicznie.",
            "Użytkownicy czytają książki, artykuły naukowe i raporty techniczne.",
        )
        LucenePolishAnalyzer().use { lAnalyzer ->
            val kAnalyzer = PolishAnalyzer(tableBytes)
            for (s in sentences) {
                assertEquals(
                    lucenePolishTokens(lAnalyzer, s),
                    kAnalyzer.tokenize("f", s).map { it.term },
                    "PolishAnalyzer mismatch for: $s",
                )
            }
        }

        val exclusions = CharArraySet(listOf("dokumentów", "ogrodzie"), false)
        LucenePolishAnalyzer(LucenePolishAnalyzer.getDefaultStopSet(), exclusions).use { lExcl ->
            val kExcl = PolishAnalyzer(tableBytes, stemExclusionSet = setOf("dokumentów", "ogrodzie"))
            val text = "Psy biegają w ogrodzie obok dokumentów technicznych."
            assertEquals(
                lucenePolishTokens(lExcl, text),
                kExcl.tokenize("f", text).map { it.term },
            )
        }
    }

    @Test
    fun compiledTableIsBinaryCompatibleWithLuceneStempel() {
        val lines = listOf(
            "testować testuje testuję testowali testowały",
            "indeks indeksy indeksów indeksami indeksach",
            "wyszukać wyszukuje wyszukują wyszukiwanie",
        )
        val compiledBytes = StempelTableCompiler.compile("-0M2LG", lines)
        val lTrie = LuceneStempelStemmer.load(ByteArrayInputStream(compiledBytes))
        val lStemmer = LuceneStempelStemmer(lTrie)
        val kStemmer = StempelStemmer(compiledBytes)

        for (w in listOf("testować", "testowali", "indeksów", "indeksami", "wyszukują", "wyszukiwanie", "unknown")) {
            assertEquals(lStemmer.stem(w)?.toString(), kStemmer.stem(w), "Compiled table mismatch for '$w'")
        }
    }
}
