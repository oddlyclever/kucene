package com.oddlyclever.kucene.store.index

/**
 * Utility constructors and typed readers for segment doc-values iterators, matching Apache Lucene's
 * `org.apache.lucene.index.DocValues`.
 */
public object DocValues {
    /** Returns an empty [BinaryDocValues] yielding no documents. */
    public fun emptyBinary(): BinaryDocValues = object : BinaryDocValues() {
        private var doc = -1
        override fun docID(): Int = doc
        override fun nextDoc(): Int {
            doc = NO_MORE_DOCS
            return doc
        }
        override fun advance(target: Int): Int = nextDoc()
        override fun advanceExact(target: Int): Boolean {
            doc = target
            return false
        }
        override fun cost(): Long = 0L
        override fun binaryValue(): ByteArray = throw NoSuchElementException("emptyBinary has no values")
    }

    /** Returns an empty [NumericDocValues] yielding no documents. */
    public fun emptyNumeric(): NumericDocValues = object : NumericDocValues() {
        private var doc = -1
        override fun docID(): Int = doc
        override fun nextDoc(): Int {
            doc = NO_MORE_DOCS
            return doc
        }
        override fun advance(target: Int): Int = nextDoc()
        override fun advanceExact(target: Int): Boolean {
            doc = target
            return false
        }
        override fun cost(): Long = 0L
        override fun longValue(): Long = throw NoSuchElementException("emptyNumeric has no values")
    }

    /** Returns an empty [SortedDocValues] yielding no documents. */
    public fun emptySorted(): SortedDocValues = object : SortedDocValues() {
        private var doc = -1
        override fun docID(): Int = doc
        override fun nextDoc(): Int {
            doc = NO_MORE_DOCS
            return doc
        }
        override fun advance(target: Int): Int = nextDoc()
        override fun advanceExact(target: Int): Boolean {
            doc = target
            return false
        }
        override fun cost(): Long = 0L
        override fun ordValue(): Int = throw NoSuchElementException("emptySorted has no values")
        override fun lookupOrd(ord: Int): ByteArray = throw IndexOutOfBoundsException("emptySorted has no values")
        override fun getValueCount(): Int = 0
    }

    /** Returns an empty [SortedNumericDocValues] yielding no documents. */
    public fun emptySortedNumeric(): SortedNumericDocValues = object : SortedNumericDocValues() {
        private var doc = -1
        override fun docID(): Int = doc
        override fun nextDoc(): Int {
            doc = NO_MORE_DOCS
            return doc
        }
        override fun advance(target: Int): Int = nextDoc()
        override fun advanceExact(target: Int): Boolean {
            doc = target
            return false
        }
        override fun cost(): Long = 0L
        override fun longValues(): LongArray = LongArray(0)
    }

    /** Returns an empty [SortedSetDocValues] yielding no documents. */
    public fun emptySortedSet(): SortedSetDocValues = object : SortedSetDocValues() {
        private var doc = -1
        override fun docID(): Int = doc
        override fun nextDoc(): Int {
            doc = NO_MORE_DOCS
            return doc
        }
        override fun advance(target: Int): Int = nextDoc()
        override fun advanceExact(target: Int): Boolean {
            doc = target
            return false
        }
        override fun cost(): Long = 0L
        override fun docValueCount(): Int = 0
        override fun nextOrd(): Long = throw NoSuchElementException("emptySortedSet has no values")
        override fun lookupOrd(ord: Long): ByteArray = throw IndexOutOfBoundsException("emptySortedSet has no values")
        override fun getValueCount(): Long = 0
    }

    private class SingletonSortedSetDocValues(
        val delegate: SortedDocValues,
    ) : SortedSetDocValues() {
        override fun docID(): Int = delegate.docID()
        override fun nextDoc(): Int = delegate.nextDoc()
        override fun advance(target: Int): Int = delegate.advance(target)
        override fun advanceExact(target: Int): Boolean = delegate.advanceExact(target)
        override fun cost(): Long = delegate.cost()
        override fun docValueCount(): Int = 1
        override fun nextOrd(): Long = delegate.ordValue().toLong()
        override fun lookupOrd(ord: Long): ByteArray = delegate.lookupOrd(ord.toInt())
        override fun getValueCount(): Long = delegate.getValueCount().toLong()
    }

    private class SingletonSortedNumericDocValues(
        val delegate: NumericDocValues,
    ) : SortedNumericDocValues() {
        override fun docID(): Int = delegate.docID()
        override fun nextDoc(): Int = delegate.nextDoc()
        override fun advance(target: Int): Int = delegate.advance(target)
        override fun advanceExact(target: Int): Boolean = delegate.advanceExact(target)
        override fun cost(): Long = delegate.cost()
        override fun longValues(): LongArray = longArrayOf(delegate.longValue())
    }

    /** Wraps a single-valued [SortedDocValues] view as a [SortedSetDocValues]. */
    public fun singleton(dv: SortedDocValues): SortedSetDocValues =
        SingletonSortedSetDocValues(dv)

    /** Returns the underlying [SortedDocValues] if [dv] was created by [singleton], or `null`. */
    public fun unwrapSingleton(dv: SortedSetDocValues): SortedDocValues? =
        (dv as? SingletonSortedSetDocValues)?.delegate

    /** Wraps a single-valued [NumericDocValues] view as a [SortedNumericDocValues]. */
    public fun singleton(dv: NumericDocValues): SortedNumericDocValues =
        SingletonSortedNumericDocValues(dv)

    /** Returns the underlying [NumericDocValues] if [dv] was created by [singleton], or `null`. */
    public fun unwrapSingleton(dv: SortedNumericDocValues): NumericDocValues? =
        (dv as? SingletonSortedNumericDocValues)?.delegate

    private fun checkField(reader: LeafReader, field: String, vararg expected: DocValuesType) {
        val fi = reader.fieldInfos.fieldInfo(field) ?: return
        val actual = fi.docValuesType
        if (actual !in expected) {
            throw IllegalStateException(
                "unexpected docvalues type $actual for field '$field' (expected=${expected.contentToString()}). Re-index with correct docvalues type.",
            )
        }
    }

    /**
     * Returns [NumericDocValues] for [field] in [reader], or [emptyNumeric] if absent, throwing
     * [IllegalStateException] if [field] exists with a different [DocValuesType].
     */
    public fun getNumeric(reader: LeafReader, field: String): NumericDocValues =
        reader.numericDocValues(field) ?: run {
            checkField(reader, field, DocValuesType.NUMERIC)
            emptyNumeric()
        }

    /**
     * Returns [BinaryDocValues] for [field] in [reader], or [emptyBinary] if absent, throwing
     * [IllegalStateException] if [field] exists with a different [DocValuesType].
     */
    public fun getBinary(reader: LeafReader, field: String): BinaryDocValues =
        reader.binaryDocValues(field) ?: run {
            checkField(reader, field, DocValuesType.BINARY)
            emptyBinary()
        }

    /**
     * Returns [SortedDocValues] for [field] in [reader], or [emptySorted] if absent, throwing
     * [IllegalStateException] if [field] exists with a different [DocValuesType].
     */
    public fun getSorted(reader: LeafReader, field: String): SortedDocValues =
        reader.sortedDocValues(field) ?: run {
            checkField(reader, field, DocValuesType.SORTED)
            emptySorted()
        }

    /**
     * Returns [SortedNumericDocValues] for [field] in [reader] (wrapping single-valued
     * `NUMERIC` fields via [singleton], or returning [emptySortedNumeric] if absent), throwing
     * [IllegalStateException] if [field] exists with an incompatible [DocValuesType].
     */
    public fun getSortedNumeric(reader: LeafReader, field: String): SortedNumericDocValues {
        reader.sortedNumericDocValues(field)?.let { return it }
        reader.numericDocValues(field)?.let { return singleton(it) }
        checkField(reader, field, DocValuesType.SORTED_NUMERIC, DocValuesType.NUMERIC)
        return emptySortedNumeric()
    }

    /**
     * Returns [SortedSetDocValues] for [field] in [reader] (wrapping single-valued `SORTED`
     * fields via [singleton], or returning [emptySortedSet] if absent), throwing
     * [IllegalStateException] if [field] exists with an incompatible [DocValuesType].
     */
    public fun getSortedSet(reader: LeafReader, field: String): SortedSetDocValues {
        reader.sortedSetDocValues(field)?.let { return it }
        reader.sortedDocValues(field)?.let { return singleton(it) }
        checkField(reader, field, DocValuesType.SORTED_SET, DocValuesType.SORTED)
        return emptySortedSet()
    }

    /** Returns `true` if [fields] doc values in [context] are cacheable (always `true` for immutable segments). */
    public fun isCacheable(
        @Suppress("UNUSED_PARAMETER") context: LeafReaderContext,
        vararg @Suppress("UNUSED_PARAMETER") fields: String,
    ): Boolean = true
}
