package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.pl.PolishAnalyzer as LucenePolishAnalyzer
import org.apache.lucene.analysis.uk.UkrainianMorfologikAnalyzer as LuceneUkrainianAnalyzer
import org.egothor.stemmer.Diff as LuceneDiff
import org.egothor.stemmer.MultiTrie as LuceneMultiTrie
import org.egothor.stemmer.MultiTrie2 as LuceneMultiTrie2
import org.egothor.stemmer.Row as LuceneRow
import org.egothor.stemmer.Trie as LuceneTrie
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LucenePolishStempelGapParityTest {

    @Test
    fun polishAndUkrainianStopSetsMatchLucene106() {
        val lPolish = LucenePolishAnalyzer.getDefaultStopSet().map { (it as CharArray).concatToString() }.toSet()
        assertEquals(lPolish, PolishAnalyzer.getDefaultStopSet())

        val lUkrainian = LuceneUkrainianAnalyzer.getDefaultStopwords().map { (it as CharArray).concatToString() }.toSet()
        assertEquals(lUkrainian, UkrainianMorfologikAnalyzer.getDefaultStopwords())
    }

    @Test
    fun stempelRowTrieAndMultiTriePrintInfoAndStoreBytesMatchLucene106() {
        // Row print & store parity (single-cell order deterministic; multi-cell compared by tokens)
        val lRow = LuceneRow().apply { setCmd('x', 1) }
        val kRow = StempelRow().apply { setCmd('x', 1) }

        val lRowPrint = ByteArrayOutputStream().also { baos ->
            lRow.print(PrintStream(baos, true, StandardCharsets.UTF_8))
        }.toString(StandardCharsets.UTF_8)
        assertEquals(lRowPrint, kRow.printToString())

        val lRowBytes = ByteArrayOutputStream().also { baos ->
            DataOutputStream(baos).use { dos -> lRow.store(dos) }
        }.toByteArray()
        assertContentEquals(lRowBytes, kRow.store())

        // Trie printInfo & store parity
        val lDiff = LuceneDiff()
        val kDiff = StempelDiff()
        val samples = listOf("domy" to "dom", "domki" to "domek", "koty" to "kot")

        val lTrie = LuceneTrie(true)
        val addMethod = LuceneTrie::class.java.getDeclaredMethod(
            "add",
            CharSequence::class.java,
            CharSequence::class.java,
        ).apply { isAccessible = true }
        val kTrie = StempelTrie(true)
        for ((word, stem) in samples) {
            val lCmd = lDiff.exec(word, stem)
            val kCmd = kDiff.exec(word, stem)
            assertEquals(lCmd, kCmd)
            addMethod.invoke(lTrie, word, lCmd)
            kTrie.add(word, kCmd)
        }

        val lTrieInfo = ByteArrayOutputStream().also { baos ->
            lTrie.printInfo(PrintStream(baos, true, StandardCharsets.UTF_8), "p: ")
        }.toString(StandardCharsets.UTF_8)
        assertEquals(lTrieInfo, kTrie.printInfoToString("p: "))

        val lTrieBytes = ByteArrayOutputStream().also { baos ->
            DataOutputStream(baos).use { dos -> lTrie.store(dos) }
        }.toByteArray()
        val kTrieBytes = kTrie.store()
        assertEquals(lTrieBytes.size, kTrieBytes.size)
        // Cross-load serialized bytes between Lucene DataInput and Kucene StempelDataReader
        val lLoadedFromKucene = LuceneTrie(java.io.DataInputStream(kTrieBytes.inputStream()))
        val kLoadedFromLucene = StempelTrie.read(StempelDataReader(lTrieBytes))
        for ((word, _) in samples) {
            assertEquals(lLoadedFromKucene.getFully(word)?.toString(), kLoadedFromLucene.getFully(word)?.toString())
            assertEquals(lTrie.getFully(word)?.toString(), lLoadedFromKucene.getFully(word)?.toString())
        }

        // Single-branch deterministic trie matches byte-for-byte
        val lSingle = LuceneTrie(true).also { addMethod.invoke(it, "kota", "-a") }
        val kSingle = StempelTrie(true).apply { add("kota", "-a") }
        assertContentEquals(
            ByteArrayOutputStream().also { baos -> DataOutputStream(baos).use { lSingle.store(it) } }.toByteArray(),
            kSingle.store(),
        )

        // MultiTrie & MultiTrie2 printInfo & store round-trip parity
        val lMulti = LuceneMultiTrie(true)
        val kMulti = StempelMultiTrie(true)
        val lMulti2 = LuceneMultiTrie2(true)
        val kMulti2 = StempelMultiTrie2(true)
        for ((word, stem) in samples) {
            val cmd = lDiff.exec(word, stem)
            lMulti.add(word, cmd)
            kMulti.add(word, cmd)
            lMulti2.add(word, cmd)
            kMulti2.add(word, cmd)
        }

        val lMultiInfo = ByteArrayOutputStream().also { baos ->
            lMulti.printInfo(PrintStream(baos, true, StandardCharsets.UTF_8), "m: ")
        }.toString(StandardCharsets.UTF_8)
        assertEquals(lMultiInfo, kMulti.printInfoToString("m: "))

        val lMultiBytes = ByteArrayOutputStream().also { baos ->
            DataOutputStream(baos).use { dos -> lMulti.store(dos) }
        }.toByteArray()
        val kMultiBytes = kMulti.store()
        assertEquals(lMultiBytes.size, kMultiBytes.size)
        val lMultiLoaded = LuceneMultiTrie(java.io.DataInputStream(kMultiBytes.inputStream()))
        val kMultiLoaded = StempelMultiTrie.readMulti(StempelDataReader(lMultiBytes))
        for ((word, _) in samples) {
            assertEquals(lMultiLoaded.getFully(word).toString(), kMultiLoaded.getFully(word).toString())
        }

        val lMulti2Bytes = ByteArrayOutputStream().also { baos ->
            DataOutputStream(baos).use { dos -> lMulti2.store(dos) }
        }.toByteArray()
        val kMulti2Bytes = kMulti2.store()
        assertEquals(lMulti2Bytes.size, kMulti2Bytes.size)
        val lMulti2Loaded = LuceneMultiTrie2(java.io.DataInputStream(kMulti2Bytes.inputStream()))
        val kMulti2Loaded = StempelMultiTrie2.readMulti2(StempelDataReader(lMulti2Bytes))
        for ((word, _) in samples) {
            assertEquals(lMulti2Loaded.getFully(word).toString(), kMulti2Loaded.getFully(word).toString())
        }
    }
}
