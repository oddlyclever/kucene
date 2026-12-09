package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DrillDownQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.KnnFloatVectorQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IndexAndTaxonomyMergeTest {

    private fun tokenized(field: String, text: String): IndexableField.Indexed =
        IndexableField.Indexed(
            field,
            text.split(' ').filter { it.isNotEmpty() }.mapIndexed { pos, term ->
                TokenOccurrence(term.encodeToByteArray(), pos)
            },
        )

    @Test
    fun addIndexesIndexMergeToolAndDeleteAll() {
        val dir1 = ByteArrayDirectory()
        val dir2 = ByteArrayDirectory()

        Lucene10IndexWriter(dir1).use { w1 ->
            w1.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Indexed.keyword("id", "a0"),
                        tokenized("body", "lucene kucene search"),
                        IndexableField.Stored("id", StoredValue.Text("a0")),
                        IndexableField.DocValue.numeric("rank", 10L),
                        IndexableField.DocValue.sorted("cat", "alpha".encodeToByteArray()),
                        IndexableField.DocValue.binary("blob", byteArrayOf(1, 2, 3)),
                        IndexableField.Point("price", NumericPointUtils.encodeInt(100), 1, 4),
                        IndexableField.Vector("vec", floatArrayOf(1f, 0f), VectorSimilarityFunction.Cosine),
                    ),
                ),
            )
            w1.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Indexed.keyword("id", "a1"),
                        tokenized("body", "deleted doc"),
                        IndexableField.Stored("id", StoredValue.Text("a1")),
                        IndexableField.DocValue.numeric("rank", 99L),
                        IndexableField.Point("price", NumericPointUtils.encodeInt(999), 1, 4),
                        IndexableField.Vector("vec", floatArrayOf(0f, 1f), VectorSimilarityFunction.Cosine),
                    ),
                ),
            )
            w1.deleteDocuments(Term("id", "a1"))
            w1.commit()
        }

        Lucene10IndexWriter(dir2).use { w2 ->
            w2.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Indexed.keyword("id", "b0"),
                        tokenized("body", "search engine"),
                        IndexableField.Stored("id", StoredValue.Text("b0")),
                        IndexableField.DocValue.numeric("rank", 20L),
                        IndexableField.DocValue.sorted("cat", "beta".encodeToByteArray()),
                        IndexableField.Point("price", NumericPointUtils.encodeInt(200), 1, 4),
                        IndexableField.Vector("vec", floatArrayOf(0.8f, 0.2f), VectorSimilarityFunction.Cosine),
                        IndexableField.Stored("extra", StoredValue.IntValue(42)),
                    ),
                ),
            )
            w2.commit()
        }

        val mergedDir = ByteArrayDirectory()
        Lucene10IndexWriter(mergedDir).use { mw ->
            mw.addIndexes(dir1, dir2)
            mw.commit()
            assertEquals(2, mw.numDocs)
        }

        Lucene10IndexReader.open(mergedDir).use { reader ->
            assertEquals(2, reader.numDocs)
            val searcher = IndexSearcher(reader.asStoreReader())
            val bodyHits = searcher.search(TermQuery("body", "search"), 10)
            assertEquals(2, bodyHits.totalHits)
            val knnHits = searcher.search(KnnFloatVectorQuery("vec", floatArrayOf(1f, 0f), 1), 1)
            assertEquals(1, knnHits.scoreDocs.size)
            assertEquals("a0", searcher.storedDocument(knnHits.scoreDocs[0].docId).get("id"))
            val rangeHits = reader.pointRangeQuery("price", NumericPointUtils.encodeInt(150), NumericPointUtils.encodeInt(250))
            assertEquals(1, rangeHits.size)
        }

        val toolDir = ByteArrayDirectory()
        IndexMergeTool.merge(toolDir, dir1, dir2, forceMergeSegments = 1)
        Lucene10IndexReader.open(toolDir).use { reader ->
            assertEquals(1, reader.segments.size)
            assertEquals(2, reader.numDocs)
        }

        Lucene10IndexWriter(mergedDir).use { mw ->
            mw.deleteAll()
            mw.commit()
            assertEquals(0, mw.numDocs)
        }
        Lucene10IndexReader.open(mergedDir).use { reader ->
            assertEquals(0, reader.numDocs)
        }
    }

    @Test
    fun taxonomyAddReplaceOpenReaderAndOpenIfChanged() {
        val taxo1 = ByteArrayDirectory()
        val taxo2 = ByteArrayDirectory()

        DirectoryTaxonomyWriter(taxo2).use { w2 ->
            w2.addCategory("author", "bob")
            w2.addCategory("author", "alice")
            w2.addCategory("topic", "search")
            w2.commit()
        }

        DirectoryTaxonomyWriter(taxo1).use { w1 ->
            w1.addCategory("author", "alice")
            w1.addCategory("date", "2024", "05")
            w1.commit()

            val nrt1 = DirectoryTaxonomyReader.open(w1)
            assertEquals(nrt1.taxonomyEpoch, w1.taxonomyEpoch)
            assertNull(DirectoryTaxonomyReader.openIfChanged(nrt1))

            w1.addCategory("author", "carol")
            val nrt2 = DirectoryTaxonomyReader.openIfChanged(nrt1)
            assertNotNull(nrt2)
            assertTrue(nrt2.getOrdinal("author", "carol") > 0)
            assertEquals(TaxonomyConstants.INVALID_ORDINAL, nrt1.getOrdinal("author", "carol"))
            nrt1.close()
            nrt2.close()

            val map = DirectoryTaxonomyWriter.MemoryOrdinalMap()
            w1.addTaxonomy(taxo2, map)
            val ordMap = map.getMap()
            DirectoryTaxonomyReader.open(taxo2).use { srcReader ->
                assertEquals(srcReader.size, ordMap.size)
                val destReader = w1.openReader()
                try {
                    for (origOrd in 0 until srcReader.size) {
                        val expectedPath = srcReader.getPath(origOrd)
                        val mappedPath = destReader.getPath(ordMap[origOrd])
                        assertEquals(expectedPath, mappedPath)
                    }
                } finally {
                    destReader.close()
                }
            }

            val epochBefore = w1.taxonomyEpoch
            w1.replaceTaxonomy(taxo2)
            assertTrue(w1.taxonomyEpoch > epochBefore)
            w1.commit()
        }

        DirectoryTaxonomyReader.open(taxo1).use { replaced ->
            assertEquals(TaxonomyConstants.INVALID_ORDINAL, replaced.getOrdinal("author", "carol"))
            assertTrue(replaced.getOrdinal("topic", "search") > 0)
        }
    }

    @Test
    fun ordinalMappingLeafReaderAndTaxonomyMergeUtils() {
        val cfg = TaxonomyFacetsConfig().apply {
            setHierarchical("date", true)
            setMultiValued("tag", true)
            setRequireDimCount("tag", true)
            setIndexFieldName("custom", "\$custom_facets")
        }

        val idx1 = ByteArrayDirectory()
        val taxo1 = ByteArrayDirectory()
        DirectoryTaxonomyWriter(taxo1).use { tw ->
            Lucene10IndexWriter(idx1).use { iw ->
                iw.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed.keyword("id", "d1"),
                            IndexableField.Stored("id", StoredValue.Text("d1")),
                            IndexableField.DocValue.sortedNumeric("scores", 7L),
                        ) + cfg.buildFields(
                            tw,
                            FacetFieldSpec("author", "alice"),
                            FacetFieldSpec("date", "2024", "05"),
                            FacetFieldSpec("tag", "kotlin"),
                            FacetFieldSpec("custom", "c1"),
                        ),
                    ),
                )
                iw.commit()
            }
            tw.commit()
        }

        val idx2 = ByteArrayDirectory()
        val taxo2 = ByteArrayDirectory()
        DirectoryTaxonomyWriter(taxo2).use { tw ->
            Lucene10IndexWriter(idx2).use { iw ->
                iw.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed.keyword("id", "d2"),
                            IndexableField.Stored("id", StoredValue.Text("d2")),
                            IndexableField.DocValue.sortedNumeric("scores", 42L),
                        ) + cfg.buildFields(
                            tw,
                            FacetFieldSpec("author", "bob"),
                            FacetFieldSpec("date", "2024", "06"),
                            FacetFieldSpec("tag", "kotlin"),
                            FacetFieldSpec("tag", "rust"),
                            FacetFieldSpec("custom", "c2"),
                        ),
                    ),
                )
                iw.commit()
            }
            tw.commit()
        }

        // Verify OrdinalMappingLeafReader directly on idx2 before merge.
        val probeTaxo = ByteArrayDirectory()
        val probeMap = DirectoryTaxonomyWriter.MemoryOrdinalMap()
        DirectoryTaxonomyWriter(probeTaxo).use { ptw ->
            ptw.addTaxonomy(taxo1, DirectoryTaxonomyWriter.MemoryOrdinalMap())
            ptw.addTaxonomy(taxo2, probeMap)
            ptw.commit()
        }
        Lucene10IndexReader.open(idx2).use { rawIdx2 ->
            val rawLeaf = rawIdx2.asStoreReader().leaves()[0].reader
            val mappedLeaf = OrdinalMappingLeafReader(rawLeaf, probeMap.getMap(), cfg)
            val scoresDv = mappedLeaf.sortedNumericDocValues("scores")!!
            assertTrue(scoresDv.advanceExact(0))
            assertContentEquals(longArrayOf(42L), scoresDv.longValues())

            val customDv = mappedLeaf.sortedNumericDocValues("\$custom_facets")!!
            assertTrue(customDv.advanceExact(0))
            DirectoryTaxonomyReader.open(probeTaxo).use { ptr ->
                val expectedC2Ord = ptr.getOrdinal("custom", "c2").toLong()
                assertContentEquals(longArrayOf(expectedC2Ord), customDv.longValues())
            }
        }

        // Full merge via TaxonomyMergeUtils.
        val mergedIdx = ByteArrayDirectory()
        val mergedTaxo = ByteArrayDirectory()
        DirectoryTaxonomyWriter(mergedTaxo).use { mtw ->
            Lucene10IndexWriter(mergedIdx).use { miw ->
                TaxonomyMergeUtils.merge(idx1, taxo1, DirectoryTaxonomyWriter.MemoryOrdinalMap(), miw, mtw, cfg)
                TaxonomyMergeUtils.merge(idx2, taxo2, DirectoryTaxonomyWriter.MemoryOrdinalMap(), miw, mtw, cfg)
            }
        }

        DirectoryTaxonomyReader.open(mergedTaxo).use { mtr ->
            Lucene10IndexReader.open(mergedIdx).use { mir ->
                assertEquals(2, mir.numDocs)
                val storeReader = mir.asStoreReader()
                val searcher = IndexSearcher(storeReader)
                val matched = searcher.search(MatchAllDocsQuery, 10).scoreDocs.map { it.docId }.toSet()

                val defaultCounts = FastTaxonomyFacetCounts(mir, mtr, cfg, matched)
                val authors = defaultCounts.topChildren(10, "author")
                assertNotNull(authors)
                assertEquals(2, authors.value)
                assertEquals(
                    setOf(LabelAndValue("alice", 1), LabelAndValue("bob", 1)),
                    authors.labelValues.toHashSet(),
                )
                val dates = defaultCounts.topChildren(10, "date")
                assertNotNull(dates)
                assertEquals(2, dates.value)
                assertEquals(listOf(LabelAndValue("2024", 2)), dates.labelValues)
                val tags = defaultCounts.topChildren(10, "tag")
                assertNotNull(tags)
                assertEquals(2, tags.value)
                assertEquals(
                    setOf(LabelAndValue("kotlin", 2), LabelAndValue("rust", 1)),
                    tags.labelValues.toHashSet(),
                )

                val customCounts = FastTaxonomyFacetCounts(
                    mir,
                    mtr,
                    cfg,
                    matched,
                    indexFieldName = "\$custom_facets",
                )
                val customRes = customCounts.topChildren(10, "custom")
                assertNotNull(customRes)
                assertEquals(2, customRes.value)
                assertEquals(
                    setOf(LabelAndValue("c1", 1), LabelAndValue("c2", 1)),
                    customRes.labelValues.toHashSet(),
                )

                val ddq = DrillDownQuery().apply {
                    add("author", "bob")
                }
                val ddHits = searcher.search(ddq, 10)
                assertEquals(1, ddHits.totalHits)
                assertEquals("d2", searcher.storedDocument(ddHits.scoreDocs[0].docId).get("id"))
            }
        }
    }

    @Test
    fun searcherTaxonomyManagerNrtAndDirectoryModes() {
        val cfg = TaxonomyFacetsConfig()
        val nrtIdx = ByteArrayDirectory()
        val nrtTaxo = ByteArrayDirectory()
        val otherTaxo = ByteArrayDirectory()
        DirectoryTaxonomyWriter(otherTaxo).use { ow ->
            ow.addCategory("author", "zoe")
            ow.commit()
        }

        DirectoryTaxonomyWriter(nrtTaxo).use { tw ->
            Lucene10IndexWriter(nrtIdx).use { iw ->
                iw.addDocument(
                    Lucene10Document(
                        listOf(IndexableField.Indexed.keyword("id", "0")) +
                            cfg.buildFields(tw, FacetFieldSpec("author", "alice")),
                    ),
                )
                SearcherTaxonomyManager(iw, tw).use { mgr ->
                    assertFalse(mgr.maybeRefresh())
                    val heldOld = mgr.acquire()
                    assertEquals(1, heldOld.indexReader.numDocs)

                    iw.addDocument(
                        Lucene10Document(
                            listOf(IndexableField.Indexed.keyword("id", "1")) +
                                cfg.buildFields(tw, FacetFieldSpec("author", "bob")),
                        ),
                    )
                    assertTrue(mgr.maybeRefresh())
                    assertFalse(mgr.maybeRefreshBlocking())

                    val fresh = mgr.acquire()
                    assertEquals(2, fresh.indexReader.numDocs)
                    val facets = FastTaxonomyFacetCounts(fresh.indexReader, fresh.taxonomyReader, cfg)
                    assertEquals(2, facets.topChildren(10, "author")?.value)
                    // Old held snapshot remains valid until released.
                    assertEquals(1, heldOld.indexReader.numDocs)
                    mgr.release(fresh)
                    mgr.release(heldOld)

                    // Calling replaceTaxonomy invalidates NRT SearcherTaxonomyManager.
                    tw.replaceTaxonomy(otherTaxo)
                    iw.addDocument(Lucene10Document(listOf(IndexableField.Indexed.keyword("id", "2"))))
                    assertFailsWith<IllegalStateException> {
                        mgr.maybeRefresh()
                    }
                }
            }
        }

        // Directory mode supports commits and replaceTaxonomy cleanly.
        val dirIdx = ByteArrayDirectory()
        val dirTaxo = ByteArrayDirectory()
        DirectoryTaxonomyWriter(dirTaxo).use { tw ->
            Lucene10IndexWriter(dirIdx).use { iw ->
                iw.addDocument(
                    Lucene10Document(
                        listOf(IndexableField.Indexed.keyword("id", "0")) +
                            cfg.buildFields(tw, FacetFieldSpec("author", "alice")),
                    ),
                )
                tw.commit()
                iw.commit()

                SearcherTaxonomyManager(dirIdx, dirTaxo).use { mgr ->
                    assertFalse(mgr.maybeRefresh())
                    iw.addDocument(
                        Lucene10Document(
                            listOf(IndexableField.Indexed.keyword("id", "1")) +
                                cfg.buildFields(tw, FacetFieldSpec("author", "bob")),
                        ),
                    )
                    tw.commit()
                    iw.commit()
                    assertTrue(mgr.maybeRefresh())
                    val snap = mgr.acquire()
                    try {
                        val counts = FastTaxonomyFacetCounts(snap.indexReader, snap.taxonomyReader, cfg)
                        assertEquals(2, counts.topChildren(10, "author")?.value)
                    } finally {
                        mgr.release(snap)
                    }

                    tw.replaceTaxonomy(otherTaxo)
                    iw.addDocument(Lucene10Document(listOf(IndexableField.Indexed.keyword("id", "2"))))
                    tw.commit()
                    iw.commit()
                    assertTrue(mgr.maybeRefresh())
                    val replacedSnap = mgr.acquire()
                    try {
                        assertTrue(replacedSnap.taxonomyReader.getOrdinal("author", "zoe") > 0)
                    } finally {
                        mgr.release(replacedSnap)
                    }
                }
            }
        }
    }
}
