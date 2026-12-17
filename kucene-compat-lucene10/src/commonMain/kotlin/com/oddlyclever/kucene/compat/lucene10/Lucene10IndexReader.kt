package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene50TermVectorsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene60FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene60PointsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene80DocValuesFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene80NormsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene86PointsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene8xStoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene8xTerms
import com.oddlyclever.kucene.compat.lucene.IndexFormatTooOldException

import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldNorms
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LiveDocs
import com.oddlyclever.kucene.compat.lucene.Lucene90CompoundFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90LiveDocsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90NormsFormat
import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.DocValuesType
import com.oddlyclever.kucene.compat.lucene.Lucene90DocValuesFormat
import com.oddlyclever.kucene.compat.lucene.FieldTermVector
import com.oddlyclever.kucene.compat.lucene.Lucene90PointsFormat
import com.oddlyclever.kucene.compat.lucene.PointsSource
import com.oddlyclever.kucene.compat.lucene.Lucene90StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90TermVectorsFormat
import com.oddlyclever.kucene.compat.lucene.TermVectorsReader
import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.StoredDocumentSource
import com.oddlyclever.kucene.store.Directory
import kotlin.math.ln

/**
 * One segment of a Lucene 10 index, opened for reading.
 *
 * @property docValues every doc-values field's values, keyed by field number, read when the segment opens.
 * @property termVectors optional term vectors reader when any field in the segment stores term vectors.
 */
public class Lucene10SegmentReader internal constructor(
    public val commit: SegmentCommitInfo,
    public val fieldInfos: FieldInfos,
    internal val terms: TermLookup?,
    public val norms: Map<Int, FieldNorms>,
    public val liveDocs: LiveDocs?,
    private val storedFields: StoredDocumentSource,
    private val compound: Directory?,
    public val points: PointsSource? = null,
    public val docValues: Map<Int, DocValuesField> = emptyMap(),
    public val termVectors: TermVectorsReader? = null,
    internal val directory: Directory? = null,
) : AutoCloseable {
    /** Where the segment's per-segment files live: its compound file, or the index directory. */
    internal val source: Directory? get() = compound ?: directory

    /** Documents in the segment, deleted ones included. */
    public val maxDoc: Int get() = commit.info.maxDoc

    /** Returns the doc values of the field named [field], or null if it has none in this segment. */
    public fun docValues(field: String): DocValuesField? = fieldInfos[field]?.let { docValues[it.number] }

    /** Returns [doc]'s stored values. */
    public fun document(doc: Int): List<StoredFieldValue> = storedFields.document(doc)

    /** Returns [doc]'s stored term vectors, or null if none are stored. */
    public fun termVectors(doc: Int): List<FieldTermVector>? = termVectors?.get(doc)

    override fun close() {
        terms?.close()
        points?.close()
        termVectors?.close()
        storedFields.close()
        compound?.close()
    }
}

/** A scored hit: the document's index-wide id (segment base plus segment doc) and its BM25 score. */
public data class ScoredDoc(public val doc: Int, public val score: Float)

/**
 * Opens the latest commit of an index written by any Lucene 9.x or 10.x release or by [Lucene104Codec] (and, on request,
 * Lucene 8.x), and runs
 * BM25 term queries with Lucene's exact scoring arithmetic (k1 = 1.2, b = 0.75, float math, SmallFloat
 * lengths), so scores match Lucene's `IndexSearcher` bit for bit.
 */
public class Lucene10IndexReader private constructor(
    public val commit: SegmentInfos,
    public val segments: List<Lucene10SegmentReader>,
) : AutoCloseable {
    /** Live documents across all segments. */
    public val numDocs: Int get() = segments.sumOf { it.maxDoc - (it.liveDocs?.deletedCount ?: 0) }

    /** Returns the top [n] live documents matching [term] in [field], best first, ties by doc id. */
    public fun termQuery(field: String, term: ByteArray, n: Int = 10): List<ScoredDoc> {
        var docCount = 0L
        var sumTotalTermFreq = 0L
        var docFreq = 0L
        val perSegment = segments.map { seg ->
            val stats = seg.terms?.stats(field)
            if (stats != null) {
                docCount += stats.first
                sumTotalTermFreq += stats.second
            }
            val info = seg.fieldInfos[field]
            val hit = if (stats != null && info != null) seg.terms.lookup(info, term) else null
            if (hit != null) docFreq += hit.docFreq
            Triple(seg, info, hit)
        }
        if (docFreq == 0L) return emptyList()
        val idf = ln(1 + (docCount - docFreq + 0.5) / (docFreq + 0.5)).toFloat()
        val avgdl = (sumTotalTermFreq / docCount.toDouble()).toFloat()
        val k1 = 1.2f
        val b = 0.75f
        val cache = FloatArray(256) { 1f / (k1 * ((1 - b) + b * byte4ToInt(it) / avgdl)) }
        val weight = idf
        val hits = ArrayList<ScoredDoc>()
        var base = 0
        for ((seg, info, hit) in perSegment) {
            if (info != null && hit != null) {
                val postings = hit.postings
                val norms = seg.norms[info.number]
                for (i in postings.docs.indices) {
                    val doc = postings.docs[i]
                    if (seg.liveDocs?.isLive(doc) == false) continue
                    val freq = (postings.freqs?.get(i) ?: 1).toFloat()
                    val norm = norms?.get(doc) ?: 1L
                    val normInverse = cache[norm.toInt() and 0xFF]
                    hits += ScoredDoc(base + doc, weight - weight / (1f + freq * normInverse))
                }
            }
            base += seg.maxDoc
        }
        return hits.sortedWith(compareByDescending<ScoredDoc> { it.score }.thenBy { it.doc }).take(n)
    }

    /**
     * Returns sorted index-wide live document IDs containing at least one point inside the inclusive
     * box `[lowerInclusive, upperInclusive]` for [field].
     */
    public fun pointRangeQuery(field: String, lowerInclusive: ByteArray, upperInclusive: ByteArray): IntArray {
        val hits = ArrayList<Int>()
        var base = 0
        for (seg in segments) {
            val pv = seg.points?.get(field)
            if (pv != null) {
                for (doc in pv.rangeQuery(lowerInclusive, upperInclusive)) {
                    if (seg.liveDocs?.isLive(doc) != false) {
                        hits += base + doc
                    }
                }
            }
            base += seg.maxDoc
        }
        return hits.toIntArray()
    }

    /** Returns the term vectors for global document ID [doc], or null if none are stored. */
    public fun termVectors(doc: Int): List<FieldTermVector>? {
        var remaining = doc
        for (seg in segments) {
            if (remaining < seg.maxDoc) return seg.termVectors(remaining)
            remaining -= seg.maxDoc
        }
        throw IndexOutOfBoundsException("Doc $doc out of range [0, ${segments.sumOf { it.maxDoc }})")
    }

    override fun close() {
        segments.forEach { it.close() }
    }

    /**
     * The commit this reader opened, like Lucene's `DirectoryReader.getIndexCommit`; `null` for a near-real-time
     * reader that read no `segments_N` file.
     */
    public fun getIndexCommit(dir: Directory): com.oddlyclever.kucene.store.index.IndexCommit? =
        if (commit.segmentsFileName == null) null else ReaderCommit(commit, dir)

    /** A commit as a reader sees it, like Lucene's `StandardDirectoryReader.ReaderCommit`: it cannot be deleted. */
    private class ReaderCommit(private val infos: SegmentInfos, private val dir: Directory) : com.oddlyclever.kucene.store.index.IndexCommit() {
        override fun getSegmentsFileName(): String = infos.segmentsFileName!!
        override fun getFileNames(): Collection<String> = infos.files(true)
        override fun getDirectory(): Directory = dir
        override fun delete(): Unit = throw UnsupportedOperationException("This IndexCommit does not support deletions")
        override fun isDeleted(): Boolean = false
        override fun getSegmentCount(): Int = infos.size()
        override fun getGeneration(): Long = infos.generation
        override fun getUserData(): Map<String, String> = infos.userData
        override fun toString(): String = "StandardDirectoryReader.ReaderCommit(${getSegmentsFileName()} files=${getFileNames()})"
    }

    public companion object {
        /**
         * Every commit in [dir], oldest first, like Lucene's `DirectoryReader.listCommits`.
         *
         * @throws com.oddlyclever.kucene.store.index.IndexNotFoundException when [dir] holds no `segments_N` file.
         */
        public fun listCommits(dir: Directory): List<com.oddlyclever.kucene.store.index.IndexCommit> {
            val names = dir.listAll().filter { it.startsWith("segments_") }
            val commits = names.map { ReaderCommit(SegmentInfos.readCommit(dir, it, Lucene104Codec.segmentInfoReader, minSupportedMajorVersion = MIN_SUPPORTED_MAJOR), dir) }
                .sortedBy { it.getGeneration() }
            if (commits.isEmpty()) throw com.oddlyclever.kucene.store.index.IndexNotFoundException("no segments* file found in $dir: files: ${dir.listAll().toList()}")
            return commits
        }

        /** Lucene's `Version.MIN_SUPPORTED_MAJOR`: the oldest major version an index opened by default may derive from. */
        public const val MIN_SUPPORTED_MAJOR: Int = 9

        /**
         * Opens the latest commit in [dir], refusing segments derived from a Lucene major version before
         * [MIN_SUPPORTED_MAJOR], like Lucene's `DirectoryReader.open(Directory)`.
         *
         * @throws IndexFormatTooOldException if a segment derives from Lucene 8 or earlier, or uses a Lucene codec this
         *   module does not know (an old default codec that moved, as Lucene reports it).
         */
        public fun open(dir: Directory): Lucene10IndexReader = open(dir, MIN_SUPPORTED_MAJOR)

        /**
         * Opens the latest commit in [dir], read-only, accepting segments derived from Lucene
         * [minSupportedMajorVersion] or later, like Lucene's `DirectoryReader.open(Directory, int, Comparator)`.
         * Passing 8 opens indexes written by Lucene 8.x.
         *
         * @throws IndexFormatTooOldException if a segment derives from a major version below [minSupportedMajorVersion].
         */
        public fun open(dir: Directory, minSupportedMajorVersion: Int): Lucene10IndexReader {
            val infos = SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader, minSupportedMajorVersion = minSupportedMajorVersion)
            return Lucene10IndexReader(infos, infos.segments.map { openSegment(dir, it) })
        }

        /**
         * Opens [commit] read-only, accepting segments derived from Lucene [minSupportedMajorVersion] or later,
         * like Lucene's `DirectoryReader.open(IndexCommit, int, Comparator)`.
         *
         * @throws IndexFormatTooOldException if a segment derives from a major version below [minSupportedMajorVersion].
         */
        public fun open(commit: com.oddlyclever.kucene.store.index.IndexCommit, minSupportedMajorVersion: Int): Lucene10IndexReader {
            val dir = commit.getDirectory()
            val infos = SegmentInfos.readCommit(dir, commit.getSegmentsFileName(), Lucene104Codec.segmentInfoReader, minSupportedMajorVersion = minSupportedMajorVersion)
            return Lucene10IndexReader(infos, infos.segments.map { openSegment(dir, it) })
        }

        /**
         * Opens the segments [infos] lists in [dir], with their committed deletes, like Lucene's
         * `StandardDirectoryReader.open(Directory, SegmentInfos, ...)`; replicas open infos received from a primary.
         */
        public fun open(dir: Directory, infos: SegmentInfos): Lucene10IndexReader = of(dir, infos, emptyMap())

        /** Opens [segments] of [dir] as one reader, without reading `segments_N`; used for near-real-time readers. */
        internal fun of(dir: Directory, infos: SegmentInfos, liveDocs: Map<String, LiveDocs>): Lucene10IndexReader =
            Lucene10IndexReader(infos, infos.segments.map { openSegment(dir, it, liveDocs[it.info.name]) })

        /**
         * Opens one segment of a Lucene 10 index in [dir], with [liveOverride] in place of its committed
         * live docs when given.
         */
        /** The postings format a codec writes by default, for fields without a per-field format attribute. */
        private fun defaultPostingsFormat(codecName: String): String = when (codecName) {
            in Lucene104Codec.LUCENE90_READABLE -> "Lucene90"
            "Lucene99" -> "Lucene99"
            "Lucene912", "Lucene100" -> "Lucene912"
            "Lucene101" -> "Lucene101"
            "Lucene103" -> "Lucene103"
            else -> "Lucene104"
        }

        internal fun openSegment(dir: Directory, sci: SegmentCommitInfo, liveOverride: LiveDocs? = null): Lucene10SegmentReader {
            val si = sci.info
            if (si.codecName in Lucene104Codec.LUCENE8_READABLE) return openLucene8Segment(dir, sci, liveOverride)
            val compound = if (si.isCompoundFile) Lucene90CompoundFormat.open(dir, si) else null
            val source = compound ?: dir
            // Doc-values updates leave a newer generation of field infos beside the segment, outside any compound file.
            val lucene90FieldInfos = si.codecName == "Lucene90" || si.codecName == "Lucene91" || si.codecName == "Lucene92"
            val fieldInfos = if (sci.fieldInfosGen != -1L) {
                val gen = sci.fieldInfosGen.toString(36)
                if (lucene90FieldInfos) com.oddlyclever.kucene.compat.lucene9.Lucene90FieldInfosFormat.read(dir, si, gen) else Lucene94FieldInfosFormat.read(dir, si, gen)
            } else {
                if (lucene90FieldInfos) com.oddlyclever.kucene.compat.lucene9.Lucene90FieldInfosFormat.read(source, si) else Lucene94FieldInfosFormat.read(source, si)
            }
            val norms = if (fieldInfos.any { it.hasNorms }) Lucene90NormsFormat.read(source, si) else emptyMap()
            val terms: TermLookup? = if (fieldInfos.any { it.indexOptions != IndexOptions.None }) {
                PerFieldTermLookup.open(source, si, fieldInfos, defaultPostingsFormat(si.codecName))
            } else {
                null
            }
            val liveDocs = liveOverride ?: if (sci.delGen != -1L) Lucene90LiveDocsFormat.read(dir, sci) else null
            val points = if (fieldInfos.any { it.pointDimensionCount > 0 }) Lucene90PointsFormat.open(source, si, fieldInfos) else null
            val docValues = readDocValues(dir, source, si, fieldInfos)
            val termVectors = if (fieldInfos.any { it.storeTermVectors }) {
                Lucene90TermVectorsFormat.open(source, si, fieldInfos)
            } else {
                null
            }
            return Lucene10SegmentReader(sci, fieldInfos, terms, norms, liveDocs, Lucene90StoredFieldsFormat.open(source, si), compound, points, docValues, termVectors, dir)
        }

        /**
         * Opens one segment written by a Lucene 8.x codec (`Lucene80` to `Lucene87`) with the read-only formats of
         * Lucene 10.6's `lucene-backward-codecs`.
         */
        private fun openLucene8Segment(dir: Directory, sci: SegmentCommitInfo, liveOverride: LiveDocs?): Lucene10SegmentReader {
            val si = sci.info
            val compound = if (si.isCompoundFile) com.oddlyclever.kucene.compat.lucene.Lucene50CompoundFormat.open(dir, si) else null
            val source = compound ?: dir
            try {
                val fieldInfos = if (sci.fieldInfosGen != -1L) {
                    Lucene60FieldInfosFormat.read(dir, si, sci.fieldInfosGen.toString(36))
                } else {
                    Lucene60FieldInfosFormat.read(source, si)
                }
                val norms = if (fieldInfos.any { it.hasNorms }) Lucene80NormsFormat.read(source, si, fieldInfos) else emptyMap()
                val terms: TermLookup? = if (fieldInfos.any { it.indexOptions != IndexOptions.None }) Lucene8xTerms.open(source, si, fieldInfos) else null
                val liveDocs = liveOverride ?: if (sci.delGen != -1L) com.oddlyclever.kucene.compat.lucene.Lucene50LiveDocsFormat.read(dir, sci) else null
                val points: PointsSource? = if (fieldInfos.any { it.pointDimensionCount > 0 }) {
                    if (si.codecName == "Lucene80" || si.codecName == "Lucene84") {
                        Lucene60PointsFormat.open(source, si, fieldInfos)
                    } else {
                        Lucene86PointsFormat.open(source, si, fieldInfos)
                    }
                } else {
                    null
                }
                val docValues = readLucene8DocValues(dir, source, si, fieldInfos)
                val termVectors = if (fieldInfos.any { it.storeTermVectors }) Lucene50TermVectorsFormat.open(source, si, fieldInfos) else null
                val storedFields = Lucene8xStoredFieldsFormat.open(source, si, si.codecName)
                return Lucene10SegmentReader(sci, fieldInfos, terms, norms, liveDocs, storedFields, compound, points, docValues, termVectors, dir)
            } catch (e: Throwable) {
                compound?.close()
                throw e
            }
        }

        /** As [readDocValues], for the `Lucene80` doc-values format of Lucene 8.x segments. */
        private fun readLucene8DocValues(dir: Directory, source: Directory, si: SegmentInfo, fieldInfos: FieldInfos): Map<Int, DocValuesField> {
            val groups = fieldInfos.filter { it.docValuesType != DocValuesType.None }.groupBy { f ->
                val format = f.attributes["PerFieldDocValuesFormat.format"] ?: "Lucene80"
                val suffix = f.attributes["PerFieldDocValuesFormat.suffix"] ?: "0"
                Triple(f.docValuesGen, format, suffix)
            }
            val out = LinkedHashMap<Int, DocValuesField>()
            for ((key, fields) in groups) {
                val (gen, format, suffix) = key
                if (format != "Lucene80") throw IllegalArgumentException("Could not load codec '$format'. Did you forget to add lucene-backward-codecs.jar?")
                val values = if (gen == -1L) {
                    Lucene80DocValuesFormat.read(source, si, fieldInfos, "${format}_$suffix")
                } else {
                    Lucene80DocValuesFormat.read(dir, si, fieldInfos, "${gen.toString(36)}_${format}_$suffix")
                }
                for (f in fields) values[f.number]?.let { out[f.number] = it }
            }
            return out
        }

        /**
         * Reads every doc-values field of [si]: fields never updated from the segment's own files in
         * [source], and updated fields from the generation files Lucene writes beside the segment in [dir]
         * (`_N_<gen>_<format>_<suffix>.dvd`), each field from the generation its field info names.
         */
        internal fun readDocValues(dir: Directory, source: Directory, si: SegmentInfo, fieldInfos: FieldInfos): Map<Int, DocValuesField> {
            val groups = fieldInfos.filter { it.docValuesType != DocValuesType.None }.groupBy { f ->
                val format = f.attributes["PerFieldDocValuesFormat.format"] ?: Lucene90DocValuesFormat.NAME
                val suffix = f.attributes["PerFieldDocValuesFormat.suffix"] ?: "0"
                Triple(f.docValuesGen, format, suffix)
            }
            val out = LinkedHashMap<Int, DocValuesField>()
            for ((key, fields) in groups) {
                val (gen, format, suffix) = key
                val values = if (gen == -1L) {
                    Lucene90DocValuesFormat.read(source, si, fieldInfos, "${format}_$suffix")
                } else {
                    Lucene90DocValuesFormat.read(dir, si, fieldInfos, "${gen.toString(36)}_${format}_$suffix")
                }
                for (f in fields) values[f.number]?.let { out[f.number] = it }
            }
            return out
        }

        /** Lucene's `SmallFloat.byte4ToInt`: the field length a BM25 norm byte stands for. */
        public fun byte4ToInt(b: Int): Int {
            val i = b and 0xFF
            val numFree = 255 - longToInt4Max()
            return if (i < numFree) i else numFree + int4ToLong(i - numFree).toInt()
        }

        private fun longToInt4Max(): Int {
            val i = Int.MAX_VALUE.toLong()
            val numBits = 64 - i.countLeadingZeroBits()
            val shift = numBits - 4
            return ((i ushr shift).toInt() and 0x07) or ((shift + 1) shl 3)
        }

        private fun int4ToLong(i: Int): Long {
            val bits = (i and 0x07).toLong()
            val shift = (i ushr 3) - 1
            return if (shift == -1) bits else (bits or 0x08) shl shift
        }
    }
}
