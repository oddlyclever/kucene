package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetsConfig
import org.apache.lucene.facet.sortedset.DefaultSortedSetDocValuesReaderState
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetCounts
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class LuceneSortedSetFacetsAdversarialTest {
    @Test
    fun deletedDocsAllDeletedSegmentEscapeCharsAndEmptyMatchesAlignWithLucene() {
        val config = FacetsConfig().apply { setMultiValued("m", true) }
        val specialVals = listOf("a\u001Fb", "x\u001Ey", "αβγ", "same1", "same2")

        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig().setMaxBufferedDocs(5)).use { lw ->
            for (i in 0 until 20) {
                lw.addDocument(config.build(Document().apply {
                    add(StringField("id", "$i", Field.Store.NO))
                    add(SortedSetDocValuesFacetField("s", specialVals[i % specialVals.size]))
                    if (i % 3 == 0) add(SortedSetDocValuesFacetField("sparse", "v${i % 2}"))
                    if (i % 2 == 0) {
                        add(SortedSetDocValuesFacetField("m", "t1"))
                        add(SortedSetDocValuesFacetField("m", "t2"))
                    }
                }))
            }
            // Delete an entire middle segment (docs 5..9) + doc 0 + doc 19
            for (d in listOf(0, 5, 6, 7, 8, 9, 19)) {
                lw.deleteDocuments(LuceneTerm("id", "$d"))
            }
            lw.commit()
        }

        val kuceneDir = ByteArrayDirectory()
        for (name in luceneDir.listAll()) {
            luceneDir.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                kuceneDir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }

        DirectoryReader.open(luceneDir).use { lr ->
            val state = DefaultSortedSetDocValuesReaderState(lr, config)
            val lAll = SortedSetDocValuesFacetCounts(state)

            Lucene10IndexReader.open(kuceneDir).use { kr ->
                val kAll = SortedSetFacetCounts(kr, multiValuedDims = setOf("m"))

                for (dim in listOf("s", "sparse", "m")) {
                    val le = lAll.getTopChildren(10, dim)
                    val ka = kAll.topChildren(10, dim)
                    assertEquals(le.value.toInt(), ka?.value, "dim value for $dim")
                    assertEquals(le.childCount, ka?.childCount, "childCount for $dim")
                    assertEquals(
                        le.labelValues.map { it.label to it.value.toInt() },
                        ka?.labelValues?.map { it.label to it.value },
                        "labelValues for $dim",
                    )
                }
                assertNull(kAll.topChildren(5, "missing_dim"))

                // Empty matchingDocs collection -> no facet counts
                val kEmpty = SortedSetFacetCounts(kr, matchingDocs = emptyList())
                assertNull(kEmpty.topChildren(5, "s"))
                assertEquals(emptyList(), kEmpty.allDims(5))

                // Invalid topN validation on allDims(0) when counts exist
                assertFailsWith<IllegalArgumentException> { kAll.allDims(0) }
                assertFailsWith<IllegalArgumentException> { kEmpty.allDims(0) }
            }
        }
    }

    @Test
    fun pathRoundTripPreservesEmbeddedEscapesAndDelimiters() {
        val raw = listOf("dim\u001Fwith\u001Edelims", "val\u001Ewith\u001Fboth")
        val encoded = SortedSetFacetCounts.pathToString(raw)
        assertEquals(raw, SortedSetFacetCounts.stringToPath(encoded))
    }
}
