package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.FilterPostingsEnum
import com.oddlyclever.kucene.store.index.FilterTerms
import com.oddlyclever.kucene.store.index.FilterTermsEnum
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.TermVectors
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind

/**
 * Single-document [LeafReader] wrapping a single field's [Terms] (typically derived from term
 * vectors or an in-memory single-document index), matching Apache Lucene's
 * `org.apache.lucene.search.highlight.TermVectorLeafReader`.
 *
 * The exposed [fieldInfos] derives its [IndexOptions] from [Terms.hasFreqs],
 * [Terms.hasPositions], and [Terms.hasOffsets], and sets `storePayloads = fieldTerms.hasPayloads()`.
 *
 * All Kucene [LeafReader] data accessors (`numericDocValues`, `binaryDocValues`,
 * `sortedDocValues`, `sortedSetDocValues`, `sortedNumericDocValues`, `floatVectorValues`,
 * `byteVectorValues`, `norms`, point queries, and [termVectors]) are inherited or implemented under
 * Kotlin names. Lucene-internal segment/cache plumbing (`checkIntegrity`, `getCoreCacheHelper`,
 * `getReaderCacheHelper`, `getDocValuesSkipper`, `getMetaData`, `searchNearestVectors`) is
 * intentionally omitted.
 */
public class TermVectorLeafReader(
    /** Single indexed field exposed by this reader. */
    public val field: String,
    private val fieldTerms: Terms,
) : LeafReader() {

    override val maxDoc: Int
        get() = 1

    override val numDocs: Int
        get() = 1

    override val liveDocs: Bits?
        get() = null

    override val fieldInfos: FieldInfos = run {
        val indexOptions = when {
            !fieldTerms.hasFreqs() -> IndexOptions.DOCS
            !fieldTerms.hasPositions() -> IndexOptions.DOCS_AND_FREQS
            !fieldTerms.hasOffsets() -> IndexOptions.DOCS_AND_FREQS_AND_POSITIONS
            else -> IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
        }
        val info = FieldInfo(
            name = field,
            number = 0,
            indexOptions = indexOptions,
            storeTermVector = true,
            omitNorms = true,
            storePayloads = fieldTerms.hasPayloads(),
            docValuesType = DocValuesType.NONE,
            vectorDimension = 0,
            vectorEncoding = VectorEncoding.FLOAT32,
            vectorSimilarity = VectorSimilarityKind.EUCLIDEAN,
            attributes = emptyMap(),
        )
        FieldInfos(listOf(info))
    }

    override fun terms(field: String): Terms? = if (this.field == field) fieldTerms else null

    override fun norms(field: String): NumericDocValues? = null

    override fun storedFields(): StoredFields = EMPTY_STORED_FIELDS

    override fun termVectors(): TermVectors = TermVectors.EMPTY

    override fun close(): Unit = Unit

    private companion object {
        private val EMPTY_STORED_FIELDS = object : StoredFields {
            override fun document(docId: Int): StoredDocument = StoredDocument()
        }
    }
}

/**
 * [FilterLeafReader] that overlays a single-document [overlayReader] (`maxDoc == 1`) onto one
 * field ([overlayField]), remapping its single document ID `0` to [targetDocId], while delegating
 * all other fields and reader metadata to [delegate], matching Apache Lucene's
 * `org.apache.lucene.search.uhighlight.OverlaySingleDocTermsLeafReader`.
 *
 * Lucene-internal cache helpers (`getCoreCacheHelper`, `getReaderCacheHelper`) are intentionally
 * omitted as JVM segment-cache plumbing.
 */
public open class OverlaySingleDocTermsLeafReader(
    delegate: LeafReader,
    private val overlayReader: LeafReader,
    private val overlayField: String,
    private val targetDocId: Int,
) : FilterLeafReader(delegate) {

    init {
        require(overlayReader.maxDoc == 1) {
            "overlayReader.maxDoc must be 1 (got: ${overlayReader.maxDoc})"
        }
    }

    override fun terms(field: String): Terms? {
        if (overlayField != field) {
            return delegate.terms(field)
        }
        val overlayTerms = overlayReader.terms(field) ?: return null
        if (targetDocId == 0) {
            return overlayTerms
        }
        return OverlayTerms(overlayTerms, targetDocId)
    }

    private class OverlayTerms(
        delegate: Terms,
        private val targetDocId: Int,
    ) : FilterTerms(delegate) {
        override fun iterator(): TermsEnum = OverlayTermsEnum(delegate.iterator(), targetDocId)
    }

    private class OverlayTermsEnum(
        delegate: TermsEnum,
        private val targetDocId: Int,
    ) : FilterTermsEnum(delegate) {
        override fun postings(flags: Int): PostingsEnum =
            OverlayPostingsEnum(delegate.postings(flags), targetDocId)

        override fun impacts(flags: Int): ImpactsEnum =
            OverlayImpactsEnum(delegate.impacts(flags), targetDocId)
    }

    private class OverlayPostingsEnum(
        delegate: PostingsEnum,
        private val targetDocId: Int,
    ) : FilterPostingsEnum(delegate) {
        override fun nextDoc(): Int {
            val doc = super.nextDoc()
            return if (doc == 0) targetDocId else doc
        }

        override fun advance(target: Int): Int {
            var doc = nextDoc()
            while (doc < target) {
                doc = nextDoc()
            }
            return doc
        }

        override fun docID(): Int {
            val doc = super.docID()
            return if (doc == 0) targetDocId else doc
        }
    }

    private class OverlayImpactsEnum(
        private val impactsDelegate: ImpactsEnum,
        private val targetDocId: Int,
    ) : ImpactsEnum() {
        override fun docID(): Int {
            val doc = impactsDelegate.docID()
            return if (doc == 0) targetDocId else doc
        }

        override fun nextDoc(): Int {
            val doc = impactsDelegate.nextDoc()
            return if (doc == 0) targetDocId else doc
        }

        override fun advance(target: Int): Int {
            var doc = nextDoc()
            while (doc < target) {
                doc = nextDoc()
            }
            return doc
        }

        override fun cost(): Long = impactsDelegate.cost()

        override fun freq(): Int = impactsDelegate.freq()

        override fun nextPosition(): Int = impactsDelegate.nextPosition()

        override fun startOffset(): Int = impactsDelegate.startOffset()

        override fun endOffset(): Int = impactsDelegate.endOffset()

        override fun payload(): ByteArray? = impactsDelegate.payload()

        override fun advanceShallow(target: Int): Int =
            if (target <= targetDocId) targetDocId else NO_MORE_DOCS

        override fun blockImpacts(): List<com.oddlyclever.kucene.store.index.Impact> =
            impactsDelegate.blockImpacts()
    }
}

/**
 * [FilterLeafReader] that restricts the term dictionary for [fieldFilter] to only those terms
 * present in [filterTerms] (typically a document's term vector or single-doc index), resolving
 * postings against the underlying [delegate] index reader, matching Apache Lucene's
 * `org.apache.lucene.search.uhighlight.TermVectorFilteredLeafReader`.
 */
public class TermVectorFilteredLeafReader(
    baseLeafReader: LeafReader,
    private val filterTerms: Terms,
    private val fieldFilter: String,
) : FilterLeafReader(baseLeafReader) {

    override fun terms(field: String): Terms? {
        if (field != fieldFilter) {
            return super.terms(field)
        }
        val baseTerms = delegate.terms(field) ?: return null
        return TermsFilteredTerms(baseTerms, filterTerms)
    }

    private class TermsFilteredTerms(
        baseTerms: Terms,
        private val filterTerms: Terms,
    ) : FilterTerms(baseTerms) {
        override fun iterator(): TermsEnum =
            TermVectorFilteredTermsEnum(delegate.iterator(), filterTerms.iterator())
    }

    private class TermVectorFilteredTermsEnum(
        private val baseTermsEnum: TermsEnum,
        filteredTermsEnum: TermsEnum,
    ) : FilterTermsEnum(filteredTermsEnum) {
        override fun postings(flags: Int): PostingsEnum {
            moveToCurrentTerm()
            return baseTermsEnum.postings(flags)
        }

        override fun impacts(flags: Int): ImpactsEnum {
            moveToCurrentTerm()
            return baseTermsEnum.impacts(flags)
        }

        private fun moveToCurrentTerm() {
            val currentTerm = delegate.term()
            if (!baseTermsEnum.seekExact(currentTerm)) {
                throw IllegalStateException(
                    "Term vector term '$currentTerm' does not appear in full index.",
                )
            }
        }
    }
}
