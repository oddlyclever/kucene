package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.ArrayUtil
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.ByteBuffersIndexInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.FileNotFoundStoreException
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.PriorityQueue
import com.oddlyclever.kucene.store.RamUsageEstimator

/**
 * Thrown when segment metadata fails validation for a named segment, matching Apache Lucene's
 * `org.apache.lucene.index.CorruptSegmentInfoException`. The optional [resourceDescription]
 * is passed through to [CorruptIndexException] and exposed via [getResourceDescription].
 */
public open class CorruptSegmentInfoException(
    message: String,
    private val segmentName: String,
    resourceDescription: String? = null,
    cause: Throwable? = null,
) : CorruptIndexException(
    fullMessage = if (resourceDescription != null) "$message (resource=$resourceDescription)" else message,
    originalMessage = message,
    resourceDescriptionValue = resourceDescription,
    cause = cause,
) {
    /** Returns the name of the corrupt segment. */
    public fun getSegmentName(): String = segmentName
}

/**
 * Thrown when no Lucene index exists in the queried directory, matching Apache Lucene's
 * `org.apache.lucene.index.IndexNotFoundException`.
 */
public open class IndexNotFoundException(
    message: String,
    cause: Throwable? = null,
) : FileNotFoundStoreException(message, cause)

/**
 * [TermState] identifying a term by its ordinal within a sorted dictionary, matching Apache
 * Lucene's `org.apache.lucene.index.OrdTermState`.
 */
public open class OrdTermState : TermState() {
    /** Ordinal of the referenced term. */
    public var ord: Long = 0L

    override fun copyFrom(other: TermState) {
        require(other is OrdTermState) { "can not copy from ${other::class.simpleName}" }
        this.ord = other.ord
    }

    override fun clone(): OrdTermState = OrdTermState().also { it.ord = this.ord }

    override fun toString(): String = "OrdTermState ord=$ord"
}

/**
 * Pairs a raw [DataInput] slice and its byte length for delayed or direct stored-field decoding,
 * matching Apache Lucene's `org.apache.lucene.index.StoredFieldDataInput`.
 */
public class StoredFieldDataInput(
    private val input: DataInput,
    private val length: Int,
) {
    /** Wraps an in-memory [ByteArrayDataInput] spanning its remaining bytes. */
    public constructor(input: ByteArrayDataInput) : this(input, input.remaining)

    /** Returns the backing [DataInput]. */
    public fun getDataInput(): DataInput = input

    /** Returns the serialized field byte length. */
    public fun getLength(): Int = length

    override fun equals(other: Any?): Boolean =
        this === other || (other is StoredFieldDataInput && input == other.input && length == other.length)

    override fun hashCode(): Int = 31 * input.hashCode() + length

    override fun toString(): String = "StoredFieldDataInput(in=$input, length=$length)"
}

/**
 * Growable primitive buffer storing `(freq, norm)` postings impacts samples, matching Apache Lucene's
 * `org.apache.lucene.index.FreqAndNormBuffer`.
 */
public class FreqAndNormBuffer {
    /** Term frequencies per sampled document (`0 until size`). */
    public var freqs: IntArray = IntArray(0)

    /** Encoded document norms per sampled document (`0 until size`). */
    public var norms: LongArray = LongArray(0)

    /** Number of valid `(freq, norm)` pairs currently held. */
    public var size: Int = 0

    /** Reallocates internal buffers without preserving old contents if capacity is smaller than [newSize]. */
    public fun growNoCopy(newSize: Int) {
        if (freqs.size < newSize) {
            val target = ArrayUtil.oversize(newSize, Int.SIZE_BYTES)
            freqs = IntArray(target)
            norms = LongArray(target)
        }
    }

    /** Appends `(freq, norm)` to the end of the buffer, growing backing arrays if required. */
    public fun add(freq: Int, norm: Long) {
        if (size == freqs.size) {
            val nextCap = ArrayUtil.oversize(size + 1, Long.SIZE_BYTES)
            freqs = freqs.copyOf(nextCap)
            norms = norms.copyOf(nextCap)
        }
        freqs[size] = freq
        norms[size] = norm
        size++
    }
}

/**
 * Ordered accumulator of document IDs having a value for a doc-values field, switching from dense
 * contiguous count tracking to a [FixedBitSet] on gaps, matching Apache Lucene's
 * `org.apache.lucene.index.DocsWithFieldSet`.
 */
public class DocsWithFieldSet : DocIdSet(), Accountable {
    private var set: FixedBitSet? = null
    private var cost: Int = 0
    private var lastDocId: Int = -1

    /** Records [docID], which must be strictly greater than all previously added document IDs. */
    public fun add(docID: Int) {
        require(docID > lastDocId) {
            "Out of order doc ids: last=$lastDocId, next=$docID"
        }
        val existingSet = set
        if (existingSet != null) {
            set = ensureCapacity(existingSet, docID).also { it.set(docID) }
        } else if (docID != cost) {
            val bitSet = FixedBitSet(ArrayUtil.oversize(docID + 1, 1))
            bitSet.set(0, cost)
            bitSet.set(docID)
            set = bitSet
        }
        lastDocId = docID
        cost++
    }

    /** Records every document ID in `[fromDocId, toDocId)`. */
    public fun addRange(fromDocId: Int, toDocId: Int) {
        require(fromDocId <= toDocId) { "Expected fromDocId <= toDocId ($fromDocId > $toDocId)" }
        if (fromDocId == toDocId) return
        require(fromDocId > lastDocId) {
            "Out of order doc ids: last=$lastDocId, next=$fromDocId"
        }
        val existingSet = set
        if (existingSet != null) {
            set = ensureCapacity(existingSet, toDocId - 1).also { it.set(fromDocId, toDocId) }
            cost += (toDocId - fromDocId)
            lastDocId = toDocId - 1
        } else if (fromDocId != cost) {
            val bitSet = FixedBitSet(ArrayUtil.oversize(toDocId, 1))
            bitSet.set(0, cost)
            bitSet.set(fromDocId, toDocId)
            set = bitSet
            cost += (toDocId - fromDocId)
            lastDocId = toDocId - 1
        } else {
            cost += (toDocId - fromDocId)
            lastDocId = toDocId - 1
        }
    }

    override fun ramBytesUsed(): Long =
        BASE_RAM_BYTES_USED + (set?.let { ((it.length + 63) ushr 6).toLong() * Long.SIZE_BYTES + 32L } ?: 0L)

    override fun iterator(): DocIdSetIterator {
        val existingSet = set
        return if (existingSet != null) {
            BitSetIterator(existingSet, cost.toLong())
        } else {
            DocIdSetIterator.range(0, cost)
        }
    }

    private companion object {
        private val BASE_RAM_BYTES_USED: Long =
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER + 2L * Int.SIZE_BYTES + RamUsageEstimator.NUM_BYTES_OBJECT_REF

        private fun ensureCapacity(bits: FixedBitSet, index: Int): FixedBitSet {
            if (index < bits.length) return bits
            val grown = FixedBitSet(ArrayUtil.oversize(index + 1, 1))
            var b = bits.nextSetBit(0)
            while (b != -1) {
                grown.set(b)
                b = if (b + 1 < bits.length) bits.nextSetBit(b + 1) else -1
            }
            return grown
        }
    }
}

/**
 * Compact sorted term collection compressing shared byte prefixes between adjacent terms, matching
 * Apache Lucene's `org.apache.lucene.index.PrefixCodedTerms`.
 */
public class PrefixCodedTerms private constructor(
    private val buffer: ByteArray,
    private val termCount: Long,
) : Accountable {
    private var delGen: Long = 0L

    /** Records the deletion generation associated with this buffered delete packet. */
    public fun setDelGen(delGen: Long) {
        this.delGen = delGen
    }

    /** Returns the number of encoded `(field, termBytes)` entries. */
    public fun size(): Long = termCount

    /** Returns a cursor iterating all encoded terms in sorted order. */
    public fun iterator(): TermIterator = TermIterator(buffer, delGen)

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER +
            2L * Long.SIZE_BYTES +
            RamUsageEstimator.sizeOf(buffer)

    override fun equals(other: Any?): Boolean =
        this === other || (other is PrefixCodedTerms && termCount == other.termCount && buffer.contentEquals(other.buffer))

    override fun hashCode(): Int {
        var h = termCount.hashCode()
        h = 31 * h + buffer.contentHashCode()
        return h
    }

    /** Forward cursor over a [PrefixCodedTerms] stream yielding `(field, termBytes)` pairs. */
    public class TermIterator internal constructor(
        buffer: ByteArray,
        private val delGenValue: Long,
    ) {
        private val input: ByteArrayDataInput = ByteArrayDataInput(buffer)
        private val end: Int = buffer.size
        private var currentField: String? = null
        private var currentBytes: ByteArray = ByteArray(0)

        /** Advances to the next term and returns its raw bytes, or `null` when exhausted. */
        public fun next(): ByteArray? {
            if (input.position >= end) {
                currentField = null
                return null
            }
            val code = input.readVInt()
            val newField = (code and 1) != 0
            if (newField) {
                currentField = input.readString()
            }
            val prefix = code ushr 1
            val suffix = input.readVInt()
            val nextBytes = ByteArray(prefix + suffix)
            currentBytes.copyInto(nextBytes, destinationOffset = 0, startIndex = 0, endIndex = prefix)
            if (suffix > 0) {
                input.readBytes(nextBytes, prefix, suffix)
            }
            currentBytes = nextBytes
            return nextBytes
        }

        /** Returns the field name of the current term. */
        public fun field(): String? = currentField

        /** Returns the raw term bytes of the current term. */
        public fun bytes(): ByteArray = currentBytes

        /** Returns the deletion generation bound to this [PrefixCodedTerms]. */
        public fun delGen(): Long = delGenValue
    }

    /** Append-only sorted builder producing an immutable [PrefixCodedTerms]. */
    public class Builder {
        private val output: ByteBuffersDataOutput = ByteBuffersDataOutput()
        private var lastField: String = ""
        private var lastBytes: ByteArray = ByteArray(0)
        private var size: Long = 0L

        /** Adds a term in strictly ascending `(field, bytes)` order. */
        public fun add(field: String, bytes: ByteArray) {
            if (size > 0L) {
                val cmpField = lastField.compareTo(field)
                if (cmpField > 0 || (cmpField == 0 && compareUnsigned(lastBytes, bytes) >= 0)) {
                    throw IllegalArgumentException(
                        "PrefixCodedTerms terms out of order: prev=($lastField), curr=($field)",
                    )
                }
            }
            val prefix: Int
            if (field == lastField && size > 0L) {
                prefix = commonPrefix(lastBytes, bytes)
                output.writeVInt(prefix shl 1)
            } else {
                prefix = 0
                output.writeVInt(1)
                output.writeString(field)
                lastField = field
            }
            val suffix = bytes.size - prefix
            output.writeVInt(suffix)
            if (suffix > 0) {
                output.writeBytes(bytes, prefix, suffix)
            }
            lastBytes = bytes.copyOf()
            size++
        }

        /** Finalizes the builder and returns an immutable [PrefixCodedTerms]. */
        public fun finish(): PrefixCodedTerms {
            val len = output.size().toInt()
            val bytes = ByteArray(len)
            val dataIn = output.toDataInput()
            if (len > 0) dataIn.readBytes(bytes, 0, len)
            return PrefixCodedTerms(bytes, size)
        }

        private companion object {
            private fun commonPrefix(a: ByteArray, b: ByteArray): Int {
                val limit = minOf(a.size, b.size)
                var i = 0
                while (i < limit && a[i] == b[i]) i++
                return i
            }

            private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
                val limit = minOf(a.size, b.size)
                for (i in 0 until limit) {
                    val diff = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
                    if (diff != 0) return diff
                }
                return a.size - b.size
            }
        }
    }
}

/**
 * Fallback [ImpactsEnum] wrapping a plain [PostingsEnum] without real skip-block impacts, matching
 * Apache Lucene's `org.apache.lucene.index.SlowImpactsEnum`.
 */
public class SlowImpactsEnum(
    private val delegate: PostingsEnum,
) : ImpactsEnum() {
    override fun docID(): Int = delegate.docID()

    override fun nextDoc(): Int = delegate.nextDoc()

    override fun advance(target: Int): Int = delegate.advance(target)

    override fun cost(): Long = delegate.cost()

    override fun freq(): Int = delegate.freq()

    override fun nextPosition(): Int = delegate.nextPosition()

    override fun startOffset(): Int = delegate.startOffset()

    override fun endOffset(): Int = delegate.endOffset()

    override fun payload(): ByteArray? = delegate.payload()

    override fun advanceShallow(target: Int): Int = NO_MORE_DOCS

    override fun blockImpacts(): List<Impact> = DEFAULT_IMPACTS

    private companion object {
        private val DEFAULT_IMPACTS: List<Impact> = listOf(Impact(Int.MAX_VALUE, 1L))
    }
}

/**
 * Immutable context passed to codec readers when opening a segment, matching Apache Lucene's
 * `org.apache.lucene.index.SegmentReadState`.
 */
public open class SegmentReadState(
    /** [Directory] containing segment files. */
    public val directory: Directory,
    /** Metadata describing the target segment. */
    public val segmentInfo: SegmentInfo,
    /** Schema field definitions for the segment. */
    public val fieldInfos: FieldInfos,
    /** I/O hint context used when opening index inputs. */
    public val context: IOContext = IOContext.DEFAULT,
    /** Optional per-field codec file suffix (empty string by default). */
    public val segmentSuffix: String = "",
) {
    /** Creates a derived [SegmentReadState] with [newSuffix]. */
    public constructor(other: SegmentReadState, newSuffix: String) : this(
        directory = other.directory,
        segmentInfo = other.segmentInfo,
        fieldInfos = other.fieldInfos,
        context = other.context,
        segmentSuffix = newSuffix,
    )
}

/**
 * Context passed to codec writers when flushing or merging a segment, matching Apache Lucene's
 * `org.apache.lucene.index.SegmentWriteState`.
 */
public open class SegmentWriteState(
    /** Diagnostic output stream. */
    public val infoStream: InfoStream,
    /** Target [Directory] receiving segment files. */
    public val directory: Directory,
    /** Metadata describing the segment being written. */
    public val segmentInfo: SegmentInfo,
    /** Field definitions present in the written segment. */
    public val fieldInfos: FieldInfos,
    /** I/O context for opening index outputs. */
    public val context: IOContext = IOContext.DEFAULT,
    /** Optional per-field codec file suffix. */
    public val segmentSuffix: String = "",
    /** Live-document bitset tracking deletions buffered during flush/merge, if any. */
    public var liveDocs: LiveDocs? = null,
) {
    /** Creates a copy of [state] overriding [context]. */
    public constructor(state: SegmentWriteState, newContext: IOContext) : this(
        infoStream = state.infoStream,
        directory = state.directory,
        segmentInfo = state.segmentInfo,
        fieldInfos = state.fieldInfos,
        context = newContext,
        segmentSuffix = state.segmentSuffix,
        liveDocs = state.liveDocs,
    )

    /** Creates a copy of [state] overriding [segmentSuffix]. */
    public constructor(state: SegmentWriteState, newSuffix: String) : this(
        infoStream = state.infoStream,
        directory = state.directory,
        segmentInfo = state.segmentInfo,
        fieldInfos = state.fieldInfos,
        context = state.context,
        segmentSuffix = newSuffix,
        liveDocs = state.liveDocs,
    )

    /** Returns a derived state whose [IOContext] has [hints] applied. */
    public fun withHints(vararg hints: IOContext.FileOpenHint): SegmentWriteState =
        SegmentWriteState(this, context.withHints(*hints))
}

/**
 * Shared state passed to codec format mergers during segment merging, matching Apache Lucene's
 * `org.apache.lucene.index.MergeState`.
 */
public open class MergeState(
    /** Per-input-segment doc ID remappers (`-1` means deleted/dropped). */
    public val docMaps: Array<DocMap>,
    /** Metadata of the merged output segment being created. */
    public val segmentInfo: SegmentInfo,
    /** Unified schema of the merged segment. */
    public var mergeFieldInfos: FieldInfos?,
    /** Field definitions for each source segment. */
    public val fieldInfos: Array<FieldInfos>,
    /** Live-document filters (`null` if no deletions) for each source segment. */
    public val liveDocs: Array<Bits?>,
    /** `maxDoc` count for each source segment. */
    public val maxDocs: IntArray,
    /** Diagnostic logging stream. */
    public val infoStream: InfoStream = InfoStream.getDefault(),
    /** Whether merged output documents require re-sorting relative to concatenation order. */
    public var needsIndexSort: Boolean = false,
    private val abortCheck: (() -> Unit)? = null,
) {
    /** Maps an old local document ID to a merged segment document ID (`-1` if deleted). */
    public fun interface DocMap {
        /** Returns merged document ID for old segment document [docID], or `-1` if dropped. */
        public fun get(docID: Int): Int
    }

    /** Checks whether the ongoing merge has been aborted and throws if cancelled. */
    public fun checkAborted() {
        abortCheck?.invoke()
    }

    public companion object {
        /**
         * Builds a deletion-compacting [DocMap] mapping live doc IDs in `[0, maxDoc)` contiguously
         * to `0..liveCount-1` and deleted docs to `-1`.
         */
        public fun removeDeletes(maxDoc: Int, liveDocs: Bits?): DocMap {
            if (liveDocs == null) {
                return DocMap { docID -> docID }
            }
            val map = IntArray(maxDoc) { -1 }
            var del = 0
            for (i in 0 until maxDoc) {
                if (liveDocs.get(i)) {
                    map[i] = i - del
                } else {
                    del++
                }
            }
            return DocMap { docID -> map[docID] }
        }
    }
}

/**
 * K-way document-ID merger over multiple input segment iterators, matching Apache Lucene's
 * `org.apache.lucene.index.DocIDMerger`.
 */
public abstract class DocIDMerger<T : DocIDMerger.Sub> protected constructor() {
    /** Advances internal cursors to the first document before iterating. */
    public abstract fun reset()

    /** Advances to and returns the [Sub] holding the next merged document ID, or `null` when done. */
    public abstract fun next(): T?

    /** Single source segment cursor tracked by a [DocIDMerger]. */
    public abstract class Sub(
        /** Remapper translating local source doc IDs to merged segment doc IDs (`-1` if deleted). */
        public val docMap: MergeState.DocMap,
    ) {
        /** Most recently mapped merged document ID for this source cursor. */
        public var mappedDocID: Int = -1

        /** Advances to the next unmapped source doc ID in this segment, or [DocIdSetIterator.NO_MORE_DOCS]. */
        public abstract fun nextDoc(): Int

        /**
         * Advances until finding a non-deleted document, updating [mappedDocID], or returns
         * [DocIdSetIterator.NO_MORE_DOCS].
         */
        public fun nextMappedDoc(): Int {
            while (true) {
                val doc = nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) {
                    mappedDocID = DocIdSetIterator.NO_MORE_DOCS
                    return DocIdSetIterator.NO_MORE_DOCS
                }
                val mapped = docMap.get(doc)
                if (mapped != -1) {
                    mappedDocID = mapped
                    return mapped
                }
            }
        }
    }

    private class SequentialDocIDMerger<T : Sub>(
        private val subs: List<T>,
    ) : DocIDMerger<T>() {
        private var current: T? = null
        private var nextIndex: Int = 0

        init {
            reset()
        }

        override fun reset() {
            nextIndex = 0
            current = if (subs.isNotEmpty()) subs[nextIndex++] else null
        }

        override fun next(): T? {
            while (true) {
                val cur = current ?: return null
                val mapped = cur.nextMappedDoc()
                if (mapped == DocIdSetIterator.NO_MORE_DOCS) {
                    current = if (nextIndex < subs.size) subs[nextIndex++] else null
                } else {
                    return cur
                }
            }
        }
    }

    private class BufferedSortedDocIDMerger<T : Sub>(
        private val subs: List<T>,
    ) : DocIDMerger<T>() {
        private val queue: PriorityQueue<T> = PriorityQueue(
            maxOf(1, subs.size),
            PriorityQueue.LessThan { a, b -> a.mappedDocID < b.mappedDocID },
        )
        private var current: T? = null

        init {
            reset()
        }

        override fun reset() {
            queue.clear()
            current = null
            for (sub in subs) {
                if (sub.nextMappedDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                    queue.add(sub)
                }
            }
        }

        override fun next(): T? {
            val prev = current
            if (prev != null) {
                if (prev.nextMappedDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                    queue.add(prev)
                }
            }
            val nextTop = if (queue.size() > 0) queue.pop() else null
            current = nextTop
            return nextTop
        }
    }

    public companion object {
        /**
         * Creates a [DocIDMerger] merging [subs] sequentially (when `indexIsSorted == false`) or in
         * ascending `mappedDocID` order via a priority queue (when `indexIsSorted == true`).
         */
        public fun <T : Sub> of(subs: List<T>, indexIsSorted: Boolean): DocIDMerger<T> =
            if (indexIsSorted && subs.size > 1) {
                BufferedSortedDocIDMerger(subs)
            } else {
                SequentialDocIDMerger(subs)
            }
    }
}
