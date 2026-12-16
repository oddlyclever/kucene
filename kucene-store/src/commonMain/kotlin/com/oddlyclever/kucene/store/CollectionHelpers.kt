package com.oddlyclever.kucene.store

/**
 * Merged sorted view across multiple sorted [Iterator]s, matching Apache Lucene 10.6's
 * `org.apache.lucene.util.MergedIterator`.
 *
 * When [removeDuplicates] is `true`, equal elements emitted across different input iterators are
 * deduplicated (duplicates inside a single iterator are preserved). `Iterator.remove()` is
 * intentionally omitted because Kotlin's [Iterator] is read-only (matching Lucene's
 * `UnsupportedOperationException`).
 */
public class MergedIterator<T : Comparable<T>> private constructor(
    private val removeDuplicates: Boolean,
    private val iterators: Array<out Iterator<T>>,
    @Suppress("UNUSED_PARAMETER") marker: Int,
) : Iterator<T> {
    private class SubIterator<I : Comparable<I>>(
        val iterator: Iterator<I>,
        var current: I?,
        val index: Int,
    )

    private var current: T? = null
    private val queue: PriorityQueue<SubIterator<T>> = PriorityQueue.usingComparator(
        iterators.size,
        compareBy<SubIterator<T>> { it.current!! }.thenBy { it.index },
    )
    private val top: Array<SubIterator<T>?> = arrayOfNulls(iterators.size)
    private var numTop: Int = 0

    /** Creates a deduplicating [MergedIterator] over [iterators]. */
    public constructor(vararg iterators: Iterator<T>) : this(true, iterators, 0)

    /** Creates a [MergedIterator] over [iterators] with configurable duplicate removal. */
    public constructor(removeDuplicates: Boolean, vararg iterators: Iterator<T>) : this(
        removeDuplicates,
        iterators,
        0,
    )

    init {
        var index = 0
        for (iterator in iterators) {
            if (iterator.hasNext()) {
                queue.add(SubIterator(iterator, iterator.next(), index++))
            }
        }
    }

    override fun hasNext(): Boolean {
        if (queue.size() > 0) return true
        for (i in 0 until numTop) {
            if (top[i]!!.iterator.hasNext()) return true
        }
        return false
    }

    override fun next(): T {
        pushTop()
        if (queue.size() > 0) {
            pullTop()
        } else {
            current = null
        }
        return current ?: throw NoSuchElementException()
    }

    private fun pullTop() {
        val first = queue.pop()!!
        top[numTop++] = first
        if (removeDuplicates) {
            while (queue.size() > 0 && queue.top()!!.current == first.current) {
                top[numTop++] = queue.pop()!!
            }
        }
        current = first.current
    }

    private fun pushTop() {
        for (i in 0 until numTop) {
            val sub = top[i]!!
            if (sub.iterator.hasNext()) {
                sub.current = sub.iterator.next()
                queue.add(sub)
            } else {
                sub.current = null
            }
        }
        numTop = 0
    }
}

/**
 * Multi-valued map storing sets of distinct values per key, matching Lucene's
 * `org.apache.lucene.util.MapOfSets`.
 */
public class MapOfSets<K, V>(
    private val theMap: MutableMap<K, MutableSet<V>>,
) {
    /** Returns the backing map wrapped by this [MapOfSets]. */
    public fun getMap(): MutableMap<K, MutableSet<V>> = theMap

    /** Adds [value] to the set mapped to [key] and returns the resulting set size. */
    public fun put(key: K, value: V): Int {
        val set = theMap.getOrPut(key) { HashSet(23) }
        set.add(value)
        return set.size
    }

    /** Adds all elements of [values] to the set mapped to [key] and returns the resulting set size. */
    public fun putAll(key: K, values: Collection<V>): Int {
        val set = theMap.getOrPut(key) { HashSet(23) }
        set.addAll(values)
        return set.size
    }
}

/**
 * Container allowing a reference to be assigned at most once, matching Lucene's
 * `org.apache.lucene.util.SetOnce`.
 */
public class SetOnce<T> {
    /** Thrown when attempting to assign a second value via [SetOnce.set]. */
    public class AlreadySetException : IllegalStateException("The object cannot be set twice!")

    private var assigned: Boolean = false
    private var obj: T? = null

    /** Creates an unset [SetOnce] container. */
    public constructor()

    /** Creates a [SetOnce] container pre-populated with [obj]. */
    public constructor(obj: T) {
        this.obj = obj
        this.assigned = true
    }

    /**
     * Assigns [obj] if not already set.
     *
     * @throws AlreadySetException if a value has already been set.
     */
    public fun set(obj: T) {
        if (!trySet(obj)) {
            throw AlreadySetException()
        }
    }

    /** Attempts to assign [obj], returning `true` if successful or `false` if already set. */
    public fun trySet(obj: T): Boolean {
        if (assigned) return false
        this.obj = obj
        assigned = true
        return true
    }

    /** Returns the assigned value, or `null` if [set] has not been called yet. */
    public fun get(): T? = obj
}

/**
 * Simple reference counter invoking [release] when the count reaches zero, matching Lucene's
 * `org.apache.lucene.util.RefCount`.
 */
public open class RefCount<T>(
    protected val obj: T,
) {
    private var refCount: Int = 1

    /** Hook invoked once when [decRef] brings the reference count down to `0`. */
    protected open fun release() {}

    /** Decrements the reference count and calls [release] on reaching `0`. */
    public fun decRef() {
        val rc = --refCount
        if (rc == 0) {
            var success = false
            try {
                release()
                success = true
            } finally {
                if (!success) {
                    refCount++
                }
            }
        } else if (rc < 0) {
            throw IllegalStateException("too many decRef calls: refCount is $rc after decrement")
        }
    }

    /** Returns the managed object. */
    public fun get(): T = obj

    /** Returns the current reference count. */
    public fun getRefCount(): Int = refCount

    /** Increments the reference count (requires `getRefCount() > 0`). */
    public fun incRef() {
        check(refCount > 0) { "cannot increment refCount after release" }
        refCount++
    }
}

/**
 * Filtering decorator over an [Iterator], matching Lucene's
 * `org.apache.lucene.util.FilterIterator`. `Iterator.remove()` is intentionally omitted because
 * Kotlin's [Iterator] is read-only (matching Lucene's `UnsupportedOperationException`).
 */
public abstract class FilterIterator<T, InnerT : T>(
    private val iterator: Iterator<InnerT>,
) : Iterator<T> {
    private var next: T? = null
    private var nextIsSet: Boolean = false

    /** Returns `true` when [item] should be yielded by this iterator. */
    protected abstract fun predicateFunction(item: InnerT): Boolean

    override fun hasNext(): Boolean = nextIsSet || setNext()

    override fun next(): T {
        if (!hasNext()) {
            throw NoSuchElementException()
        }
        nextIsSet = false
        @Suppress("UNCHECKED_CAST")
        return next as T
    }

    private fun setNext(): Boolean {
        while (iterator.hasNext()) {
            val item = iterator.next()
            if (predicateFunction(item)) {
                next = item
                nextIsSet = true
                return true
            }
        }
        return false
    }
}
