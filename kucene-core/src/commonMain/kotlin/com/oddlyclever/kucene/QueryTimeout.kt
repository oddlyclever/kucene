package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FilterIndexReader
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.FilterPostingsEnum
import com.oddlyclever.kucene.store.index.FilterTerms
import com.oddlyclever.kucene.store.index.FilterTermsEnum
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Checks whether an ongoing search operation has exceeded its time budget and should exit early,
 * matching Apache Lucene's `org.apache.lucene.index.QueryTimeout`.
 */
public fun interface QueryTimeout {
    /** Returns `true` when query execution should terminate as soon as practical. */
    public fun shouldExit(): Boolean
}

/**
 * Monotonic wall-clock implementation of [QueryTimeout] expiring after [timeAllowedMillis]
 * milliseconds (negative values never time out; `0` expires immediately), matching Apache
 * Lucene's `org.apache.lucene.index.QueryTimeoutImpl`.
 */
public class QueryTimeoutImpl(
    private val timeAllowedMillis: Long,
) : QueryTimeout {
    private val mark: TimeMark = TimeSource.Monotonic.markNow()
    private var active: Boolean = timeAllowedMillis >= 0L

    override fun shouldExit(): Boolean {
        if (!active) return false
        return if (timeAllowedMillis == 0L) {
            true
        } else {
            mark.elapsedNow().inWholeMilliseconds >= timeAllowedMillis
        }
    }

    /** Cancels this timeout so subsequent [shouldExit] calls return `false`. */
    public fun reset() {
        active = false
    }
}

/**
 * Wraps a [Collector] to abort collection via [CollectionTerminatedException] once [timeout]
 * expires, matching Apache Lucene's `org.apache.lucene.search.TimeLimitingCollector`.
 */
public class TimeLimitingCollector(
    delegate: Collector,
    /** Timeout policy checked before entering each segment and before collecting each hit. */
    public val timeout: QueryTimeout,
) : FilterCollector(delegate) {
    /** `true` if collection terminated early because `timeout.shouldExit()` returned `true`. */
    public var timedOut: Boolean = false
        private set

    override fun getLeafCollector(context: LeafReaderContext): LeafCollector {
        if (timeout.shouldExit()) {
            timedOut = true
            throw CollectionTerminatedException()
        }
        val inner = delegate.getLeafCollector(context)
        return object : FilterLeafCollector(inner) {
            override fun collect(doc: Int) {
                if (timeout.shouldExit()) {
                    timedOut = true
                    throw CollectionTerminatedException()
                }
                delegate.collect(doc)
            }
        }
    }
}

/**
 * Thrown by [ExitableLeafReader] / [ExitableIndexReader] when [QueryTimeout.shouldExit] returns
 * `true` during index traversal, matching Apache Lucene's
 * `ExitableDirectoryReader.ExitingReaderException`.
 */
public class ExitingReaderException(
    message: String,
) : RuntimeException(message)

/**
 * [FilterLeafReader] that enforces [timeout] across term dictionary iteration, postings iteration,
 * and point traversal, throwing [ExitingReaderException] when exceeded, matching Apache Lucene's
 * `ExitableDirectoryReader.ExitableFilterAtomicReader`.
 */
public open class ExitableLeafReader(
    delegate: LeafReader,
    /** Timeout policy consulted during segment term and point reads. */
    public val timeout: QueryTimeout,
) : FilterLeafReader(delegate) {
    private fun checkAndThrow(msg: String) {
        if (timeout.shouldExit()) {
            throw ExitingReaderException(
                "The request took too long to execute ($msg). Timeout: $timeout",
            )
        }
    }

    override fun terms(field: String): Terms? {
        checkAndThrow("terms($field)")
        return delegate.terms(field)?.let { ExitableTerms(it, timeout) }
    }

    override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? {
        checkAndThrow("longPointRange($field)")
        return delegate.longPointRange(field, minValue, maxValue)?.let { ExitableDocIdSetIterator(it, timeout, field) }
    }

    override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? {
        checkAndThrow("doublePointRange($field)")
        return delegate.doublePointRange(field, minValue, maxValue)?.let { ExitableDocIdSetIterator(it, timeout, field) }
    }

    override fun latLonPoints(
        field: String,
        boxes: List<IntArray>,
        accept: (lat: Int, lon: Int) -> Boolean,
    ): DocIdSetIterator? {
        checkAndThrow("latLonPoints($field)")
        return delegate.latLonPoints(field, boxes, accept)?.let { ExitableDocIdSetIterator(it, timeout, field) }
    }

    override fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean {
        checkAndThrow("visitPoints($field)")
        return delegate.visitPoints(field) { docId, packed ->
            checkAndThrow("visitPoints($field)")
            visit(docId, packed)
        }
    }

    private class ExitableTerms(
        delegate: Terms,
        private val timeout: QueryTimeout,
    ) : FilterTerms(delegate) {
        override fun iterator(): TermsEnum = ExitableTermsEnum(delegate.iterator(), timeout)
    }

    private class ExitableTermsEnum(
        delegate: TermsEnum,
        private val timeout: QueryTimeout,
    ) : FilterTermsEnum(delegate) {
        private fun checkAndThrow(op: String) {
            if (timeout.shouldExit()) {
                throw ExitingReaderException("Timeout exceeded while iterating terms ($op): $timeout")
            }
        }

        override fun next(): String? {
            checkAndThrow("next")
            return delegate.next()
        }

        override fun seekExact(term: String): Boolean {
            checkAndThrow("seekExact")
            return delegate.seekExact(term)
        }

        override fun seekCeil(term: String): SeekStatus {
            checkAndThrow("seekCeil")
            return delegate.seekCeil(term)
        }

        override fun postings(flags: Int): PostingsEnum {
            checkAndThrow("postings")
            return ExitablePostingsEnum(delegate.postings(flags), timeout)
        }

        override fun impacts(flags: Int): ImpactsEnum {
            checkAndThrow("impacts")
            return delegate.impacts(flags)
        }
    }

    private class ExitablePostingsEnum(
        delegate: PostingsEnum,
        private val timeout: QueryTimeout,
    ) : FilterPostingsEnum(delegate) {
        private fun checkAndThrow(op: String) {
            if (timeout.shouldExit()) {
                throw ExitingReaderException("Timeout exceeded while iterating postings ($op): $timeout")
            }
        }

        override fun nextDoc(): Int {
            checkAndThrow("nextDoc")
            return delegate.nextDoc()
        }

        override fun advance(target: Int): Int {
            checkAndThrow("advance")
            return delegate.advance(target)
        }
    }

    private class ExitableDocIdSetIterator(
        private val delegate: DocIdSetIterator,
        private val timeout: QueryTimeout,
        private val field: String,
    ) : DocIdSetIterator() {
        private fun checkAndThrow(op: String) {
            if (timeout.shouldExit()) {
                throw ExitingReaderException("Timeout exceeded while iterating points on '$field' ($op): $timeout")
            }
        }

        override fun docID(): Int = delegate.docID()

        override fun nextDoc(): Int {
            checkAndThrow("nextDoc")
            return delegate.nextDoc()
        }

        override fun advance(target: Int): Int {
            checkAndThrow("advance")
            return delegate.advance(target)
        }

        override fun cost(): Long = delegate.cost()
    }
}

/**
 * [FilterIndexReader] wrapping every leaf segment in an [ExitableLeafReader] bounded by [timeout],
 * matching Apache Lucene's `org.apache.lucene.index.ExitableDirectoryReader`.
 */
public open class ExitableIndexReader(
    delegate: IndexReader,
    /** Timeout policy enforced across every leaf segment. */
    public val timeout: QueryTimeout,
) : FilterIndexReader(delegate, { leaf -> ExitableLeafReader(leaf, timeout) }) {
    public companion object {
        /** Wraps [reader] with [ExitableIndexReader] using [timeout]. */
        public fun wrap(reader: IndexReader, timeout: QueryTimeout): IndexReader =
            ExitableIndexReader(reader, timeout)
    }
}
