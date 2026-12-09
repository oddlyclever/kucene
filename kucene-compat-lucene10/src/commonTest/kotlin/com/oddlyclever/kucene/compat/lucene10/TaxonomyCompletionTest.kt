package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.TaxonomyReader
import com.oddlyclever.kucene.store.index.TaxonomyWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TaxonomyCompletionTest {

    @Test
    fun parallelTaxonomyArraysAndTaxonomyWriterContractWork() {
        val dir = ByteArrayDirectory()
        val writer: TaxonomyWriter = DirectoryTaxonomyWriter(dir)
        val rootOrd: Int
        val a1Ord: Int
        val a2Ord: Int
        val bOrd: Int
        writer.use { w ->
            rootOrd = TaxonomyReader.ROOT_ORDINAL
            a1Ord = w.addCategory(listOf("cat", "sub1"))
            a2Ord = w.addCategory(listOf("cat", "sub2"))
            bOrd = w.addCategory(listOf("tag", "fast"))
            assertTrue(w.size >= 6)
            assertEquals(rootOrd, w.getParent(w.getParent(a1Ord)))
            w.setLiveCommitData(mapOf("custom.key" to "v42"))
            assertEquals(mapOf("custom.key" to "v42"), w.getLiveCommitData())
            w.prepareCommit()
            w.commit()
        }
        assertFailsWith<IllegalStateException> {
            writer.addCategory(listOf("after", "close"))
        }

        DirectoryTaxonomyReader.open(dir).use { r ->
            val pta = r.getParallelTaxonomyArrays()
            assertEquals(r.size, pta.parents().length())
            assertEquals(r.size, pta.children().length())
            assertEquals(r.size, pta.siblings().length())

            // Walk top-level dimensions from root using children & siblings
            val topDims = ArrayList<String>()
            var ord = pta.children().get(TaxonomyReader.ROOT_ORDINAL)
            while (ord != TaxonomyReader.INVALID_ORDINAL) {
                topDims.add(r.getPath(ord)!!.single())
                assertEquals(TaxonomyReader.ROOT_ORDINAL, pta.parents().get(ord))
                ord = pta.siblings().get(ord)
            }
            assertEquals(setOf("cat", "tag"), topDims.toSet())
            assertEquals(r.getPath(bOrd), r.getBulkPath(intArrayOf(a1Ord, a2Ord, bOrd))[2])
            assertEquals("v42", r.getInternalIndexReader().commit.userData["custom.key"])
        }
    }

    @Test
    fun associationFacetFieldEncodesArbitraryPayloadsAndReindexingPreservesOrdinals() {
        val taxoDir = ByteArrayDirectory()
        val idxDir = ByteArrayDirectory()
        val cfg = TaxonomyFacetsConfig().apply {
            setMultiValued("bytes_dim", true)
            setIndexFieldName("bytes_dim", "\$bytes_assocs")
        }

        val enrichedWriter = ReindexingEnrichedDirectoryTaxonomyWriter(taxoDir) { path, fields ->
            val joined = if (path.isEmpty()) "ROOT" else path.joinToString("/")
            fields.add(IndexableField.Stored("meta", StoredValue.Text("v1:$joined")))
        }

        val ordA: Int
        val ordB: Int
        enrichedWriter.use { tw ->
            ordA = tw.addCategory("bytes_dim", "alpha")
            ordB = tw.addCategory("bytes_dim", "beta")

            val payload1 = byteArrayOf(0x01, 0x7F, -0x80)
            val payload2 = byteArrayOf(0x2A, 0x2B, 0x2C, 0x2D, 0x2E)
            val docFields = ArrayList<IndexableField>()
            docFields.addAll(
                TaxonomyAssociationFields.buildAssociationFields(
                    tw,
                    cfg,
                    AssociationFacetField(payload1, "bytes_dim", "alpha"),
                    AssociationFacetField(payload2, "bytes_dim", "beta"),
                ),
            )
            Lucene10IndexWriter(idxDir).use { iw ->
                iw.addDocument(Lucene10Document(docFields))
                iw.commit()
            }
            tw.commit()

            // Verify binary layout: [BE int ordA][3 bytes][BE int ordB][5 bytes]
            Lucene10IndexReader.open(idxDir).use { ir ->
                val dv = ir.asStoreReader().leaves().single().reader.binaryDocValues("\$bytes_assocs")
                assertNotNull(dv)
                assertEquals(0, dv.nextDoc())
                val raw = dv.binaryValue()
                assertEquals(4 + payload1.size + 4 + payload2.size, raw.size)
                assertContentEquals(payload1, raw.copyOfRange(4, 4 + payload1.size))
                assertContentEquals(payload2, raw.copyOfRange(4 + payload1.size + 4, raw.size))
            }

            // Reindex with updated ordinal enrichment while preserving ordinal IDs
            tw.reindexWithNewOrdinalData { path, fields ->
                val joined = if (path.isEmpty()) "ROOT" else path.joinToString("/")
                fields.add(IndexableField.Stored("meta", StoredValue.Text("v2:$joined")))
            }
        }

        DirectoryTaxonomyReader.open(taxoDir).use { tr ->
            assertEquals(ordA, tr.getOrdinal("bytes_dim", "alpha"))
            assertEquals(ordB, tr.getOrdinal("bytes_dim", "beta"))
            val leaf = tr.getInternalIndexReader().asStoreReader().leaves().single().reader
            assertEquals("v2:bytes_dim/alpha", leaf.storedFields().document(ordA).get("meta"))
            assertEquals("v2:bytes_dim/beta", leaf.storedFields().document(ordB).get("meta"))
        }
    }
}
