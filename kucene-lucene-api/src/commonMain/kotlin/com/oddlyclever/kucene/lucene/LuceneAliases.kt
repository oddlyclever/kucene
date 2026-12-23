package com.oddlyclever.kucene.lucene

import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * Lucene-named aliases for the places where Kucene's API is shaped differently from Apache Lucene's (ADR-0017), so
 * code ported from Lucene compiles with fewer edits. Each alias builds the Kucene type that does the same job; the
 * table in `docs/lucene-migration.md` lists every replaced Lucene API.
 *
 * Kucene itself uses strings for terms, a sealed `SortField`, and no `IOContext`; these aliases only translate.
 */
public class BytesRef(public val bytes: ByteArray, public val offset: Int = 0, public val length: Int = bytes.size - offset) : Comparable<BytesRef> {
    /** The UTF-8 bytes of [text], as Lucene's `new BytesRef(CharSequence)`. */
    public constructor(text: CharSequence) : this(text.toString().encodeToByteArray())

    /** An empty reference, as Lucene's `new BytesRef()`. */
    public constructor() : this(ByteArray(0))

    /** Decodes the bytes as UTF-8, as Lucene's `utf8ToString`. */
    public fun utf8ToString(): String = bytes.decodeToString(offset, offset + length)

    /** The referenced bytes, copied, as Lucene's `BytesRef.deepCopyOf(this).bytes`. */
    public fun toByteArray(): ByteArray = bytes.copyOfRange(offset, offset + length)

    /** Unsigned byte order, as Lucene's `BytesRef.compareTo`. */
    override fun compareTo(other: BytesRef): Int {
        val n = minOf(length, other.length)
        for (i in 0 until n) {
            val c = (bytes[offset + i].toInt() and 0xFF) - (other.bytes[other.offset + i].toInt() and 0xFF)
            if (c != 0) return c
        }
        return length - other.length
    }

    override fun equals(other: Any?): Boolean = other is BytesRef && toByteArray().contentEquals(other.toByteArray())

    override fun hashCode(): Int = toByteArray().contentHashCode()

    override fun toString(): String = toByteArray().joinToString(" ", "[", "]") { (it.toInt() and 0xFF).toString(16) }
}

/** A field and a term in it, as Lucene's `org.apache.lucene.index.Term`; Kucene queries take the two as strings. */
public class Term(private val field: String, private val bytes: BytesRef) : Comparable<Term> {
    /** A term of [text], as Lucene's `new Term(String, String)`. */
    public constructor(field: String, text: String) : this(field, BytesRef(text))

    /** A term with no text, as Lucene's `new Term(String)`. */
    public constructor(field: String) : this(field, BytesRef())

    /** The field name, as Lucene's `Term.field()`. */
    public fun field(): String = field

    /** The term text, as Lucene's `Term.text()`. */
    public fun text(): String = bytes.utf8ToString()

    /** The term bytes, as Lucene's `Term.bytes()`. */
    public fun bytes(): BytesRef = bytes

    /** The term for `Lucene10IndexWriter` deletes and updates. */
    public fun toWriterTerm(): com.oddlyclever.kucene.compat.lucene10.Term = com.oddlyclever.kucene.compat.lucene10.Term(field, bytes.toByteArray())

    override fun compareTo(other: Term): Int = if (field == other.field) bytes.compareTo(other.bytes) else field.compareTo(other.field)

    override fun equals(other: Any?): Boolean = other is Term && field == other.field && bytes == other.bytes

    override fun hashCode(): Int = field.hashCode() * 31 + bytes.hashCode()

    override fun toString(): String = "$field:${text()}"
}

/** Lucene's `new TermQuery(Term)`: Kucene's [com.oddlyclever.kucene.TermQuery] of the term's field and text. */
public fun TermQuery(term: Term): com.oddlyclever.kucene.TermQuery = com.oddlyclever.kucene.TermQuery(term.field(), term.text())

/** Lucene's `new PrefixQuery(Term)`. */
public fun PrefixQuery(term: Term): com.oddlyclever.kucene.PrefixQuery = com.oddlyclever.kucene.PrefixQuery(term.field(), term.text())

/** Lucene's `new WildcardQuery(Term)`. */
public fun WildcardQuery(term: Term): com.oddlyclever.kucene.WildcardQuery = com.oddlyclever.kucene.WildcardQuery(term.field(), term.text())

/**
 * Lucene's `SortField(String, SortField.Type, boolean)` and its constants, building Kucene's sealed
 * [com.oddlyclever.kucene.SortField] variants: `SortField("price", SortField.Type.LONG, true)` reads as in Lucene.
 */
public object SortField {
    /** Lucene's `SortField.Type`, for the types with a single-valued Kucene equivalent. */
    public enum class Type {
        /** Relevance score: [com.oddlyclever.kucene.SortField.Score]. */
        SCORE,

        /** Index order: [com.oddlyclever.kucene.SortField.Doc]. */
        DOC,

        /** Sorted doc values by term: [com.oddlyclever.kucene.SortField.StringField]. */
        STRING,

        /** Numeric doc values as `long`: [com.oddlyclever.kucene.SortField.Numeric]. */
        LONG,

        /** Numeric doc values as `int`, compared as [LONG] since an `int` value is stored the same way. */
        INT,

        /** Numeric doc values holding `double` bits: [com.oddlyclever.kucene.SortField.DoubleField]. */
        DOUBLE,
    }

    /** Lucene's `SortField.FIELD_SCORE`. */
    public val FIELD_SCORE: com.oddlyclever.kucene.SortField = com.oddlyclever.kucene.SortField.Score()

    /** Lucene's `SortField.FIELD_DOC`. */
    public val FIELD_DOC: com.oddlyclever.kucene.SortField = com.oddlyclever.kucene.SortField.Doc()

    /**
     * Lucene's `new SortField(field, type, reverse)`. [field] is ignored for [Type.SCORE] and [Type.DOC], as in Lucene.
     */
    public operator fun invoke(field: String?, type: Type, reverse: Boolean = false): com.oddlyclever.kucene.SortField = when (type) {
        Type.SCORE -> com.oddlyclever.kucene.SortField.Score(reverse)
        Type.DOC -> com.oddlyclever.kucene.SortField.Doc(reverse)
        Type.STRING -> com.oddlyclever.kucene.SortField.StringField(requireNotNull(field) { "field can only be null when type is SCORE or DOC" }, reverse)
        Type.LONG, Type.INT -> com.oddlyclever.kucene.SortField.Numeric(requireNotNull(field) { "field can only be null when type is SCORE or DOC" }, reverse)
        Type.DOUBLE -> com.oddlyclever.kucene.SortField.DoubleField(requireNotNull(field) { "field can only be null when type is SCORE or DOC" }, reverse)
    }
}

/** Lucene's `new Sort(SortField...)` and its constants. */
public object Sort {
    /** Lucene's `Sort.RELEVANCE`. */
    public val RELEVANCE: com.oddlyclever.kucene.Sort = com.oddlyclever.kucene.Sort.RELEVANCE

    /** Lucene's `Sort.INDEXORDER`. */
    public val INDEXORDER: com.oddlyclever.kucene.Sort = com.oddlyclever.kucene.Sort.INDEXORDER

    /** Lucene's `new Sort(SortField...)`. */
    public operator fun invoke(vararg fields: com.oddlyclever.kucene.SortField): com.oddlyclever.kucene.Sort = com.oddlyclever.kucene.Sort(fields.toList())
}

/**
 * Lucene's `IOContext`. Kucene's directories take no context: these constants exist so `openInput(name, context)`
 * and `createOutput(name, context)` calls compile, and the context is ignored.
 */
public class IOContext private constructor(private val name: String) {
    override fun toString(): String = "IOContext($name)"

    public companion object {
        /** Lucene's `IOContext.DEFAULT`. */
        public val DEFAULT: IOContext = IOContext("DEFAULT")

        /** Lucene's `IOContext.READONCE`. */
        public val READONCE: IOContext = IOContext("READONCE")
    }
}

/** Lucene's `Directory.openInput(String, IOContext)`; the context is ignored. */
public fun Directory.openInput(name: String, @Suppress("UNUSED_PARAMETER") context: IOContext): IndexInput = openInput(name)

/** Lucene's `Directory.createOutput(String, IOContext)`; the context is ignored. */
public fun Directory.createOutput(name: String, @Suppress("UNUSED_PARAMETER") context: IOContext): IndexOutput = createOutput(name)
