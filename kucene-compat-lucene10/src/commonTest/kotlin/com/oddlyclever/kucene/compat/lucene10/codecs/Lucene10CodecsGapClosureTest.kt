package com.oddlyclever.kucene.compat.lucene10.codecs

import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsReader
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsWriter
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsReader
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsWriter
import com.oddlyclever.kucene.compat.lucene10.TermPostings
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene103.blocktree.FieldReader
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Lucene10CodecsGapClosureTest {

    @Test
    fun blockTreeSettingsValidationMatchesLuceneBounds() {
        assertEquals(25, Lucene103BlockTreeTermsWriter.DEFAULT_MIN_BLOCK_SIZE)
        assertEquals(48, Lucene103BlockTreeTermsWriter.DEFAULT_MAX_BLOCK_SIZE)
        Lucene103BlockTreeTermsWriter.validateSettings(25, 48)
        assertFailsWith<IllegalArgumentException> { Lucene103BlockTreeTermsWriter.validateSettings(0, 48) }
        assertFailsWith<IllegalArgumentException> { Lucene103BlockTreeTermsWriter.validateSettings(25, 24) }
    }

    @Test
    fun blockTreeReaderAndPostingsReaderExposeIteratorSizeCheckIntegrityAndImpacts() {
        val dir = ByteBuffersDirectory()
        val id = ByteArray(16) { (it + 1).toByte() }
        val seg = SegmentInfo("_0", id, LuceneVersion.LUCENE_10_6_0, LuceneVersion.LUCENE_10_6_0, 2, false, codecName = "Lucene104")
        val fi = FieldInfo("body", 0, indexOptions = IndexOptions.DocsAndFreqsAndPositions, omitNorms = true)
        val fis = FieldInfos(listOf(fi))

        val pw = Lucene104PostingsWriter(dir, seg, "bt", hasProx = true, hasPayloads = false, hasOffsets = false)
        assertNotNull(pw.newTermState())
        Lucene103BlockTreeTermsWriter(dir, seg, "bt", pw).use { tw ->
            tw.writeField(
                fi,
                listOf(
                    "alpha".encodeToByteArray() to TermPostings(intArrayOf(0, 1), intArrayOf(2, 1), intArrayOf(0, 3, 1), null, null, null),
                    "apricot".encodeToByteArray() to TermPostings(intArrayOf(0), intArrayOf(1), intArrayOf(5), null, null, null),
                    "beta".encodeToByteArray() to TermPostings(intArrayOf(1), intArrayOf(1), intArrayOf(2), null, null, null),
                ).asSequence(),
            )
        }

        val pr = Lucene104PostingsReader(dir, seg, "bt", hasProx = true, hasPayloadsOrOffsets = false)
        assertNotNull(pr.newTermState())
        pr.checkIntegrity()

        Lucene103BlockTreeTermsReader(dir, seg, fis, "bt", pr).use { tr ->
            assertEquals(1, tr.size())
            assertEquals(listOf("body"), tr.iterator().asSequence().toList())
            tr.checkIntegrity()

            val fieldTerms = tr.terms("body")!!
            val reader = FieldReader(seg.name, fieldTerms, tr)
            val automaton = CompiledAutomaton(
                Automata.makeStringUnion(listOf("apricot".encodeToByteArray(), "beta".encodeToByteArray())),
            )
            val intersected = reader.intersect(automaton, null as String?)
            assertEquals("apricot", intersected.next())
            assertEquals("beta", intersected.next())

            val terms = tr.allTerms(fieldTerms)
            val impacts = pr.impacts(fi, terms.first().state)
            assertEquals(0, impacts.nextDoc())
            assertTrue(impacts.nextDoc() == 1)
            assertEquals(DocIdSetIterator.NO_MORE_DOCS, impacts.nextDoc())
        }
    }
}
