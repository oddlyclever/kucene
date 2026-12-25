package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.ArrayDocIdSetIterator
import com.oddlyclever.kucene.compat.lucene.ArrayNumericDocValues
import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.SegmentValueReaders
import com.oddlyclever.kucene.compat.lucene.Lucene102BinarizedFieldVectors
import com.oddlyclever.kucene.compat.lucene.Lucene102BinaryQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene104HnswScalarQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene104ScalarQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99QuantizedFieldVectors
import com.oddlyclever.kucene.compat.lucene.Lucene99ScalarQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene9xHnswVectorsFormats
import com.oddlyclever.kucene.compat.lucene.FieldVectors
import com.oddlyclever.kucene.compat.lucene.Lucene99HnswVectorsFormat
import com.oddlyclever.kucene.compat.lucene.QuantizedFieldVectors
import com.oddlyclever.kucene.compat.lucene.SortMissingValue
import com.oddlyclever.kucene.compat.lucene.SortType
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipper
import com.oddlyclever.kucene.store.index.PointValues
import com.oddlyclever.kucene.store.index.TermVectors
import com.oddlyclever.kucene.store.index.Float16VectorValues
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.PrimaryNumericIndexSort
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import com.oddlyclever.kucene.store.index.VectorGraph
import com.oddlyclever.kucene.compat.lucene.DocValuesType as ApacheDocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo as ApacheFieldInfo
import com.oddlyclever.kucene.compat.lucene.IndexOptions as ApacheIndexOptions
import com.oddlyclever.kucene.compat.lucene.StoredValue as ApacheStoredValue
import com.oddlyclever.kucene.compat.lucene.VectorEncoding as ApacheVectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as ApacheSimilarity
import com.oddlyclever.kucene.store.index.DocValuesType as StoreDocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions as StoreIndexOptions
import com.oddlyclever.kucene.store.index.StoredValue as StoreStoredValue
import com.oddlyclever.kucene.store.index.VectorEncoding as StoreVectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind as StoreSimilarity

/**
 * Presents one Lucene 10 segment as kucene-store's [LeafReader], so kucene-core's `IndexSearcher` (and
 * everything built on it: boolean, phrase, fuzzy and range queries, sorting, highlighting) runs over
 * Lucene-written and Kucene-written Lucene 10 indexes.
 *
 * Terms of Lucene 10.3+ segments are decoded once per field, on first use, and served from memory.
 * Point ranges answer for one-dimensional `IntPoint`, `LongPoint`, and `DoublePoint` fields.
 */
public class Lucene10LeafReader internal constructor(internal val segment: Lucene10SegmentReader) : com.oddlyclever.kucene.store.index.CodecReader() {
    /** The segment this reader reads, like Lucene's `SegmentReader.getSegmentInfo`. */
    public fun getSegmentInfo(): com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo = segment.commit

    private val values = SegmentValueReaders(segment.fieldInfos, segment.docValues, segment.points, segment.termVectors)
    private val termsCache = HashMap<String, Terms?>()
    private val vectorsCache = HashMap<String, FloatVectorValues?>()
    private val byteVectorsCache = HashMap<String, ByteVectorValues?>()
    private val float16VectorsCache = HashMap<String, Float16VectorValues?>()
    private val graphCache = HashMap<String, VectorGraph?>()

    override val maxDoc: Int get() = segment.maxDoc

    override val numDocs: Int get() = segment.maxDoc - (segment.liveDocs?.deletedCount ?: 0)

    // As Lucene's Lucene90LiveDocsFormat, live docs read from a segment can also iterate live and deleted documents.
    override val liveDocs: Bits? = segment.liveDocs?.let { live ->
        object : com.oddlyclever.kucene.store.index.LiveDocs {
            override val length: Int get() = live.maxDoc
            override fun get(index: Int): Boolean = live.isLive(index)
            override fun liveDocsIterator(): DocIdSetIterator = ArrayDocIdSetIterator((0 until live.maxDoc).filter { live.isLive(it) }.toIntArray())
            override fun deletedDocsIterator(): DocIdSetIterator = ArrayDocIdSetIterator((0 until live.maxDoc).filter { !live.isLive(it) }.toIntArray())
            override fun deletedCount(): Int = live.deletedCount
        }
    }

    override val fieldInfos: StoreFieldInfos = StoreFieldInfos(segment.fieldInfos.map { it.toStore() })

    override val hasBlocks: Boolean get() = segment.commit.info.hasBlocks

    override val primaryNumericIndexSort: PrimaryNumericIndexSort?
        get() = when (val primary = segment.commit.info.indexSort?.firstOrNull()) {
            is IndexSortField.Basic -> if (primary.type == SortType.Int || primary.type == SortType.Long) {
                PrimaryNumericIndexSort(
                    field = primary.field,
                    isInt = primary.type == SortType.Int,
                    reverse = primary.reverse,
                    missingValue = missingNumericLong(primary.missing),
                )
            } else {
                null
            }
            is IndexSortField.SortedNumeric -> if (primary.type == SortType.Int || primary.type == SortType.Long) {
                PrimaryNumericIndexSort(
                    field = primary.field,
                    isInt = primary.type == SortType.Int,
                    reverse = primary.reverse,
                    missingValue = missingNumericLong(primary.missing),
                )
            } else {
                null
            }
            else -> null
        }

    private fun missingNumericLong(missing: SortMissingValue?): Long = when (missing) {
        is SortMissingValue.IntValue -> missing.value.toLong()
        is SortMissingValue.LongValue -> missing.value
        else -> 0L
    }

    override fun terms(field: String): Terms? = termsCache.getOrPut(field) {
        val info = segment.fieldInfos[field] ?: return@getOrPut null
        if (info.indexOptions == ApacheIndexOptions.None) null else segment.terms?.storeTerms(info)
    }

    override fun norms(field: String): NumericDocValues? {
        val info = segment.fieldInfos[field] ?: return null
        val norms = segment.norms[info.number] ?: return null
        return ArrayNumericDocValues(norms.docs, norms.values)
    }

    override fun storedFields(): StoredFields = object : StoredFields {
        override fun document(docId: Int): StoredDocument = StoredDocument(segment.document(docId).mapNotNull { v ->
            val info = segment.fieldInfos.byNumber(v.fieldNumber) ?: return@mapNotNull null
            StoredFieldEntry(info.name, v.value.toStore())
        })
    }

    override fun numericDocValues(field: String): NumericDocValues? = values.numericDocValues(field)

    override fun sortedDocValues(field: String): SortedDocValues? = values.sortedDocValues(field)

    override fun binaryDocValues(field: String): BinaryDocValues? = values.binaryDocValues(field)

    override fun sortedNumericDocValues(field: String): SortedNumericDocValues? = values.sortedNumericDocValues(field)

    override fun singleValuedNumericDocValues(field: String): NumericDocValues? = values.singleValuedNumericDocValues(field)

    override fun sortedSetDocValues(field: String): SortedSetDocValues? = values.sortedSetDocValues(field)

    override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? =
        values.longPointRange(field, minValue, maxValue)

    override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? =
        values.doublePointRange(field, minValue, maxValue)

    override fun pointValues(field: String): PointValues? = values.pointValues(field)

    override fun docValuesSkipper(field: String): DocValuesSkipper? = values.docValuesSkipper(field)

    override fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean =
        values.visitPoints(field, visit)

    override fun latLonPoints(field: String, boxes: List<IntArray>, accept: (lat: Int, lon: Int) -> Boolean): DocIdSetIterator? =
        values.latLonPoints(field, boxes, accept)

    override fun termVectors(): TermVectors = values.termVectors()

    override fun vectorGraph(field: String): VectorGraph? = graphCache.getOrPut(field) {
        val info = segment.fieldInfos[field] ?: return@getOrPut null
        if (info.vectorDimension == 0) return@getOrPut null
        val format = info.attributes["PerFieldKnnVectorsFormat.format"] ?: return@getOrPut null
        val suffix = "${format}_${info.attributes["PerFieldKnnVectorsFormat.suffix"] ?: "0"}"
        val source = segment.source ?: return@getOrPut null
        val data = if (format in Lucene9xHnswVectorsFormats.FORMAT_NAMES) {
            lucene9xVectors(format, suffix)[info.number]?.graph
        } else {
            Lucene99HnswVectorsFormat.read(source, segment.commit.info, suffix)[info.number]
        } ?: return@getOrPut null
        if (data.numLevels == 0) return@getOrPut null
        object : VectorGraph {
            override val numLevels: Int get() = data.numLevels
            override val entryNode: Int get() = if (data.numLevels > 1) data.nodesByLevel[data.numLevels - 1][0] else 0

            override fun neighbors(level: Int, node: Int): IntArray {
                if (level == 0) return data.neighbors[0][node]
                val at = data.nodesByLevel[level].binarySearchInts(node)
                return if (at < 0) IntArray(0) else data.neighbors[level][at]
            }
        }
    }

    override fun floatVectorValues(field: String): FloatVectorValues? = vectorsCache.getOrPut(field) {
        val info = segment.fieldInfos[field] ?: return@getOrPut null
        if (info.vectorDimension == 0 || info.vectorEncoding != ApacheVectorEncoding.Float32) return@getOrPut null
        val format = info.attributes["PerFieldKnnVectorsFormat.format"] ?: return@getOrPut null
        val suffix = "${format}_${info.attributes["PerFieldKnnVectorsFormat.suffix"] ?: "0"}"
        val source = segment.source ?: return@getOrPut null
        val fv = flatVectors(source, format, suffix, info.number) ?: return@getOrPut null
        if (fv.docs.isEmpty() && format == Lucene99ScalarQuantizedVectorsFormat.HNSW_FORMAT_NAME) {
            val qfv = lucene99QuantizedVectors(source, suffix)[info.number]
            if (qfv != null && qfv.docs.isNotEmpty()) {
                return@getOrPut object : FloatVectorValues() {
                    override fun dimension(): Int = qfv.dimension
                    override fun size(): Int = qfv.docs.size
                    override fun vectorValue(ord: Int): FloatArray = qfv.dequantize(ord)
                    override fun ordToDoc(ord: Int): Int = qfv.docs[ord]
                }
            }
        }
        object : FloatVectorValues() {
            override fun dimension(): Int = fv.dimension
            override fun size(): Int = fv.docs.size
            override fun vectorValue(ord: Int): FloatArray = fv.floatVectors!![ord]
            override fun ordToDoc(ord: Int): Int = fv.docs[ord]
        }
    }

    override fun floatVectorScorer(field: String, target: FloatArray): ((Int) -> Float)? {
        val info = segment.fieldInfos[field] ?: return null
        if (info.vectorDimension == 0 || info.vectorEncoding != ApacheVectorEncoding.Float32) return null
        val format = info.attributes["PerFieldKnnVectorsFormat.format"] ?: return null
        val suffix = "${format}_${info.attributes["PerFieldKnnVectorsFormat.suffix"] ?: "0"}"
        val source = segment.source ?: return null
        return when (format) {
            Lucene99ScalarQuantizedVectorsFormat.HNSW_FORMAT_NAME ->
                lucene99QuantizedVectors(source, suffix)[info.number]?.takeIf { it.hasQuantizer }?.scorer(target)
            Lucene102BinaryQuantizedVectorsFormat.HNSW_FORMAT_NAME ->
                lucene102BinarizedVectors(source, suffix)[info.number]?.takeIf { it.docs.isNotEmpty() }?.scorer(target)
            Lucene104HnswScalarQuantizedVectorsFormat.NAME ->
                lucene104QuantizedVectors(source, suffix)[info.number]?.takeIf { it.docs.isNotEmpty() }?.scorer(target)
            else -> null
        }
    }

    override fun float16VectorScorer(field: String, target: ShortArray): ((Int) -> Float)? {
        val info = segment.fieldInfos[field] ?: return null
        if (info.vectorDimension == 0 || info.vectorEncoding != ApacheVectorEncoding.Float16) return null
        val format = info.attributes["PerFieldKnnVectorsFormat.format"] ?: return null
        if (format != Lucene104HnswScalarQuantizedVectorsFormat.NAME) return null
        val suffix = "${format}_${info.attributes["PerFieldKnnVectorsFormat.suffix"] ?: "0"}"
        val source = segment.source ?: return null
        return lucene104QuantizedVectors(source, suffix)[info.number]?.takeIf { it.docs.isNotEmpty() }?.scorer(target)
    }

    override fun byteVectorValues(field: String): ByteVectorValues? = byteVectorsCache.getOrPut(field) {
        val info = segment.fieldInfos[field] ?: return@getOrPut null
        if (info.vectorDimension == 0 || info.vectorEncoding != ApacheVectorEncoding.Byte) return@getOrPut null
        val format = info.attributes["PerFieldKnnVectorsFormat.format"] ?: return@getOrPut null
        val suffix = "${format}_${info.attributes["PerFieldKnnVectorsFormat.suffix"] ?: "0"}"
        val source = segment.source ?: return@getOrPut null
        val fv = flatVectors(source, format, suffix, info.number) ?: return@getOrPut null
        object : ByteVectorValues() {
            override fun dimension(): Int = fv.dimension
            override fun size(): Int = fv.docs.size
            override fun vectorValue(ord: Int): ByteArray = fv.byteVectors!![ord]
            override fun ordToDoc(ord: Int): Int = fv.docs[ord]
        }
    }

    override fun float16VectorValues(field: String): Float16VectorValues? = float16VectorsCache.getOrPut(field) {
        val info = segment.fieldInfos[field] ?: return@getOrPut null
        if (info.vectorDimension == 0 || info.vectorEncoding != ApacheVectorEncoding.Float16) return@getOrPut null
        val format = info.attributes["PerFieldKnnVectorsFormat.format"] ?: return@getOrPut null
        val suffix = "${format}_${info.attributes["PerFieldKnnVectorsFormat.suffix"] ?: "0"}"
        val source = segment.source ?: return@getOrPut null
        val fv = Lucene99FlatVectorsFormat.read(source, segment.commit.info, suffix)[info.number] ?: return@getOrPut null
        object : Float16VectorValues() {
            override fun dimension(): Int = fv.dimension
            override fun size(): Int = fv.docs.size
            override fun vectorValue(ord: Int): ShortArray = fv.float16Vectors!![ord]
            override fun ordToDoc(ord: Int): Int = fv.docs[ord]
        }
    }

    private val lucene9xVectorsCache = HashMap<String, Map<Int, Lucene9xHnswVectorsFormats.FieldData>>()
    private val lucene99QuantizedCache = HashMap<String, Map<Int, Lucene99QuantizedFieldVectors>>()
    private val lucene102BinarizedCache = HashMap<String, Map<Int, Lucene102BinarizedFieldVectors>>()
    private val lucene104QuantizedCache = HashMap<String, Map<Int, QuantizedFieldVectors>>()

    /** The vectors and graphs of a Lucene 9.0-9.8 vectors format, read once per format and suffix. */
    private fun lucene9xVectors(format: String, suffix: String): Map<Int, Lucene9xHnswVectorsFormats.FieldData> =
        lucene9xVectorsCache.getOrPut(suffix) {
            Lucene9xHnswVectorsFormats.read(segment.source!!, segment.commit.info, format, suffix)
        }

    private fun lucene99QuantizedVectors(source: com.oddlyclever.kucene.store.Directory, suffix: String): Map<Int, Lucene99QuantizedFieldVectors> =
        lucene99QuantizedCache.getOrPut(suffix) {
            Lucene99ScalarQuantizedVectorsFormat.read(source, segment.commit.info, suffix)
        }

    private fun lucene102BinarizedVectors(source: com.oddlyclever.kucene.store.Directory, suffix: String): Map<Int, Lucene102BinarizedFieldVectors> =
        lucene102BinarizedCache.getOrPut(suffix) {
            Lucene102BinaryQuantizedVectorsFormat.read(source, segment.commit.info, suffix)
        }

    private fun lucene104QuantizedVectors(source: com.oddlyclever.kucene.store.Directory, suffix: String): Map<Int, QuantizedFieldVectors> =
        lucene104QuantizedCache.getOrPut(suffix) {
            Lucene104ScalarQuantizedVectorsFormat.read(source, segment.commit.info, suffix)
        }

    private fun flatVectors(source: com.oddlyclever.kucene.store.Directory, format: String, suffix: String, field: Int): FieldVectors? =
        if (format in Lucene9xHnswVectorsFormats.FORMAT_NAMES) {
            lucene9xVectors(format, suffix)[field]?.vectors
        } else {
            Lucene99FlatVectorsFormat.read(source, segment.commit.info, suffix)[field]
        }

    override fun close() {
        segment.close()
    }
}

/** Opens [Lucene10IndexReader]'s segments as a kucene-store [IndexReader]; closing it closes the segments. */
public fun Lucene10IndexReader.asStoreReader(): Lucene10StoreReader = Lucene10StoreReader(this)

/**
 * A [Lucene10IndexReader] as a store [IndexReader], for searching with core's `IndexSearcher`. Like Lucene's
 * `StandardDirectoryReader`, it exposes the commit point it reads ([getSegmentInfos], [getVersion]).
 */
public class Lucene10StoreReader internal constructor(public val lucene10Reader: Lucene10IndexReader) : IndexReader() {
    private val leafContexts: List<LeafReaderContext> = buildList {
        var base = 0
        for ((ord, seg) in lucene10Reader.segments.withIndex()) {
            add(LeafReaderContext(Lucene10LeafReader(seg), ord, base))
            base += seg.maxDoc
        }
    }

    override fun leaves(): List<LeafReaderContext> = leafContexts

    /** The segment infos this reader reads, like Lucene's `StandardDirectoryReader.getSegmentInfos`. */
    public fun getSegmentInfos(): com.oddlyclever.kucene.compat.lucene.SegmentInfos = lucene10Reader.commit

    /** The version of the index this reader reads, like Lucene's `DirectoryReader.getVersion`. */
    public fun getVersion(): Long = lucene10Reader.commit.version

    override fun doClose(): Unit = lucene10Reader.close()
}

/** A Lucene 10.3+ field's terms decoded into memory, in unsigned byte order. */
internal class MaterializedTerms(
    private val entries: List<Pair<ByteArray, TermPostings>>,
    private val docCount: Int,
    private val sumTotalTermFreq: Long,
) : Terms() {
    override fun size(): Long = entries.size.toLong()

    override fun docCount(): Int = docCount

    override fun sumTotalTermFreq(): Long = sumTotalTermFreq

    override fun iterator(): TermsEnum = object : TermsEnum() {
        private var i = -1

        override fun next(): String? {
            i++
            return if (i < entries.size) entries[i].first.decodeToString() else null
        }

        override fun seekCeil(term: String): SeekStatus {
            val target = term.encodeToByteArray()
            var lo = 0
            var hi = entries.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val c = TrieWriter.compareUnsigned(entries[mid].first, target)
                when {
                    c < 0 -> lo = mid + 1
                    c > 0 -> hi = mid - 1
                    else -> {
                        i = mid
                        return SeekStatus.FOUND
                    }
                }
            }
            i = lo
            return if (lo >= entries.size) SeekStatus.END else SeekStatus.NOT_FOUND
        }

        override fun term(): String = entries[i].first.decodeToString()

        override fun docFreq(): Int = entries[i].second.docs.size

        override fun totalTermFreq(): Long = entries[i].second.freqs?.sumOf { it.toLong() } ?: entries[i].second.docs.size.toLong()

        override fun postings(flags: Int): PostingsEnum = ArrayPostingsEnum(entries[i].second)

        override fun impacts(flags: Int): ImpactsEnum = ArrayPostingsEnum(entries[i].second)
    }
}

private fun IntArray.binarySearchInts(key: Int): Int {
    var lo = 0
    var hi = size - 1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        when {
            this[mid] < key -> lo = mid + 1
            this[mid] > key -> hi = mid - 1
            else -> return mid
        }
    }
    return -1
}

private fun ApacheStoredValue.toStore(): StoreStoredValue = when (this) {
    is ApacheStoredValue.Text -> StoreStoredValue.Text(value)
    is ApacheStoredValue.Bytes -> StoreStoredValue.Binary(value)
    is ApacheStoredValue.IntValue -> StoreStoredValue.IntVal(value)
    is ApacheStoredValue.LongValue -> StoreStoredValue.LongVal(value)
    is ApacheStoredValue.FloatValue -> StoreStoredValue.FloatVal(value)
    is ApacheStoredValue.DoubleValue -> StoreStoredValue.DoubleVal(value)
}

internal fun ApacheFieldInfo.toStore(): StoreFieldInfo = StoreFieldInfo(
    name = name,
    number = number,
    indexOptions = when (indexOptions) {
        ApacheIndexOptions.None -> StoreIndexOptions.NONE
        ApacheIndexOptions.Docs -> StoreIndexOptions.DOCS
        ApacheIndexOptions.DocsAndFreqs, ApacheIndexOptions.DocsAndCustomFreqs -> StoreIndexOptions.DOCS_AND_FREQS
        ApacheIndexOptions.DocsAndFreqsAndPositions -> StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS
        ApacheIndexOptions.DocsAndFreqsAndPositionsAndOffsets -> StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
    },
    storeTermVector = storeTermVectors,
    omitNorms = omitNorms,
    storePayloads = storePayloads,
    docValuesType = when (docValuesType) {
        ApacheDocValuesType.None -> StoreDocValuesType.NONE
        ApacheDocValuesType.Numeric -> StoreDocValuesType.NUMERIC
        ApacheDocValuesType.Binary -> StoreDocValuesType.BINARY
        ApacheDocValuesType.Sorted -> StoreDocValuesType.SORTED
        ApacheDocValuesType.SortedNumeric -> StoreDocValuesType.SORTED_NUMERIC
        ApacheDocValuesType.SortedSet -> StoreDocValuesType.SORTED_SET
    },
    vectorDimension = vectorDimension,
    vectorEncoding = when (vectorEncoding) {
        ApacheVectorEncoding.Byte -> StoreVectorEncoding.BYTE
        ApacheVectorEncoding.Float32 -> StoreVectorEncoding.FLOAT32
        ApacheVectorEncoding.Float16 -> StoreVectorEncoding.FLOAT16
    },
    vectorSimilarity = when (vectorSimilarity) {
        ApacheSimilarity.Euclidean -> StoreSimilarity.EUCLIDEAN
        ApacheSimilarity.DotProduct -> StoreSimilarity.DOT_PRODUCT
        ApacheSimilarity.Cosine -> StoreSimilarity.COSINE
        ApacheSimilarity.MaximumInnerProduct -> StoreSimilarity.MAXIMUM_INNER_PRODUCT
    },
    attributes = attributes,
)

