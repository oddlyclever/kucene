package com.oddlyclever.kucene.store.index

/**
 * Parallel parent, child, and sibling traversal arrays for a facet taxonomy, matching Apache
 * Lucene's `org.apache.lucene.facet.taxonomy.ParallelTaxonomyArrays`.
 */
public abstract class ParallelTaxonomyArrays {
    /** Read-only indexed view over a fixed-length taxonomy ordinal array. */
    public abstract class IntArray {
        /** Returns the ordinal stored at index [i]. */
        public abstract fun get(i: Int): Int

        /** Returns the number of elements backed by this array. */
        public abstract fun length(): Int
    }

    /** Returns the parent ordinal array (`parents[i]` is the parent of ordinal `i`). */
    public abstract fun parents(): IntArray

    /** Returns the first-child ordinal array (`children[i]` is the newest child of ordinal `i`). */
    public abstract fun children(): IntArray

    /** Returns the next-sibling ordinal array (`siblings[i]` is the older sibling of ordinal `i`). */
    public abstract fun siblings(): IntArray

    public companion object {
        /**
         * Wraps defensive copies of [parents], [children], and [siblings] as a
         * [ParallelTaxonomyArrays] instance.
         */
        public fun of(
            parents: kotlin.IntArray,
            children: kotlin.IntArray,
            siblings: kotlin.IntArray,
        ): ParallelTaxonomyArrays {
            val parentsCopy = parents.copyOf()
            val childrenCopy = children.copyOf()
            val siblingsCopy = siblings.copyOf()
            return object : ParallelTaxonomyArrays() {
                private val parentsView = wrapArray(parentsCopy)
                private val childrenView = wrapArray(childrenCopy)
                private val siblingsView = wrapArray(siblingsCopy)

                override fun parents(): IntArray = parentsView

                override fun children(): IntArray = childrenView

                override fun siblings(): IntArray = siblingsView
            }
        }

        private fun wrapArray(values: kotlin.IntArray): IntArray = object : IntArray() {
            override fun get(i: Int): Int = values[i]

            override fun length(): Int = values.size
        }
    }
}

/**
 * Read-only view of a hierarchical facet taxonomy mapping category paths to integer ordinals and
 * exposing parallel parent/child/sibling adjacency arrays, matching Apache Lucene's
 * `org.apache.lucene.facet.taxonomy.TaxonomyReader`.
 */
public interface TaxonomyReader : AutoCloseable {
    /**
     * Iterates over direct children ordinals of a category via sibling links, matching Apache
     * Lucene's `TaxonomyReader.ChildrenIterator`.
     */
    public class ChildrenIterator(
        private var child: Int,
        private val siblings: ParallelTaxonomyArrays.IntArray,
    ) {
        /** Returns the next child ordinal, or [INVALID_ORDINAL] when exhausted. */
        public fun next(): Int {
            val res = child
            if (child != INVALID_ORDINAL) {
                child = siblings.get(child)
            }
            return res
        }
    }

    /** Total number of category ordinals in this taxonomy, including [ROOT_ORDINAL]. */
    public val size: Int

    /** Returns the ordinal for [path], or [INVALID_ORDINAL] if absent. */
    public fun getOrdinal(path: List<String>): Int

    /** Returns the path components for [ordinal], or `null` if out of range. */
    public fun getPath(ordinal: Int): List<String>?

    /** Returns the parent ordinal of [ordinal], or [INVALID_ORDINAL] for [ROOT_ORDINAL]. */
    public fun getParent(ordinal: Int): Int

    /** Returns the parent ordinal array indexed by category ordinal. */
    public fun parents(): kotlin.IntArray

    /** Returns the first-child ordinal array indexed by category ordinal. */
    public fun children(): kotlin.IntArray

    /** Returns the next-sibling ordinal array indexed by category ordinal. */
    public fun siblings(): kotlin.IntArray

    /**
     * Returns [ParallelTaxonomyArrays] providing read-only parent, child, and sibling views for
     * tree traversal.
     */
    public fun getParallelTaxonomyArrays(): ParallelTaxonomyArrays =
        ParallelTaxonomyArrays.of(parents(), children(), siblings())

    /** Returns a [ChildrenIterator] over the immediate child ordinals of [ordinal]. */
    public fun getChildren(ordinal: Int): ChildrenIterator {
        val arrays = getParallelTaxonomyArrays()
        val ch = arrays.children()
        val firstChild = if (ordinal in 0 until ch.length()) ch.get(ordinal) else INVALID_ORDINAL
        return ChildrenIterator(firstChild, arrays.siblings())
    }

    /** Resolves category ordinals for every path in [categoryPaths] in bulk. */
    public fun getBulkOrdinals(categoryPaths: List<List<String>>): kotlin.IntArray =
        kotlin.IntArray(categoryPaths.size) { getOrdinal(categoryPaths[it]) }

    /** Resolves category paths for every ordinal in [ordinals] in bulk (`null` if missing). */
    public fun getBulkPath(ordinals: kotlin.IntArray): List<List<String>?> =
        ordinals.map { getPath(it) }

    /** Returns commit user metadata persisted with this taxonomy snapshot. */
    public fun getCommitUserData(): Map<String, String> = emptyMap()

    /** Returns the current reference count of this reader. */
    public fun getRefCount(): Int = 1

    /** Increments the reference count of this reader. */
    public fun incRef() {}

    /** Increments the reference count iff it is currently positive, returning whether it succeeded. */
    public fun tryIncRef(): Boolean = getRefCount() > 0

    /** Decrements the reference count of this reader, closing underlying resources at zero. */
    public fun decRef() {
        close()
    }

    /** Opens an updated reader if the underlying taxonomy changed, or returns `null`. */
    public fun doOpenIfChanged(): TaxonomyReader? = null

    public companion object {
        /** Sentinel ordinal indicating a missing category or root parent (`-1`). */
        public const val INVALID_ORDINAL: Int = -1

        /** Ordinal of the taxonomy root category (`0`). */
        public const val ROOT_ORDINAL: Int = 0

        /** Opens an updated reader if [oldTaxoReader]'s taxonomy changed, or returns `null`. */
        @Suppress("UNCHECKED_CAST")
        public fun <T : TaxonomyReader> openIfChanged(oldTaxoReader: T): T? =
            oldTaxoReader.doOpenIfChanged() as T?
    }
}

/**
 * Dynamically builds a hierarchical category taxonomy alongside a search index, matching Apache
 * Lucene's `org.apache.lucene.facet.taxonomy.TaxonomyWriter`.
 */
public interface TaxonomyWriter : AutoCloseable {
    /** Total number of category ordinals currently in the taxonomy (including root ordinal `0`). */
    public val size: Int

    /**
     * Ensures [categoryPath] and all its ancestor paths exist in the taxonomy and returns the
     * assigned integer ordinal.
     */
    public fun addCategory(categoryPath: List<String>): Int

    /**
     * Returns the parent ordinal of [ordinal], or [TaxonomyReader.INVALID_ORDINAL] for
     * [TaxonomyReader.ROOT_ORDINAL].
     */
    public fun getParent(ordinal: Int): Int

    /** Sets custom user commit metadata persisted on subsequent commits. */
    public fun setLiveCommitData(commitUserData: Map<String, String>)

    /** Returns the live commit metadata configured via [setLiveCommitData]. */
    public fun getLiveCommitData(): Map<String, String>

    /** Flushes buffered taxonomy state ahead of a two-phase [commit]. */
    public fun prepareCommit(): Long

    /** Commits all pending taxonomy categories and returns the resulting commit generation. */
    public fun commit(): Long

    /** Discards uncommitted taxonomy changes and closes this writer. */
    public fun rollback()
}
