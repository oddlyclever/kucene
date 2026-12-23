package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.compat.lucene.BytesRefArray
import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.BytesRefIterator
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.OfflineSorter
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.FstUtil as ApacheFstUtil
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.IntsRefBuilder
import com.oddlyclever.kucene.compat.lucene.fst.NoOutputs
import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.automaton.Automaton
import com.oddlyclever.kucene.store.automaton.Transition

/**
 * Collects [BytesRef] entries and yields them in comparator-sorted order, matching Apache Lucene's
 * `org.apache.lucene.search.suggest.fst.BytesRefSorter`.
 */
public interface BytesRefSorter {
    /** Appends [utf8] to the sorter before [iterator] has been invoked. */
    public fun add(utf8: BytesRef)

    /** Sorts accumulated entries if needed and returns an iterator over them in sorted order. */
    public fun iterator(): BytesRefIterator

    /** Returns the [Comparator] used to sort entries. */
    public fun getComparator(): Comparator<BytesRef>
}

/**
 * In-memory [BytesRefSorter] backed by a [BytesRefArray], matching Apache Lucene's
 * `org.apache.lucene.search.suggest.InMemorySorter`.
 */
public class InMemorySorter(
    private val comparator: Comparator<BytesRef> = OfflineSorter.DEFAULT_COMPARATOR,
) : BytesRefSorter {
    private val buffer: BytesRefArray = BytesRefArray()
    private var closed: Boolean = false

    override fun add(utf8: BytesRef) {
        if (closed) {
            throw IllegalStateException("Cannot add entries after iterator() has been called")
        }
        buffer.append(utf8)
    }

    override fun iterator(): BytesRefIterator {
        closed = true
        return buffer.iterator(comparator)
    }

    override fun getComparator(): Comparator<BytesRef> = comparator
}

/**
 * Disk-backed [BytesRefSorter] delegating sorting to an [OfflineSorter] over a [Directory],
 * matching Apache Lucene's `org.apache.lucene.search.suggest.fst.ExternalRefSorter`.
 */
public class ExternalRefSorter(
    private val sorter: OfflineSorter,
) : BytesRefSorter, AutoCloseable {
    private val inputFileName: String
    private var inputOutput: IndexOutput?
    private var writer: OfflineSorter.ByteSequencesWriter?
    private var sortedFileName: String? = null

    init {
        val tempOut = sorter.getDirectory().createTempOutput(
            sorter.getTempFileNamePrefix(),
            "RefSorterRaw",
        )
        inputFileName = tempOut.name
        inputOutput = tempOut
        writer = OfflineSorter.ByteSequencesWriter(tempOut)
    }

    override fun add(utf8: BytesRef) {
        val activeWriter = writer ?: throw IllegalStateException("Sorter has already been closed or sorted")
        activeWriter.write(utf8)
    }

    override fun iterator(): BytesRefIterator {
        val targetFile = sortedFileName ?: run {
            closeWriter()
            sorter.sort(inputFileName).also { sortedFileName = it }
        }
        val checksumInput = sorter.getDirectory().openChecksumInput(targetFile)
        val seqReader = OfflineSorter.ByteSequencesReader(checksumInput, targetFile)
        return ByteSequenceIterator(checksumInput, seqReader)
    }

    override fun getComparator(): Comparator<BytesRef> = sorter.getComparator()

    override fun close() {
        try {
            closeWriter()
        } finally {
            try {
                sorter.getDirectory().deleteFile(inputFileName)
            } catch (_: Throwable) {
            }
            val sorted = sortedFileName
            if (sorted != null) {
                sortedFileName = null
                try {
                    sorter.getDirectory().deleteFile(sorted)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun closeWriter() {
        val activeWriter = writer ?: return
        val activeOut = inputOutput
        writer = null
        inputOutput = null
        try {
            if (activeOut != null) {
                CodecUtil.writeFooter(activeOut)
            }
        } finally {
            activeWriter.close()
        }
    }

    /**
     * [BytesRefIterator] iterating over a sorted temporary file and verifying its [CodecUtil] footer
     * on exhaustion, matching Apache Lucene's `ExternalRefSorter.ByteSequenceIterator`.
     */
    public class ByteSequenceIterator(
        private val checksumInput: ChecksumIndexInput,
        private val reader: OfflineSorter.ByteSequencesReader?,
    ) : BytesRefIterator, AutoCloseable {
        private var currentReader: OfflineSorter.ByteSequencesReader? = reader
        private var exhausted: Boolean = false

        override fun next(): BytesRef? {
            val active = currentReader ?: return null
            val item = active.next()
            if (item == null) {
                if (!exhausted) {
                    exhausted = true
                    try {
                        CodecUtil.checkFooter(checksumInput)
                    } finally {
                        close()
                    }
                }
            }
            return item
        }

        override fun close() {
            val active = currentReader
            currentReader = null
            active?.close()
        }
    }
}

/**
 * Finite state automaton based autocomplete implementation using bucket-prefixed UTF-8 terms,
 * matching Apache Lucene's `org.apache.lucene.search.suggest.fst.FSTCompletion`.
 */
public class FSTCompletion(
    private val automaton: Fst<Unit>?,
    private val higherWeightsFirst: Boolean = true,
    private val exactFirst: Boolean = true,
) {
    /** Creates an [FSTCompletion] defaulting to higher weights first and exact matches first. */
    public constructor(automaton: Fst<Unit>?) : this(automaton, higherWeightsFirst = true, exactFirst = true)

    /**
     * A single completion returned by [FSTCompletion.lookup].
     *
     * @property utf8 Independent copy of the suggestion's UTF-8 bytes.
     * @property bucket Discretized weight bucket assigned to this completion.
     */
    public class Completion(
        key: BytesRef,
        public val bucket: Int,
    ) : Comparable<Completion> {
        /** Independent copy of the matched UTF-8 bytes. */
        public val utf8: BytesRef = BytesRef(key.toByteArray())

        override fun toString(): String = "${utf8.utf8ToString()}/$bucket"

        /** Completions compare by [utf8] byte order (`bucket` is excluded, matching Lucene). */
        override fun compareTo(other: Completion): Int = utf8.compareTo(other.utf8)

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Completion) return false
            return utf8 == other.utf8 && bucket == other.bucket
        }

        override fun hashCode(): Int = 31 * utf8.hashCode() + bucket
    }

    private val rootArcs: Array<Fst.Arc<Unit>> =
        if (automaton != null) cacheRootArcs(automaton) else emptyArray()

    /** Looks up up to [num] completions matching [key]. */
    public fun lookup(key: CharSequence, num: Int): List<Completion> {
        if (key.isEmpty() || automaton == null || num <= 0) {
            return emptyList()
        }
        return if (!higherWeightsFirst && rootArcs.size > 1) {
            lookup(key).sorted().take(num).toList()
        } else {
            lookup(key).take(num).toList()
        }
    }

    /** Lazily yields completions matching [key] in weight-bucket / DFS order. */
    public fun lookup(key: CharSequence): Sequence<Completion> {
        if (key.isEmpty() || automaton == null) {
            return emptySequence()
        }
        val keyBytes = BytesRef(key.toString().encodeToByteArray())
        return lookupSortedByWeight(keyBytes)
    }

    /** Returns the number of distinct weight buckets encoded as root arcs in the underlying FST. */
    public fun getBucketCount(): Int = rootArcs.size

    /** Returns the bucket assigned to an exact match of [key], or `-1` if [key] is absent. */
    public fun getBucket(key: CharSequence): Int {
        if (automaton == null) return -1
        return getExactMatchStartingFromRootArc(0, BytesRef(key.toString().encodeToByteArray()))
    }

    /** Returns the backing [Fst], or `null` if no entries were built. */
    public fun getFST(): Fst<Unit>? = automaton

    private fun lookupSortedByWeight(key: BytesRef): Sequence<Completion> {
        val exactCompletion: Completion? = if (exactFirst) {
            var found: Completion? = null
            for (i in rootArcs.indices) {
                val exactBucket = getExactMatchStartingFromRootArc(i, key)
                if (exactBucket != -1) {
                    found = Completion(key, exactBucket)
                    break
                }
            }
            found
        } else {
            null
        }

        val allMatches = sequence {
            val fst = automaton ?: return@sequence
            for (rootArc in rootArcs) {
                val arc = Fst.Arc<Unit>().copyFrom(rootArc)
                if (descendWithPrefix(fst, arc, key)) {
                    yieldAll(completionSequence(fst, key, rootArc.label, arc))
                }
            }
        }

        return if (exactFirst && exactCompletion != null) {
            sequence {
                yield(exactCompletion)
                for (completion in allMatches) {
                    if (exactCompletion.compareTo(completion) != 0) {
                        yield(completion)
                    }
                }
            }
        } else {
            allMatches
        }
    }

    private fun completionSequence(
        fst: Fst<Unit>,
        prefix: BytesRef,
        bucket: Int,
        fromArc: Fst.Arc<Unit>,
    ): Sequence<Completion> = sequence {
        val fstReader = fst.getBytesReader()
        var buf = ByteArray(maxOf(prefix.length + 16, 32))
        prefix.bytes.copyInto(buf, destinationOffset = 0, startIndex = prefix.offset, endIndex = prefix.offset + prefix.length)

        class DfsState(val arc: Fst.Arc<Unit>, val outputLen: Int)

        val states = ArrayDeque<DfsState>()
        states.addLast(DfsState(fst.readFirstTargetArc(fromArc, Fst.Arc(), fstReader), prefix.length))

        while (states.isNotEmpty()) {
            val state = states.last()
            val arc = state.arc
            val arcLabel = arc.label
            if (arcLabel == Fst.END_LABEL) {
                yield(Completion(BytesRef(buf, 0, state.outputLen), bucket))
                if (arc.isLast) {
                    states.removeLast()
                } else {
                    fst.readNextArc(arc, fstReader)
                }
            } else {
                if (state.outputLen == buf.size) {
                    buf = buf.copyOf(maxOf(buf.size * 2, state.outputLen + 16))
                }
                buf[state.outputLen] = arcLabel.toByte()
                val nextState = DfsState(
                    fst.readFirstTargetArc(arc, Fst.Arc(), fstReader),
                    state.outputLen + 1,
                )
                if (arc.isLast) {
                    states.removeLast()
                } else {
                    fst.readNextArc(arc, fstReader)
                }
                states.addLast(nextState)
            }
        }
    }

    private fun getExactMatchStartingFromRootArc(startIndex: Int, utf8: BytesRef): Int {
        val fst = automaton ?: return -1
        val scratch = Fst.Arc<Unit>()
        val fstReader = fst.getBytesReader()
        for (i in startIndex until rootArcs.size) {
            val rootArc = rootArcs[i]
            val arc = scratch.copyFrom(rootArc)
            if (descendWithPrefix(fst, arc, utf8)) {
                fst.readFirstTargetArc(arc, arc, fstReader)
                if (arc.label == Fst.END_LABEL) {
                    return rootArc.label
                }
            }
        }
        return -1
    }

    private fun descendWithPrefix(fst: Fst<Unit>, arc: Fst.Arc<Unit>, utf8: BytesRef): Boolean {
        val fstReader = fst.getBytesReader()
        val end = utf8.offset + utf8.length
        for (i in utf8.offset until end) {
            fst.findTargetArc(utf8.bytes[i].toInt() and 0xFF, arc, arc, fstReader) ?: return false
        }
        return true
    }

    public companion object {
        /** Default number of discretized weight buckets (`10`). */
        public const val DEFAULT_BUCKETS: Int = 10

        private fun cacheRootArcs(automaton: Fst<Unit>): Array<Fst.Arc<Unit>> {
            val arcs = ArrayList<Fst.Arc<Unit>>()
            val arc = automaton.getFirstArc(Fst.Arc())
            val fstReader = automaton.getBytesReader()
            automaton.readFirstTargetArc(arc, arc, fstReader)
            while (true) {
                arcs.add(Fst.Arc<Unit>().copyFrom(arc))
                if (arc.isLast) break
                automaton.readNextArc(arc, fstReader)
            }
            arcs.reverse()
            return arcs.toTypedArray()
        }
    }
}

/**
 * Builder constructing an [FSTCompletion] automaton from `(utf8, bucket)` entries using a
 * [BytesRefSorter], matching Apache Lucene's `org.apache.lucene.search.suggest.fst.FSTCompletionBuilder`.
 */
public class FSTCompletionBuilder(
    buckets: Int = DEFAULT_BUCKETS,
    private val sorter: BytesRefSorter = InMemorySorter(OfflineSorter.DEFAULT_COMPARATOR),
    suffixRamLimitMB: Double = Double.MAX_VALUE,
) {
    private val buckets: Int
    private val suffixRamLimitMB: Double
    private val scratch: BytesRefBuilder = BytesRefBuilder()

    /** The compiled automaton produced by [build], or `null` if no entries were added. */
    public var automaton: Fst<Unit>? = null
        private set

    init {
        require(buckets in 1..255) {
            "Buckets must be >= 1 and <= 255: $buckets"
        }
        require(suffixRamLimitMB > 0.0) {
            "Suffix RAM limit must be greater than 0: $suffixRamLimitMB"
        }
        this.buckets = buckets
        this.suffixRamLimitMB = suffixRamLimitMB
    }

    /** Adds [utf8] with discretized weight [bucket] (`0 <= bucket < buckets`). */
    public fun add(utf8: BytesRef, bucket: Int) {
        require(bucket in 0 until buckets) {
            "Bucket outside of valid range [0, $buckets): $bucket"
        }
        scratch.clear()
        scratch.append(bucket.toByte())
        scratch.append(utf8)
        sorter.add(scratch.get())
    }

    /** Sorts accumulated entries, compiles the FST, closes [sorter] if [AutoCloseable], and returns [FSTCompletion]. */
    public fun build(): FSTCompletion {
        val built = buildAutomaton(sorter)
        automaton = built
        if (sorter is AutoCloseable) {
            sorter.close()
        }
        return FSTCompletion(built)
    }

    private fun buildAutomaton(sorter: BytesRefSorter): Fst<Unit>? {
        val compiler = FstCompiler(
            inputType = InputType.Byte1,
            outputs = NoOutputs,
            suffixRamLimitMB = suffixRamLimitMB,
        )
        val scratchPrev = BytesRefBuilder()
        var count = 0
        val iter = sorter.iterator()
        while (true) {
            val entry = iter.next() ?: break
            count++
            if (scratchPrev.get().compareTo(entry) != 0) {
                compiler.add(entry, Unit)
                scratchPrev.copyBytes(entry)
            }
        }
        return if (count == 0) null else compiler.compileToFst()
    }

    public companion object {
        /** Default number of discretized weight buckets (`10`). */
        public const val DEFAULT_BUCKETS: Int = 10
    }
}

/**
 * FST/Automaton intersection helpers for analyzing suggesters, matching Apache Lucene's
 * `org.apache.lucene.search.suggest.analyzing.FSTUtil`.
 */
public object FSTUtil {
    /**
     * Represents a path prefix in an [Automaton] intersected with an [Fst].
     *
     * @property state Current state in the [Automaton].
     * @property fstNode Current arc in the [Fst].
     * @property output Accumulated FST output along [input].
     * @property input Sequence of input labels along the intersected path.
     */
    public data class Path<T>(
        public val state: Int,
        public val fstNode: Fst.Arc<T>,
        public val output: T,
        public val input: IntsRefBuilder,
    )

    /**
     * Enumerates all minimal prefix paths in [fst] accepted by [a], matching Apache Lucene's
     * `FSTUtil.intersectPrefixPaths`.
     */
    public fun <T> intersectPrefixPaths(a: Automaton, fst: Fst<T>): List<Path<T>> {
        val queue = ArrayList<Path<T>>()
        val endNodes = ArrayList<Path<T>>()
        if (a.getNumStates() == 0) {
            return endNodes
        }

        queue.add(
            Path(
                state = 0,
                fstNode = fst.getFirstArc(Fst.Arc()),
                output = fst.outputs.noOutput,
                input = IntsRefBuilder(),
            ),
        )

        val scratchArc = Fst.Arc<T>()
        val fstReader = fst.getBytesReader()
        val t = Transition()

        while (queue.isNotEmpty()) {
            val path = queue.removeAt(queue.lastIndex)
            if (a.isAccept(path.state)) {
                endNodes.add(path)
                // We can stop here if we accept this path: it emits all completions starting with it.
                continue
            }

            val count = a.initTransition(path.state, t)
            for (i in 0 until count) {
                a.getNextTransition(t)
                val min = t.min
                val max = t.max
                if (min == max) {
                    val nextArc = fst.findTargetArc(min, path.fstNode, scratchArc, fstReader)
                    if (nextArc != null) {
                        val nextInput = IntsRefBuilder().apply {
                            copyInts(path.input.get())
                            append(min)
                        }
                        queue.add(
                            Path(
                                state = t.dest,
                                fstNode = Fst.Arc<T>().copyFrom(nextArc),
                                output = fst.outputs.add(path.output, nextArc.output ?: fst.outputs.noOutput),
                                input = nextInput,
                            ),
                        )
                    }
                } else {
                    var nextArc = ApacheFstUtil.readCeilArc(min, fst, path.fstNode, scratchArc, fstReader)
                    while (nextArc != null && nextArc.label <= max) {
                        val nextInput = IntsRefBuilder().apply {
                            copyInts(path.input.get())
                            append(nextArc.label)
                        }
                        queue.add(
                            Path(
                                state = t.dest,
                                fstNode = Fst.Arc<T>().copyFrom(nextArc),
                                output = fst.outputs.add(path.output, nextArc.output ?: fst.outputs.noOutput),
                                input = nextInput,
                            ),
                        )
                        nextArc = if (nextArc.isLast) null else fst.readNextArc(nextArc, fstReader)
                    }
                }
            }
        }

        return endNodes
    }
}
