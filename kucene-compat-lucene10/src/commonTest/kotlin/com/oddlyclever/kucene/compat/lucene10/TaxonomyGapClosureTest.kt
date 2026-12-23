package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.TaxonomyReader
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TaxonomyGapClosureTest {

    @Test
    fun taxonomyReaderChildrenBulkCommitDataRefCountAndOpenIfChangedWork() {
        val dir = ByteArrayDirectory()
        DirectoryTaxonomyWriter(dir).use { tw ->
            tw.addCategory(listOf("author", "alice"))
            tw.addCategory(listOf("author", "bob"))
            tw.addCategory(listOf("tag", "search"))
            tw.setLiveCommitData(mapOf("epoch" to "1"))
            tw.commit()
        }

        val r1 = DirectoryTaxonomyReader.open(dir)
        assertEquals(1, r1.getRefCount())
        r1.incRef()
        assertEquals(2, r1.getRefCount())
        assertTrue(r1.tryIncRef())
        assertEquals(3, r1.getRefCount())
        r1.decRef()
        assertEquals(2, r1.getRefCount())

        // No new commit -> openIfChanged returns null
        assertNull(TaxonomyReader.openIfChanged(r1))

        // Commit user data & bulk lookups (DirectoryTaxonomyWriter also stores index.epoch)
        assertEquals("1", r1.getCommitUserData()["epoch"])
        assertTrue("index.epoch" in r1.getCommitUserData())
        r1.setCacheSize(64)
        val bulkOrds = r1.getBulkOrdinals(listOf(listOf("author"), listOf("author", "bob"), listOf("missing")))
        assertEquals(TaxonomyReader.INVALID_ORDINAL, bulkOrds[2])
        assertTrue(bulkOrds[0] > 0 && bulkOrds[1] > 0)
        val bulkPaths = r1.getBulkPath(bulkOrds)
        assertEquals(listOf("author"), bulkPaths[0])
        assertEquals(listOf("author", "bob"), bulkPaths[1])
        assertNull(bulkPaths[2])

        // ChildrenIterator traversal
        val authorChildren = ArrayList<Int>()
        val it = r1.getChildren(bulkOrds[0])
        while (true) {
            val child = it.next()
            if (child == TaxonomyReader.INVALID_ORDINAL) break
            authorChildren.add(child)
        }
        assertEquals(
            setOf(listOf("author", "alice"), listOf("author", "bob")),
            authorChildren.mapNotNull { r1.getPath(it) }.toSet(),
        )

        // Append category & commit -> openIfChanged returns updated reader
        DirectoryTaxonomyWriter(dir).use { tw ->
            tw.addCategory(listOf("tag", "kmp"))
            tw.setLiveCommitData(mapOf("epoch" to "2"))
            tw.commit()
        }
        val r2 = TaxonomyReader.openIfChanged(r1)
        assertNotNull(r2)
        assertEquals("2", r2.getCommitUserData()["epoch"])
        assertTrue(r2.getOrdinal(listOf("tag", "kmp")) > 0)

        r2.decRef()
        assertEquals(0, r2.getRefCount())
        r1.decRef()
        r1.decRef()
        assertEquals(0, r1.getRefCount())
        assertFalse(r1.tryIncRef())
    }

    @Test
    fun taxonomyWriterCacheDiskOrdinalMapAndPrintStatsWork() {
        // DiskOrdinalMap round-trip
        val mapDir = ByteArrayDirectory()
        val ordinalMap = DirectoryTaxonomyWriter.DiskOrdinalMap(mapDir)
        ordinalMap.setSize(4)
        ordinalMap.addMapping(0, 0)
        ordinalMap.addMapping(1, 3)
        ordinalMap.addMapping(2, 1)
        ordinalMap.addMapping(3, 2)
        ordinalMap.addDone()
        assertContentEquals(intArrayOf(0, 3, 1, 2), ordinalMap.getMap())

        // LruWriterCache & defaultTaxonomyWriterCache & setCacheMissesUntilFill
        val lru = DirectoryTaxonomyWriter.defaultTaxonomyWriterCache()
        assertFalse(lru.put(listOf("a"), 1))
        assertEquals(1, lru.get(listOf("a")))
        val bounded = DirectoryTaxonomyWriter.LruWriterCache(maxSize = 2)
        bounded.put(listOf("a"), 1)
        assertTrue(bounded.put(listOf("b"), 2))
        bounded.put(listOf("c"), 3)
        assertEquals(-1, bounded.get(listOf("a")))

        val taxoDir = ByteArrayDirectory()
        val indexDir = ByteArrayDirectory()
        DirectoryTaxonomyWriter(taxoDir).use { tw ->
            tw.setCacheMissesUntilFill(5)
            tw.getCache().put(listOf("author", "alice"), 99)
            assertEquals(99, tw.getCache().get(listOf("author", "alice")))
            tw.getCache().clear()
            assertEquals(-1, tw.getCache().get(listOf("author", "alice")))
            tw.addCategory(listOf("author", "alice"))
            tw.addCategory(listOf("tag", "fast"))
            tw.commit()
        }

        val statsOut = StringBuilder()
        DirectoryTaxonomyReader.open(taxoDir).use { tr ->
            PrintTaxonomyStats.printStats(tr, statsOut, printTree = true)
        }
        assertTrue(statsOut.toString().contains("/author:"))
        assertTrue(statsOut.toString().contains("/alice"))

        // OrdinalMappingLeafReader cache helpers + SearcherTaxonomyManager.SearcherAndTaxonomy
        Lucene10IndexWriter(indexDir).use { iw ->
            iw.addDocument(Lucene10Document(listOf(IndexableField.Indexed.keyword("id", "1"))))
            iw.commit()
        }
        Lucene10IndexReader.open(indexDir).use { ir ->
            DirectoryTaxonomyReader.open(taxoDir).use { tr ->
                val leaf = ir.asStoreReader().leaves().single().reader
                val mapped = OrdinalMappingLeafReader(leaf, intArrayOf(0, 1, 2, 3), TaxonomyFacetsConfig())
                assertNull(mapped.getCoreCacheHelper())
                assertNull(mapped.getReaderCacheHelper())
                assertEquals(FieldInfos.EMPTY, FieldInfos.EMPTY)

                val st = SearcherTaxonomyManager.SearcherAndTaxonomy(ir, tr)
                assertEquals(ir, st.toReaderAndTaxonomy().indexReader)
                assertEquals(tr, st.toReaderAndTaxonomy().taxonomyReader)
            }
        }
    }

    @Test
    fun taxonomyFacetsGetTopDimsChildrenSiblingsLoadedAndAggregatedValuesWork() {
        val taxoDir = ByteArrayDirectory()
        val idxDir = ByteArrayDirectory()
        val cfg = TaxonomyFacetsConfig().apply {
            setMultiValued("tag", true)
            setRequireDimCount("tag", true)
            setIndexFieldName("score_int", "assoc_int")
            setIndexFieldName("weight_flt", "assoc_flt")
        }

        DirectoryTaxonomyWriter(taxoDir).use { tw ->
            Lucene10IndexWriter(idxDir).use { iw ->
                val f1 = ArrayList<IndexableField>()
                f1.add(IndexableField.Indexed.keyword("id", "1"))
                f1.addAll(cfg.buildFields(tw, listOf(FacetFieldSpec("author", "alice"), FacetFieldSpec("tag", "kmp"))))
                f1.addAll(TaxonomyAssociationFields.buildIntAssociationFields(tw, cfg, listOf(IntAssociationFacetFieldSpec(10, "score_int", "core"))))
                f1.addAll(TaxonomyAssociationFields.buildFloatAssociationFields(tw, cfg, listOf(FloatAssociationFacetFieldSpec(2.5f, "weight_flt", "core"))))
                iw.addDocument(Lucene10Document(f1))

                val f2 = ArrayList<IndexableField>()
                f2.add(IndexableField.Indexed.keyword("id", "2"))
                f2.addAll(cfg.buildFields(tw, listOf(FacetFieldSpec("author", "alice"), FacetFieldSpec("tag", "kmp"), FacetFieldSpec("tag", "facets"))))
                f2.addAll(TaxonomyAssociationFields.buildIntAssociationFields(tw, cfg, listOf(IntAssociationFacetFieldSpec(20, "score_int", "core"))))
                f2.addAll(TaxonomyAssociationFields.buildFloatAssociationFields(tw, cfg, listOf(FloatAssociationFacetFieldSpec(1.5f, "weight_flt", "docs"))))
                iw.addDocument(Lucene10Document(f2))

                val f3 = ArrayList<IndexableField>()
                f3.add(IndexableField.Indexed.keyword("id", "3"))
                f3.addAll(cfg.buildFields(tw, listOf(FacetFieldSpec("tag", "kmp"))))
                iw.addDocument(Lucene10Document(f3))
                iw.commit()
            }
            tw.commit()
        }

        Lucene10IndexReader.open(idxDir).use { ir ->
            DirectoryTaxonomyReader.open(taxoDir).use { tr ->
                val fastCounts = FastTaxonomyFacetCounts(ir, tr, cfg)
                assertTrue(fastCounts.childrenLoaded())
                assertTrue(fastCounts.siblingsLoaded())
                val fastTop = fastCounts.getTopDims(dimsTopN = 1, topNChildren = 2)
                assertEquals(1, fastTop.size)
                assertEquals("tag", fastTop[0].dim)
                assertFailsWith<IllegalArgumentException> { fastCounts.getTopDims(0, 1) }

                val intAssoc = TaxonomyFacetIntAssociations(
                    reader = ir,
                    taxoReader = tr,
                    config = cfg,
                    aggregationFunction = AssociationAggregationFunction.SUM,
                    indexFieldName = "assoc_int",
                )
                assertTrue(intAssoc.childrenLoaded())
                assertTrue(intAssoc.siblingsLoaded())
                val intTop = intAssoc.getTopDims(1, 2)
                assertEquals(1, intTop.size)
                assertEquals(30, intTop[0].value)

                val floatAssoc = TaxonomyFacetFloatAssociations(
                    reader = ir,
                    taxoReader = tr,
                    config = cfg,
                    aggregationFunction = AssociationAggregationFunction.SUM,
                    indexFieldName = "assoc_flt",
                )
                assertTrue(floatAssoc.childrenLoaded())
                assertTrue(floatAssoc.siblingsLoaded())
                val fltTop = floatAssoc.getTopDims(1, 2)
                assertEquals(1, fltTop.size)
                assertEquals(4.0f, fltTop[0].value)

                // AggregatedValue helpers
                val intAcc = IntAggregatedValue(0, AssociationAggregationFunction.SUM) { ord -> ord * 10 }
                intAcc.aggregate(1)
                intAcc.aggregate(2)
                assertEquals(30, intAcc.get())

                val fltAcc = FloatAggregatedValue(0f, AssociationAggregationFunction.MAX) { ord -> ord * 1.5f }
                fltAcc.aggregate(1)
                fltAcc.aggregate(2)
                assertEquals(3.0f, fltAcc.get())
            }
        }
    }
}
