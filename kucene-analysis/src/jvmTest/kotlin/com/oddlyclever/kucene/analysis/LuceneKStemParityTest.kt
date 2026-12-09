package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.en.KStemFilter as LuceneKStemFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneKStemParityTest {
    @Test
    fun kStemmerMatchesLucene106AcrossAllBranches() {
        val words = listOf(
            // Short, long, non-alpha, uppercase
            "a", "an", "to", "ab", "Abc", "123", "test1", "a".repeat(49), "a".repeat(50),
            // Exceptions & plurals
            "aide", "aides", "aided", "bathe", "bathes", "bathed", "cute", "suite", "suites",
            "calories", "babies", "tries", "crosses", "boxes", "buses", "famous", "status", "glasses",
            // Conflations & nationalities
            "aging", "matrices", "vertices", "indices", "axes", "italian", "italians", "american", "french",
            "chinese", "german", "japanese", "canadian", "brazilian", "australian", "mexican",
            // Past tense (-ied, -ed, doubled consonant, un- prefix, microcode)
            "died", "tried", "carried", "fled", "agreed", "hoped", "stopped", "backfilled",
            "planned", "microcoded", "united", "untied", "unrolled", "worked", "walking", "played",
            // Aspect (-ing)
            "hoping", "hopping", "microcoding", "fingerspelling", "bookselling", "footstamping",
            "Decoupling".lowercase(), "decoupling", "running", "swimming", "coding", "testing",
            // -ity, -ness, -ism, -ment, -ize, -ncy, -nce, -ble, -ic
            "capability", "visibility", "relativity", "formality", "immunity", "capacity", "complexity",
            "happiness", "sadness", "darkness", "awareness", "criticism", "tourism", "realism",
            "management", "government", "development", "agreement", "organization", "organizing",
            "realize", "realizing", "minimize", "efficiency", "elegancy", "adherence", "disappearance",
            "comfortable", "sensible", "compensable", "edible", "readable", "canonical", "canonic", "historic",
            // -ion (-ization, -ition, -ation, -ication, -ion)
            "standardization", "definition", "opposition", "elimination", "resignation", "creation",
            "amplification", "complication", "notification", "abstraction", "construction", "action",
            // -er, -or, -ier, -eer, -izer
            "organizer", "runner", "actor", "builder", "happier", "easier", "engineer", "pioneer",
            "bigger", "hotter", "driver", "writer", "teacher", "advisor", "editor",
            // -ly, -al, -ive
            "quickly", "happily", "militarily", "possibly", "terribly", "heuristically", "naturally",
            "hopefully", "usually", "completely", "national", "optimal", "original", "bibliographical",
            "logical", "biological", "practical", "confidential", "partial", "essential",
            "determinative", "injunctive", "creative", "active", "effective", "native", "massive",
            // Additional dictionary / supplement / proper nouns & mixed sentences
            "computer", "computers", "computing", "compute", "computed", "algorithms", "algorithmic",
            "searching", "searched", "searches", "indexing", "indexed", "indexes", "tokenization",
            "tokenizing", "tokenized", "analysis", "analytical", "lucid", "apache", "america",
        )

        val joined = words.joinToString(" ")
        val tokenizer = WhitespaceTokenizer().apply { setReader(StringReader(joined)) }
        val expected = ArrayList<String>(words.size)
        LuceneKStemFilter(tokenizer).use { ts ->
            val attr = ts.addAttribute(CharTermAttribute::class.java)
            ts.reset()
            while (ts.incrementToken()) {
                expected.add(attr.toString())
            }
            ts.end()
        }

        val actual = KStemFilter().filter(WhitespaceAnalyzer.tokenize("f", joined)).map { it.term }
        assertEquals(expected.size, actual.size)
        for (i in expected.indices) {
            assertEquals(expected[i], actual[i], "KStemmer mismatch for '${words[i]}'")
        }
    }
}
