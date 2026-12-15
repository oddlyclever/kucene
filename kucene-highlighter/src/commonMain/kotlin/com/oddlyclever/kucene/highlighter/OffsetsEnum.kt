package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.MatchSpan
import com.oddlyclever.kucene.MatchesIterator
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryTerm
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.PostingsEnum
import kotlin.math.max
import kotlin.math.min

/**
 * Matches a character array slice `[offset, offset + length)`, mirroring Apache Lucene's
 * `org.apache.lucene.search.uhighlight.CharArrayMatcher`.
 */
public fun interface CharArrayMatcher {
    /** Returns `true` if `s[offset until offset + length]` matches. */
    public fun match(s: CharArray, offset: Int, length: Int): Boolean

    /** Returns `true` if the full [chars] sequence matches. */
    public fun match(chars: CharSequence): Boolean {
        val len = chars.length
        val arr = CharArray(len) { chars[it] }
        return match(arr, 0, len)
    }

    public companion object {
        /**
         * Builds a [CharArrayMatcher] matching any string in [terms], mirroring Lucene's
         * `CharArrayMatcher.fromTerms`.
         */
        public fun fromTerms(terms: List<String>): CharArrayMatcher {
            if (terms.isEmpty()) {
                return CharArrayMatcher { _, _, _ -> false }
            }
            val root = TrieNode()
            for (term in terms) {
                var node = root
                for (i in 0 until term.length) {
                    node = node.getOrCreate(term[i])
                }
                node.accept = true
            }
            return CharArrayMatcher { s, offset, length ->
                if (offset < 0 || length < 0 || offset + length > s.size) {
                    throw IndexOutOfBoundsException("offset=$offset, length=$length, size=${s.size}")
                }
                var node: TrieNode? = root
                val end = offset + length
                for (i in offset until end) {
                    node = node?.child(s[i]) ?: return@CharArrayMatcher false
                }
                node?.accept == true
            }
        }

        /**
         * Builds a [CharArrayMatcher] matching any UTF-8 encoded term in [terms], mirroring Lucene's
         * `CharArrayMatcher.fromTerms(List<BytesRef>)`.
         */
        public fun fromTermBytes(terms: List<ByteArray>): CharArrayMatcher =
            fromTerms(terms.map { it.decodeToString() })

        private class TrieNode {
            var accept: Boolean = false
            private var children: HashMap<Char, TrieNode>? = null

            fun child(ch: Char): TrieNode? = children?.get(ch)

            fun getOrCreate(ch: Char): TrieNode {
                val map = children ?: HashMap<Char, TrieNode>().also { children = it }
                return map.getOrPut(ch) { TrieNode() }
            }
        }
    }
}

/**
 * Associates a query [label] with a [CharArrayMatcher] so highlighters can attribute multi-term
 * matches back to their query expression, mirroring Apache Lucene's
 * `org.apache.lucene.search.uhighlight.LabelledCharArrayMatcher`.
 */
public interface LabelledCharArrayMatcher : CharArrayMatcher {
    /** Diagnostic label identifying the source query for this matcher. */
    public val label: String

    public companion object {
        /** Associates [label] with [matcher]. */
        public fun wrap(label: String, matcher: CharArrayMatcher): LabelledCharArrayMatcher =
            object : LabelledCharArrayMatcher {
                override val label: String
                    get() = label

                override fun match(s: CharArray, offset: Int, length: Int): Boolean =
                    matcher.match(s, offset, length)
            }

        /**
         * Wraps a UTF-8 [byteMatcher] predicate under [label], transcoding each tested UTF-16 slice
         * to UTF-8 bytes before invoking [byteMatcher].
         */
        public fun wrap(label: String, byteMatcher: (ByteArray) -> Boolean): LabelledCharArrayMatcher =
            wrap(
                label = label,
                matcher = CharArrayMatcher { s, offset, length ->
                    if (offset < 0 || length < 0 || offset + length > s.size) {
                        throw IndexOutOfBoundsException("offset=$offset, length=$length, size=${s.size}")
                    }
                    val bytes = s.concatToString(offset, offset + length).encodeToByteArray()
                    byteMatcher(bytes)
                },
            )
    }
}

/**
 * Enumeration of a term and its character offsets for [FieldHighlighter], mirroring Apache
 * Lucene's `org.apache.lucene.search.uhighlight.OffsetsEnum`.
 *
 * Instances start unpositioned before the first call to [nextPosition]. Ordering compares
 * [startOffset], then [endOffset], then [getTerm] in unsigned UTF-8 byte order (with `null`
 * terms ordered last, matching Lucene).
 */
public abstract class OffsetsEnum : Comparable<OffsetsEnum>, AutoCloseable {

    override fun compareTo(other: OffsetsEnum): Int {
        var cmp = startOffset().compareTo(other.startOffset())
        if (cmp != 0) return cmp
        cmp = endOffset().compareTo(other.endOffset())
        if (cmp != 0) return cmp
        val thisTerm = getTerm()
        val otherTerm = other.getTerm()
        if (thisTerm == null || otherTerm == null) {
            return when {
                thisTerm == null && otherTerm == null -> 0
                thisTerm == null -> 1
                else -> -1
            }
        }
        return compareUnsignedUtf8(thisTerm, otherTerm)
    }

    /**
     * Advances to the next position and returns `true`, or `false` when exhausted.
     */
    public abstract fun nextPosition(): Boolean

    /** Estimated occurrence frequency of this term or enum in the document. */
    public abstract fun freq(): Int

    /** Term text associated with the current position, or `null` if unknown. */
    public abstract fun getTerm(): String?

    /** Inclusive start UTF-16 offset for the current position. */
    public abstract fun startOffset(): Int

    /** Exclusive end UTF-16 offset for the current position. */
    public abstract fun endOffset(): Int

    override fun close(): Unit = Unit

    override fun toString(): String {
        val name = this::class.simpleName ?: "OffsetsEnum"
        val offset = try {
            ",[${startOffset()}-${endOffset()}]"
        } catch (_: Exception) {
            ""
        }
        return try {
            "$name(term:${getTerm()}$offset)"
        } catch (_: Exception) {
            name
        }
    }

    /** [OffsetsEnum] backed by a [PostingsEnum] with character offsets indexed. */
    public class OfPostings(
        private val term: String,
        private val freqValue: Int,
        /** Underlying postings cursor. */
        public val postingsEnum: PostingsEnum,
    ) : OffsetsEnum() {
        private var posCounter: Int = postingsEnum.freq()

        /** Constructs an [OfPostings] using `postingsEnum.freq()` as the term frequency. */
        public constructor(term: String, postingsEnum: PostingsEnum) : this(
            term = term,
            freqValue = postingsEnum.freq(),
            postingsEnum = postingsEnum,
        )

        override fun nextPosition(): Boolean {
            if (posCounter > 0) {
                posCounter--
                postingsEnum.nextPosition()
                return true
            }
            return false
        }

        override fun freq(): Int = freqValue

        override fun getTerm(): String = term

        override fun startOffset(): Int = postingsEnum.startOffset()

        override fun endOffset(): Int = postingsEnum.endOffset()
    }

    /** [OffsetsEnum] backed by a list of [MatchSpan] occurrences (mirrors `OfMatchesIterator`). */
    public class OfMatchSpans(
        private val spans: List<MatchSpan>,
        private val term: String? = null,
        private val freqValue: Int = 1,
    ) : OffsetsEnum() {
        private var index: Int = -1

        override fun nextPosition(): Boolean {
            if (index + 1 < spans.size) {
                index++
                return true
            }
            return false
        }

        override fun freq(): Int = freqValue

        override fun getTerm(): String? = term

        override fun startOffset(): Int = spans[index].startOffset

        override fun endOffset(): Int = spans[index].endOffset
    }

    /**
     * [OffsetsEnum] backed by a [MatchesIterator] without inspecting submatches, mirroring Apache
     * Lucene's `OffsetsEnum.OfMatchesIterator`.
     */
    public class OfMatchesIterator(
        internal val matchesIterator: MatchesIterator,
        private val termSupplier: () -> String?,
    ) : OffsetsEnum() {
        override fun nextPosition(): Boolean = matchesIterator.next()

        override fun freq(): Int = 1

        override fun getTerm(): String? = termSupplier()

        override fun startOffset(): Int = matchesIterator.startOffset()

        override fun endOffset(): Int = matchesIterator.endOffset()
    }

    /**
     * [OffsetsEnum] backed by a [MatchesIterator] that expands leaf submatches when present,
     * mirroring Apache Lucene's `OffsetsEnum.OfMatchesIteratorWithSubs`.
     */
    public class OfMatchesIteratorWithSubs(
        matchesIterator: MatchesIterator,
    ) : OffsetsEnum() {
        private val pendingQueue = OffsetsMinHeap(8)
        private val queryToTermMap = HashMap<Query, String>()

        init {
            pendingQueue.add(OfMatchesIterator(matchesIterator) { queryToTerm(matchesIterator.getQuery()) })
        }

        override fun nextPosition(): Boolean {
            if (!pendingQueue.isNotEmpty()) return false
            val formerHeadOE = pendingQueue.poll()
            if (formerHeadOE is CachedOE) {
                val newHeadOE = if (pendingQueue.isNotEmpty()) pendingQueue.peek() else null
                if (newHeadOE is OfMatchesIterator) {
                    nextWhenMatchesIterator(newHeadOE)
                }
            } else if (formerHeadOE is OfMatchesIterator) {
                if (formerHeadOE.nextPosition()) {
                    nextWhenMatchesIterator(formerHeadOE)
                }
            }
            return pendingQueue.isNotEmpty()
        }

        private fun nextWhenMatchesIterator(miOE: OfMatchesIterator) {
            val isHead = pendingQueue.isNotEmpty() && miOE === pendingQueue.peek()
            val subMatches = miOE.matchesIterator.getSubMatches()
            if (subMatches != null) {
                if (isHead) {
                    pendingQueue.poll()
                }
                enqueueCachedMatches(subMatches)
                if (miOE.nextPosition()) {
                    pendingQueue.add(miOE)
                }
            } else if (!isHead) {
                pendingQueue.add(miOE)
            }
        }

        private fun enqueueCachedMatches(thisMI: MatchesIterator?): Boolean {
            if (thisMI == null) return false
            while (thisMI.next()) {
                if (!enqueueCachedMatches(thisMI.getSubMatches())) {
                    pendingQueue.add(
                        CachedOE(
                            term = queryToTerm(thisMI.getQuery()),
                            startOffset = thisMI.startOffset(),
                            endOffset = thisMI.endOffset(),
                        ),
                    )
                }
            }
            return true
        }

        private fun queryToTerm(query: Query): String =
            queryToTermMap.getOrPut(query) {
                val sb = StringBuilder()
                query.visit(
                    object : QueryVisitor() {
                        override fun consumeTerms(query: Query, vararg terms: QueryTerm) {
                            for (t in terms) {
                                if (sb.isNotEmpty()) sb.append(' ')
                                sb.append(t.text)
                            }
                        }
                    },
                )
                if (sb.isNotEmpty()) sb.toString() else query.toString()
            }

        override fun freq(): Int = pendingQueue.peek().freq()

        override fun getTerm(): String? = pendingQueue.peek().getTerm()

        override fun startOffset(): Int = pendingQueue.peek().startOffset()

        override fun endOffset(): Int = pendingQueue.peek().endOffset()

        private class CachedOE(
            private val term: String,
            private val startOffset: Int,
            private val endOffset: Int,
        ) : OffsetsEnum() {
            override fun nextPosition(): Boolean = false

            override fun freq(): Int = 1

            override fun getTerm(): String = term

            override fun startOffset(): Int = startOffset

            override fun endOffset(): Int = endOffset
        }
    }

    /**
     * Merges multiple [OffsetsEnum] instances in ascending offset and term order via an in-place
     * binary min-heap, closing each child enum as it exhausts or on [close].
     */
    public class MultiOffsetsEnum(inner: List<OffsetsEnum>) : OffsetsEnum() {
        private val heap = OffsetsMinHeap(inner.size)
        private var started: Boolean = false

        init {
            for (oe in inner) {
                if (oe.nextPosition()) {
                    heap.add(oe)
                }
            }
        }

        override fun nextPosition(): Boolean {
            if (!started) {
                started = true
                return heap.isNotEmpty()
            }
            if (heap.isNotEmpty()) {
                val top = heap.poll()
                if (top.nextPosition()) {
                    heap.add(top)
                    return true
                } else {
                    top.close()
                }
                return heap.isNotEmpty()
            }
            return false
        }

        override fun freq(): Int = heap.peek().freq()

        override fun getTerm(): String? = heap.peek().getTerm()

        override fun startOffset(): Int = heap.peek().startOffset()

        override fun endOffset(): Int = heap.peek().endOffset()

        override fun close() {
            var firstError: Throwable? = null
            while (heap.isNotEmpty()) {
                val oe = heap.poll()
                try {
                    oe.close()
                } catch (t: Throwable) {
                    if (firstError == null) firstError = t else firstError.addSuppressed(t)
                }
            }
            if (firstError != null) throw firstError
        }
    }

    public companion object {
        /** Empty [OffsetsEnum] whose [nextPosition] immediately returns `false`. */
        public val EMPTY: OffsetsEnum = object : OffsetsEnum() {
            override fun nextPosition(): Boolean = false
            override fun freq(): Int = 0
            override fun getTerm(): String = throw UnsupportedOperationException()
            override fun startOffset(): Int = throw UnsupportedOperationException()
            override fun endOffset(): Int = throw UnsupportedOperationException()
        }

        private fun compareUnsignedUtf8(a: String, b: String): Int {
            if (a == b) return 0
            val ba = a.encodeToByteArray()
            val bb = b.encodeToByteArray()
            val limit = min(ba.size, bb.size)
            for (i in 0 until limit) {
                val diff = (ba[i].toInt() and 0xFF) - (bb[i].toInt() and 0xFF)
                if (diff != 0) return diff
            }
            return ba.size.compareTo(bb.size)
        }
    }
}

/**
 * Produces an [OffsetsEnum] of highlightable term offsets for a single field and document,
 * mirroring Apache Lucene's `org.apache.lucene.search.uhighlight.FieldOffsetStrategy`.
 */
public abstract class FieldOffsetStrategy(
    /** Highlighted field name. */
    public open val field: String,
) {
    /** Source used by this strategy to acquire character offsets. */
    public abstract val offsetSource: OffsetSource

    /**
     * Returns an [OffsetsEnum] for document [docId] in [reader] containing [content]. Callers
     * must close the returned enum when finished.
     */
    public abstract fun getOffsetsEnum(reader: LeafReader, docId: Int, content: String): OffsetsEnum

    /**
     * Collects [OffsetsEnum] instances directly from [leafReader] for [docId], combining exact
     * postings for [terms], span/phrase match offsets from [phraseHelper], and term-dictionary
     * expansions matching [automata].
     */
    protected fun createOffsetsEnumFromReader(
        leafReader: LeafReader,
        docId: Int,
        terms: List<String>,
        automata: List<LabelledCharArrayMatcher>,
        phraseHelper: PhraseHelper = PhraseHelper.NONE,
    ): OffsetsEnum {
        val termsIndex = leafReader.terms(field) ?: return OffsetsEnum.EMPTY
        val offsetsEnums = ArrayList<OffsetsEnum>()

        val exactTerms = if (phraseHelper.hasPositionSensitivity()) {
            phraseHelper.getAllPositionInsensitiveTerms()
        } else {
            terms
        }

        if (exactTerms.isNotEmpty()) {
            val termsEnum = termsIndex.iterator()
            for (term in exactTerms) {
                if (termsEnum.seekExact(term)) {
                    val postings = termsEnum.postings(PostingsEnum.OFFSETS)
                    if (docId == postings.advance(docId)) {
                        offsetsEnums.add(OffsetsEnum.OfPostings(term, postings))
                    }
                }
            }
        }

        if (phraseHelper.hasPositionSensitivity()) {
            phraseHelper.createOffsetsEnumsForSpans(leafReader, docId, offsetsEnums)
        }

        if (automata.isNotEmpty()) {
            val automataPostings = Array(automata.size) { ArrayList<PostingsEnum>() }
            val termsEnum = termsIndex.iterator()
            while (true) {
                val term = termsEnum.next() ?: break
                val chars = term.toCharArray()
                for (i in automata.indices) {
                    if (automata[i].match(chars, 0, chars.size)) {
                        val postings = termsEnum.postings(PostingsEnum.OFFSETS)
                        if (docId == postings.advance(docId)) {
                            automataPostings[i].add(postings)
                        }
                    }
                }
            }
            for (i in automata.indices) {
                val postingsList = automataPostings[i]
                if (postingsList.isEmpty()) continue
                val label = automata[i].label
                val sumFreq = postingsList.sumOf { it.freq() }
                for (pe in postingsList) {
                    offsetsEnums.add(OffsetsEnum.OfPostings(label, sumFreq, pe))
                }
            }
        }

        return when (offsetsEnums.size) {
            0 -> OffsetsEnum.EMPTY
            1 -> offsetsEnums[0]
            else -> OffsetsEnum.MultiOffsetsEnum(offsetsEnums)
        }
    }
}

/**
 * [FieldOffsetStrategy] returning [OffsetsEnum.EMPTY], used when the query highlights nothing,
 * mirroring Apache Lucene's `org.apache.lucene.search.uhighlight.NoOpOffsetStrategy`.
 */
public class NoOpOffsetStrategy private constructor() : FieldOffsetStrategy("_ignored_") {
    override val offsetSource: OffsetSource
        get() = OffsetSource.NONE_NEEDED

    override fun getOffsetsEnum(reader: LeafReader, docId: Int, content: String): OffsetsEnum =
        OffsetsEnum.EMPTY

    public companion object {
        /** Singleton instance. */
        public val INSTANCE: NoOpOffsetStrategy = NoOpOffsetStrategy()
    }
}

/**
 * [FieldOffsetStrategy] reading offsets directly from indexed postings (`PostingsEnum.OFFSETS`)
 * for exact [terms], optional multi-term [automata], and optional [phraseHelper], mirroring Apache
 * Lucene's `org.apache.lucene.search.uhighlight.PostingsOffsetStrategy`.
 */
public open class PostingsOffsetStrategy(
    field: String,
    private val terms: List<String>,
    private val automata: List<LabelledCharArrayMatcher> = emptyList(),
    private val phraseHelper: PhraseHelper = PhraseHelper.NONE,
) : FieldOffsetStrategy(field) {

    /** Constructs a [PostingsOffsetStrategy] from bundled [UHComponents]. */
    public constructor(components: UHComponents) : this(
        field = components.field,
        terms = components.terms,
        automata = components.automata,
        phraseHelper = components.phraseHelper,
    )

    override val offsetSource: OffsetSource
        get() = OffsetSource.POSTINGS

    override fun getOffsetsEnum(reader: LeafReader, docId: Int, content: String): OffsetsEnum =
        createOffsetsEnumFromReader(reader, docId, terms, automata, phraseHelper)
}

/**
 * Per-field passage extraction, scoring, and formatting coordinator, mirroring Apache Lucene's
 * `org.apache.lucene.search.uhighlight.FieldHighlighter`.
 */
public open class FieldHighlighter(
    /** Field being highlighted. */
    public val field: String,
    /** Strategy providing highlightable offset spans. */
    protected val fieldOffsetStrategy: FieldOffsetStrategy,
    /** Stateful break iterator defining passage boundaries. */
    protected val breakIterator: BreakIterator,
    /** Scorer ranking candidate passages. */
    protected val passageScorer: PassageScorer,
    /** Maximum number of highlighted passages returned. */
    protected val maxPassages: Int,
    /** Number of summary passages returned when no matches exist (`-1` uses [maxPassages]). */
    protected val maxNoHighlightPassages: Int,
    /** Formatter converting selected passages into the final snippet string. */
    protected val passageFormatter: PassageFormatter,
    /** Comparator ordering selected top passages before formatting. */
    protected val passageSortComparator: Comparator<Passage> = compareBy { it.startOffset },
) {
    /** Offset source configured on [fieldOffsetStrategy]. */
    public val offsetSource: OffsetSource
        get() = fieldOffsetStrategy.offsetSource

    /**
     * Highlights [content] for document [docId] in [reader], returning `null` if [content] is
     * empty or if neither matches nor summary passages are produced.
     */
    public open fun highlightFieldForDoc(reader: LeafReader, docId: Int, content: String): String? {
        if (content.isEmpty()) return null
        breakIterator.setText(content)

        return fieldOffsetStrategy.getOffsetsEnum(reader, docId, content).use { offsetsEnum ->
            var passages = highlightOffsetsEnums(offsetsEnum)
            if (passages.isEmpty()) {
                val summaryCount = if (maxNoHighlightPassages == -1) maxPassages else maxNoHighlightPassages
                passages = getSummaryPassagesNoHighlight(summaryCount)
            }
            if (passages.isNotEmpty()) {
                passageFormatter.format(passages, content)
            } else {
                null
            }
        }
    }

    /**
     * Returns up to [maxPassages] leading summary passages when no highlights are found.
     * [breakIterator] must already be positioned at the start of the text.
     */
    protected open fun getSummaryPassagesNoHighlight(maxPassages: Int): List<Passage> {
        breakIterator.first()
        val passages = ArrayList<Passage>(min(maxPassages, 10))
        var pos = breakIterator.current()
        while (passages.size < maxPassages) {
            val next = breakIterator.next()
            if (next == BreakIterator.DONE) break
            val passage = Passage()
            passage.startOffset = pos
            passage.endOffset = next
            passages.add(passage)
            pos = next
        }
        return passages
    }

    /**
     * Intersects [off] with [breakIterator] boundaries, scores candidate passages via
     * [passageScorer], retains up to [maxPassages], and returns them ordered by
     * [passageSortComparator].
     */
    protected open fun highlightOffsetsEnums(off: OffsetsEnum): List<Passage> {
        val contentLength = breakIterator.text.length
        if (!off.nextPosition()) {
            return emptyList()
        }

        val passageQueue = PassageMinHeap(min(64, max(1, maxPassages) + 1))
        var passage = Passage()
        var lastPassageEnd = 0

        do {
            val start = off.startOffset()
            if (start == -1) {
                throw IllegalArgumentException(
                    "field '$field' was indexed without offsets, cannot highlight",
                )
            }
            val end = off.endOffset()
            if (start < contentLength && end > contentLength) {
                continue
            }
            if (start >= passage.endOffset) {
                passage = maybeAddPassage(passageQueue, passageScorer, passage, contentLength)
                if (start >= contentLength) {
                    break
                }
                val center = start + (end - start) / 2
                val precInput = min(contentLength, max(0, max(start + 1, center)))
                val prec = breakIterator.preceding(precInput)
                val precOrZero = if (prec == BreakIterator.DONE) 0 else prec
                val newStart = min(start, max(precOrZero, lastPassageEnd))

                val follInput = max(0, min(contentLength, min(end - 1, center)))
                val foll = breakIterator.following(follInput)
                val follOrEnd = if (foll == BreakIterator.DONE) contentLength else foll
                lastPassageEnd = max(end, min(follOrEnd, contentLength))

                passage.startOffset = newStart
                passage.endOffset = lastPassageEnd
            }
            val term = off.getTerm() ?: ""
            passage.addMatch(start, end, term, off.freq())
        } while (off.nextPosition())

        maybeAddPassage(passageQueue, passageScorer, passage, contentLength)

        val passages = passageQueue.toMutableList()
        passages.sortWith(passageSortComparator)
        return passages
    }

    private fun maybeAddPassage(
        passageQueue: PassageMinHeap,
        scorer: PassageScorer,
        passage: Passage,
        contentLength: Int,
    ): Passage {
        if (passage.startOffset == -1) {
            return passage
        }
        if (maxPassages <= 0) {
            passage.reset()
            return passage
        }
        passage.score = scorer.score(passage, contentLength)
        return if (passageQueue.size == maxPassages && passage.score < passageQueue.peek().score) {
            passage.reset()
            passage
        } else {
            passageQueue.add(passage)
            if (passageQueue.size > maxPassages) {
                val evicted = passageQueue.poll()
                evicted.reset()
                evicted
            } else {
                Passage()
            }
        }
    }
}

private class OffsetsMinHeap(initialCapacity: Int) {
    private val heap = ArrayList<OffsetsEnum>(max(4, initialCapacity))

    fun isNotEmpty(): Boolean = heap.isNotEmpty()

    fun peek(): OffsetsEnum = heap[0]

    fun add(item: OffsetsEnum) {
        heap.add(item)
        siftUp(heap.size - 1)
    }

    fun poll(): OffsetsEnum {
        val top = heap[0]
        val lastIdx = heap.size - 1
        val last = heap.removeAt(lastIdx)
        if (lastIdx > 0) {
            heap[0] = last
            siftDown(0)
        }
        return top
    }

    private fun siftUp(index: Int) {
        var i = index
        while (i > 0) {
            val parent = (i - 1) ushr 1
            if (heap[i] < heap[parent]) {
                val tmp = heap[i]
                heap[i] = heap[parent]
                heap[parent] = tmp
                i = parent
            } else {
                break
            }
        }
    }

    private fun siftDown(index: Int) {
        var i = index
        val size = heap.size
        val half = size ushr 1
        while (i < half) {
            var child = (i shl 1) + 1
            val right = child + 1
            if (right < size && heap[right] < heap[child]) {
                child = right
            }
            if (heap[child] < heap[i]) {
                val tmp = heap[i]
                heap[i] = heap[child]
                heap[child] = tmp
                i = child
            } else {
                break
            }
        }
    }
}

private class PassageMinHeap(initialCapacity: Int) {
    private val heap = ArrayList<Passage>(max(4, initialCapacity))

    val size: Int
        get() = heap.size

    fun peek(): Passage = heap[0]

    fun add(item: Passage) {
        heap.add(item)
        siftUp(heap.size - 1)
    }

    fun poll(): Passage {
        val top = heap[0]
        val lastIdx = heap.size - 1
        val last = heap.removeAt(lastIdx)
        if (lastIdx > 0) {
            heap[0] = last
            siftDown(0)
        }
        return top
    }

    fun toMutableList(): MutableList<Passage> = ArrayList(heap)

    private fun comparePassages(left: Passage, right: Passage): Int {
        if (left.score < right.score) return -1
        if (left.score > right.score) return 1
        return left.startOffset - right.startOffset
    }

    private fun siftUp(index: Int) {
        var i = index
        while (i > 0) {
            val parent = (i - 1) ushr 1
            if (comparePassages(heap[i], heap[parent]) < 0) {
                val tmp = heap[i]
                heap[i] = heap[parent]
                heap[parent] = tmp
                i = parent
            } else {
                break
            }
        }
    }

    private fun siftDown(index: Int) {
        var i = index
        val sz = heap.size
        val half = sz ushr 1
        while (i < half) {
            var child = (i shl 1) + 1
            val right = child + 1
            if (right < sz && comparePassages(heap[right], heap[child]) < 0) {
                child = right
            }
            if (comparePassages(heap[child], heap[i]) < 0) {
                val tmp = heap[i]
                heap[i] = heap[child]
                heap[child] = tmp
                i = child
            } else {
                break
            }
        }
    }
}
