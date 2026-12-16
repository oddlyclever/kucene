package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Float16VectorValues
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PrimaryNumericIndexSort
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.VectorGraph

/**
 * A filtering [LeafReader] that remaps taxonomy facet ordinal references in `SortedNumericDocValues`
 * according to [ordinalMap] (produced by [DirectoryTaxonomyWriter.addTaxonomy]), matching Apache
 * Lucene's `org.apache.lucene.facet.taxonomy.OrdinalMappingLeafReader`.
 *
 * Non-facet sorted-numeric doc-values fields are returned unchanged.
 */
public class OrdinalMappingLeafReader(
    private val delegate: LeafReader,
    ordinalMap: IntArray,
    srcConfig: TaxonomyFacetsConfig,
) : LeafReader() {
    private val ordinalMap: IntArray = ordinalMap.copyOf()

    private val facetFields: Set<String> = buildSet {
        add(SortedSetFacetCounts.DEFAULT_FIELD)
        for (dc in srcConfig.dimConfigs().values) {
            add(dc.indexFieldName)
        }
    }

    override val maxDoc: Int get() = delegate.maxDoc

    override val numDocs: Int get() = delegate.numDocs

    override val liveDocs: Bits? get() = delegate.liveDocs

    override val fieldInfos: FieldInfos get() = delegate.fieldInfos

    override val hasBlocks: Boolean get() = delegate.hasBlocks

    override val primaryNumericIndexSort: PrimaryNumericIndexSort? get() = delegate.primaryNumericIndexSort

    override fun singleValuedNumericDocValues(field: String): NumericDocValues? =
        delegate.singleValuedNumericDocValues(field)

    override fun terms(field: String): Terms? = delegate.terms(field)

    override fun norms(field: String): NumericDocValues? = delegate.norms(field)

    override fun storedFields(): StoredFields = delegate.storedFields()

    override fun floatVectorValues(field: String): FloatVectorValues? = delegate.floatVectorValues(field)

    override fun byteVectorValues(field: String): ByteVectorValues? = delegate.byteVectorValues(field)

    override fun float16VectorValues(field: String): Float16VectorValues? = delegate.float16VectorValues(field)

    override fun numericDocValues(field: String): NumericDocValues? = delegate.numericDocValues(field)

    override fun binaryDocValues(field: String): BinaryDocValues? = delegate.binaryDocValues(field)

    override fun sortedDocValues(field: String): SortedDocValues? = delegate.sortedDocValues(field)

    override fun sortedSetDocValues(field: String): SortedSetDocValues? = delegate.sortedSetDocValues(field)

    override fun sortedNumericDocValues(field: String): SortedNumericDocValues? {
        val original = delegate.sortedNumericDocValues(field) ?: return null
        if (field !in facetFields) return original
        val map = ordinalMap
        return object : SortedNumericDocValues() {
            override fun docID(): Int = original.docID()

            override fun nextDoc(): Int = original.nextDoc()

            override fun advance(target: Int): Int = original.advance(target)

            override fun cost(): Long = original.cost()

            override fun advanceExact(target: Int): Boolean = original.advanceExact(target)

            override fun longValues(): LongArray {
                val src = original.longValues()
                return LongArray(src.size) { i -> map[src[i].toInt()].toLong() }.also { it.sort() }
            }
        }
    }

    override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? =
        delegate.longPointRange(field, minValue, maxValue)

    override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? =
        delegate.doublePointRange(field, minValue, maxValue)

    override fun latLonPoints(
        field: String,
        boxes: List<IntArray>,
        accept: (lat: Int, lon: Int) -> Boolean,
    ): DocIdSetIterator? = delegate.latLonPoints(field, boxes, accept)

    override fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean =
        delegate.visitPoints(field, visit)

    override fun vectorGraph(field: String): VectorGraph? = delegate.vectorGraph(field)

    /** Returns `null` because remapped ordinals invalidate per-segment cache keys (matching Lucene). */
    public override fun getCoreCacheHelper(): com.oddlyclever.kucene.store.index.IndexReader.CacheHelper? = null

    /** Returns `null` because remapped ordinals invalidate per-segment cache keys (matching Lucene). */
    public override fun getReaderCacheHelper(): com.oddlyclever.kucene.store.index.IndexReader.CacheHelper? = null

    override fun close() {
        delegate.close()
    }
}

/**
 * Utility methods for merging taxonomy-faceted indexes and their sidecar taxonomy directories,
 * matching Apache Lucene's `org.apache.lucene.facet.taxonomy.TaxonomyMergeUtils`.
 */
public object TaxonomyMergeUtils {
    /**
     * Merges [srcTaxoDir] into [destTaxoWriter] using [map], remaps all facet ordinal doc-values
     * fields configured in [srcConfig] while merging [srcIndexDir] into [destIndexWriter], and commits
     * both writers.
     */
    public fun merge(
        srcIndexDir: Directory,
        srcTaxoDir: Directory,
        map: DirectoryTaxonomyWriter.OrdinalMap,
        destIndexWriter: Lucene10IndexWriter,
        destTaxoWriter: DirectoryTaxonomyWriter,
        srcConfig: TaxonomyFacetsConfig,
    ) {
        destTaxoWriter.addTaxonomy(srcTaxoDir, map)
        val ordinalMap = map.getMap()
        val facetFields = buildSet {
            add(SortedSetFacetCounts.DEFAULT_FIELD)
            for (dc in srcConfig.dimConfigs().values) {
                add(dc.indexFieldName)
            }
        }
        destIndexWriter.addIndexesWithDocValuesRemap(srcIndexDir) { fieldName, dv ->
            if (fieldName !in facetFields) {
                dv
            } else {
                when (dv) {
                    is DocValuesField.SortedNumeric -> DocValuesField.SortedNumeric(
                        docs = dv.docs,
                        values = dv.values.map { arr ->
                            LongArray(arr.size) { i -> ordinalMap[arr[i].toInt()].toLong() }.also { it.sort() }
                        },
                    )
                    is DocValuesField.Numeric -> DocValuesField.Numeric(
                        docs = dv.docs,
                        values = LongArray(dv.values.size) { i -> ordinalMap[dv.values[i].toInt()].toLong() },
                    )
                    else -> dv
                }
            }
        }
        destTaxoWriter.commit()
        destIndexWriter.commit()
    }
}

/**
 * Manages synchronized point-in-time pairs of [Lucene10IndexReader] and [DirectoryTaxonomyReader],
 * supporting both near-real-time (NRT) writer-backed reopens and committed directory reopens,
 * matching Apache Lucene's `org.apache.lucene.facet.taxonomy.SearcherTaxonomyManager`.
 *
 * Callers must pair every [acquire] with [release]. Note that calling
 * [DirectoryTaxonomyWriter.replaceTaxonomy] on the managed NRT taxonomy writer invalidates the
 * manager and causes the next refresh to throw [IllegalStateException].
 */
public class SearcherTaxonomyManager private constructor(
    private val indexWriter: Lucene10IndexWriter?,
    private val taxoWriter: DirectoryTaxonomyWriter?,
    private val indexDir: Directory?,
    private val taxoDir: Directory?,
    private val taxoEpoch: Long,
    initialPair: ReaderAndTaxonomy,
    private var lastIndexVersion: Long,
    private var lastCommitGen: Long,
) : AutoCloseable {
    /**
     * Matched point-in-time snapshot of an [indexReader] and its synchronized [taxonomyReader].
     */
    public data class ReaderAndTaxonomy(
        public val indexReader: Lucene10IndexReader,
        public val taxonomyReader: DirectoryTaxonomyReader,
    ) {
        /** Converts this pair to its Lucene-named [SearcherAndTaxonomy] view. */
        public fun toSearcherAndTaxonomy(): SearcherAndTaxonomy =
            SearcherAndTaxonomy(indexReader, taxonomyReader)
    }

    /**
     * Lucene-named counterpart to [ReaderAndTaxonomy], matching Apache Lucene's
     * `SearcherTaxonomyManager.SearcherAndTaxonomy`.
     */
    public data class SearcherAndTaxonomy(
        public val indexReader: Lucene10IndexReader,
        public val taxonomyReader: DirectoryTaxonomyReader,
    ) {
        /** Converts this view back to [ReaderAndTaxonomy]. */
        public fun toReaderAndTaxonomy(): ReaderAndTaxonomy =
            ReaderAndTaxonomy(indexReader, taxonomyReader)
    }

    private class ManagedEntry(
        val pair: ReaderAndTaxonomy,
        var refCount: Int = 1,
    )

    private val active = HashMap<ReaderAndTaxonomy, ManagedEntry>()
    private var current: ManagedEntry
    private var closed: Boolean = false

    init {
        val entry = ManagedEntry(initialPair, refCount = 1)
        active[initialPair] = entry
        current = entry
    }

    /**
     * Creates a near-real-time [SearcherTaxonomyManager] over [indexWriter] and [taxoWriter].
     */
    public constructor(
        indexWriter: Lucene10IndexWriter,
        taxoWriter: DirectoryTaxonomyWriter,
    ) : this(
        indexWriter = indexWriter,
        taxoWriter = taxoWriter,
        indexDir = null,
        taxoDir = null,
        taxoEpoch = taxoWriter.taxonomyEpoch,
        initialPair = run {
            val ir = indexWriter.openReader()
            val tr = try {
                DirectoryTaxonomyReader.open(taxoWriter)
            } catch (t: Throwable) {
                ir.close()
                throw t
            }
            ReaderAndTaxonomy(ir, tr)
        },
        lastIndexVersion = indexWriter.changeVersion,
        lastCommitGen = -1L,
    )

    /**
     * Creates a directory-backed [SearcherTaxonomyManager] over committed [indexDir] and [taxoDir].
     */
    public constructor(
        indexDir: Directory,
        taxoDir: Directory,
    ) : this(
        indexWriter = null,
        taxoWriter = null,
        indexDir = indexDir,
        taxoDir = taxoDir,
        taxoEpoch = -1L,
        initialPair = run {
            val ir = Lucene10IndexReader.open(indexDir)
            val tr = try {
                DirectoryTaxonomyReader.open(taxoDir)
            } catch (t: Throwable) {
                ir.close()
                throw t
            }
            ReaderAndTaxonomy(ir, tr)
        },
        lastIndexVersion = -1L,
        lastCommitGen = -1L,
    ) {
        lastCommitGen = current.pair.indexReader.commit.generation
    }

    /**
     * Acquires the current synchronized [ReaderAndTaxonomy] snapshot; callers must return it via
     * [release] when done.
     */
    public fun acquire(): ReaderAndTaxonomy {
        check(!closed) { "this SearcherTaxonomyManager is closed" }
        current.refCount++
        return current.pair
    }

    /** Releases a [ReaderAndTaxonomy] previously obtained from [acquire]. */
    public fun release(pair: ReaderAndTaxonomy) {
        val entry = active[pair] ?: return
        entry.refCount--
        if (entry.refCount <= 0) {
            active.remove(pair)
            closePair(pair)
        }
    }

    /**
     * Refreshes the managed snapshot if the underlying index has changed since the last open/refresh,
     * returning `true` when a new snapshot was installed or `false` if already up to date.
     *
     * Reopens the index reader before the taxonomy reader so every ordinal visible to the index reader
     * is guaranteed to exist in the taxonomy reader.
     *
     * @throws IllegalStateException if [DirectoryTaxonomyWriter.replaceTaxonomy] was called on the NRT writer.
     */
    public fun maybeRefresh(): Boolean {
        check(!closed) { "this SearcherTaxonomyManager is closed" }
        val newPair: ReaderAndTaxonomy
        if (indexWriter != null && taxoWriter != null) {
            val curVersion = indexWriter.changeVersion
            if (curVersion == lastIndexVersion) return false
            val newIndexReader = indexWriter.openReader()
            val refreshedTaxo = try {
                DirectoryTaxonomyReader.openIfChanged(current.pair.taxonomyReader)
            } catch (t: Throwable) {
                newIndexReader.close()
                throw t
            }
            if (refreshedTaxo != null && taxoWriter.taxonomyEpoch != taxoEpoch) {
                refreshedTaxo.close()
                newIndexReader.close()
                throw IllegalStateException(
                    "DirectoryTaxonomyWriter.replaceTaxonomy was called, which is not allowed when using SearcherTaxonomyManager",
                )
            }
            val newTaxoReader = refreshedTaxo ?: try {
                DirectoryTaxonomyReader.open(taxoWriter)
            } catch (t: Throwable) {
                newIndexReader.close()
                throw t
            }
            lastIndexVersion = curVersion
            newPair = ReaderAndTaxonomy(newIndexReader, newTaxoReader)
        } else {
            val iDir = requireNotNull(indexDir)
            val tDir = requireNotNull(taxoDir)
            val latestGen = SegmentInfos.lastCommitGeneration(iDir.listAll())
            if (latestGen == lastCommitGen) return false
            val newIndexReader = Lucene10IndexReader.open(iDir)
            val newTaxoReader = try {
                DirectoryTaxonomyReader.openIfChanged(current.pair.taxonomyReader)
                    ?: DirectoryTaxonomyReader.open(tDir)
            } catch (t: Throwable) {
                newIndexReader.close()
                throw t
            }
            lastCommitGen = newIndexReader.commit.generation
            newPair = ReaderAndTaxonomy(newIndexReader, newTaxoReader)
        }

        val oldPair = current.pair
        val newEntry = ManagedEntry(newPair, refCount = 1)
        active[newPair] = newEntry
        current = newEntry
        release(oldPair)
        return true
    }

    /**
     * Blocking variant of [maybeRefresh], identical to [maybeRefresh] in pure Kotlin Multiplatform.
     */
    public fun maybeRefreshBlocking(): Boolean = maybeRefresh()

    override fun close() {
        if (closed) return
        closed = true
        release(current.pair)
    }

    private fun closePair(pair: ReaderAndTaxonomy) {
        var firstError: Throwable? = null
        try {
            pair.indexReader.close()
        } catch (t: Throwable) {
            firstError = t
        }
        try {
            pair.taxonomyReader.close()
        } catch (t: Throwable) {
            if (firstError == null) firstError = t else firstError.addSuppressed(t)
        }
        if (firstError != null) throw firstError
    }
}

/**
 * A [DirectoryTaxonomyWriter] allowing callers to attach custom [IndexableField]s to each newly
 * indexed category ordinal document via [ordinalDataAppender], and to re-index all existing
 * categories with updated ordinal data via [reindexWithNewOrdinalData] while preserving ordinals,
 * matching Apache Lucene's
 * `org.apache.lucene.facet.taxonomy.directory.ReindexingEnrichedDirectoryTaxonomyWriter`.
 */
public open class ReindexingEnrichedDirectoryTaxonomyWriter(
    directory: Directory,
    private var ordinalDataAppender: ((categoryPath: List<String>, fields: MutableList<IndexableField>) -> Unit)? = null,
) : DirectoryTaxonomyWriter(directory) {

    override fun enrichOrdinalDocument(
        fields: MutableList<IndexableField>,
        categoryPath: List<String>,
    ) {
        ordinalDataAppender?.invoke(categoryPath, fields)
    }

    /**
     * Deletes the existing taxonomy documents and recreates the index using [ordinalDataAppender],
     * adding categories in exact ordinal order `0 until size` so ordinal IDs remain identical for
     * existing main-index documents.
     */
    public fun reindexWithNewOrdinalData(
        ordinalDataAppender: ((categoryPath: List<String>, fields: MutableList<IndexableField>) -> Unit)?,
    ) {
        ensureOpen()
        this.ordinalDataAppender = ordinalDataAppender

        val ordinalToPath = openReader().use { reader ->
            List(reader.size) { ord -> reader.getPath(ord) ?: emptyList() }
        }

        deleteAll()
        for (categoryPath in ordinalToPath) {
            addCategory(categoryPath)
        }
        commit()
    }
}
