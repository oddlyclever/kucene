package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.StoredDocument

/**
 * Dictionary parsed from line-delimited text entries (`term`, `term<delim>weight`, or
 * `term<delim>weight<delim>payload`), matching Apache Lucene's `FileDictionary`.
 *
 * Weights default to `1L` when omitted and accept integer or floating-point decimal representations
 * truncated to [Long]. Whether payloads are emitted for every entry is determined by whether the
 * first line contains three delimited fields, matching Lucene's `hasPayloads` behavior; lines
 * containing more than three fields throw [IllegalArgumentException].
 */
public class FileDictionary private constructor(
    private val lines: List<String>,
    private val fieldDelimiter: String,
) : SuggestDictionary {

    /** Creates a dictionary by parsing lines from [content] separated by [fieldDelimiter]. */
    public constructor(
        content: String,
        fieldDelimiter: String = DEFAULT_FIELD_DELIMITER,
    ) : this(splitBufferedLines(content), fieldDelimiter)

    /** Creates a dictionary by parsing [lines] with fields separated by [fieldDelimiter]. */
    public constructor(
        lines: Iterable<String>,
        fieldDelimiter: String = DEFAULT_FIELD_DELIMITER,
    ) : this(lines.toList(), fieldDelimiter)

    /** Creates a dictionary by parsing [lines] with fields separated by [fieldDelimiter]. */
    public constructor(
        lines: Sequence<String>,
        fieldDelimiter: String = DEFAULT_FIELD_DELIMITER,
    ) : this(lines.toList(), fieldDelimiter)

    init {
        require(fieldDelimiter.isNotEmpty()) { "fieldDelimiter must not be empty" }
    }

    override fun iterator(): Iterator<SuggestEntry> = buildEntries().iterator()

    override fun getEntryIterator(): InputIterator = BufferedInputIterator(buildEntries())

    private fun buildEntries(): List<SuggestEntry> {
        if (lines.isEmpty()) return emptyList()
        val out = ArrayList<SuggestEntry>(lines.size)

        val firstFields = splitFieldsTrimmingTrailingEmpty(lines[0], fieldDelimiter)
        require(firstFields.size <= 3) { "More than 3 fields in one line" }
        val hasPayloads = firstFields.size == 3
        out.add(parseEntry(firstFields, hasPayloads))

        for (i in 1 until lines.size) {
            val fields = splitFieldsTrimmingTrailingEmpty(lines[i], fieldDelimiter)
            require(fields.size <= 3) { "More than 3 fields in one line" }
            out.add(parseEntry(fields, hasPayloads))
        }
        return out
    }

    public companion object {
        /** Default tab delimiter matching Apache Lucene's `FileDictionary.DEFAULT_FIELD_DELIMITER`. */
        public const val DEFAULT_FIELD_DELIMITER: String = "\t"

        private fun parseEntry(fields: List<String>, hasPayloads: Boolean): SuggestEntry {
            val term = fields[0]
            val weight = when (fields.size) {
                3, 2 -> parseWeight(fields[1])
                else -> 1L
            }
            val payload = when {
                !hasPayloads -> null
                fields.size == 3 -> fields[2].encodeToByteArray()
                else -> ByteArray(0)
            }
            return SuggestEntry(term = term, weight = weight, payload = payload)
        }

        private fun parseWeight(raw: String): Long =
            raw.toLongOrNull() ?: raw.toDouble().toLong()

        private fun splitFieldsTrimmingTrailingEmpty(line: String, delimiter: String): List<String> {
            val parts = line.split(delimiter).toMutableList()
            while (parts.size > 1 && parts.last().isEmpty()) {
                parts.removeAt(parts.lastIndex)
            }
            return parts
        }
    }
}

/**
 * Dictionary treating each line of plain text as a single unweighted (`1L`) suggestion term,
 * matching Apache Lucene's `PlainTextDictionary`.
 */
public class PlainTextDictionary private constructor(
    private val lines: List<String>,
) : SuggestDictionary {

    /** Creates a dictionary reading one term per line from [content]. */
    public constructor(content: String) : this(splitBufferedLines(content))

    /** Creates a dictionary reading one term per entry from [lines]. */
    public constructor(lines: Iterable<String>) : this(lines.toList())

    /** Creates a dictionary reading one term per entry from [lines]. */
    public constructor(lines: Sequence<String>) : this(lines.toList())

    override fun iterator(): Iterator<SuggestEntry> =
        lines.asSequence().map { SuggestEntry(term = it, weight = 1L) }.iterator()

    override fun getEntryIterator(): InputIterator = InputIterator.InputIteratorWrapper(lines.iterator())
}

/**
 * Dictionary extracting all distinct indexed terms (sorted lexicographically by UTF-16 code unit,
 * unweighted `1L`) from [field] across [reader], matching Apache Lucene's `LuceneDictionary`.
 */
public class LuceneDictionary(
    private val reader: IndexReader,
    private val field: String,
) : SuggestDictionary {

    override fun iterator(): Iterator<SuggestEntry> = buildEntries().iterator()

    override fun getEntryIterator(): InputIterator =
        InputIterator.InputIteratorWrapper(buildEntries().asSequence().map { it.term }.iterator())

    private fun buildEntries(): List<SuggestEntry> {
        val terms = HashSet<String>()
        for (ctx in reader.leaves()) {
            val fieldTerms = ctx.reader.terms(field) ?: continue
            val te = fieldTerms.iterator()
            while (true) {
                val term = te.next() ?: break
                terms.add(term)
            }
        }
        return terms.sorted().map { SuggestEntry(term = it, weight = 1L) }
    }
}

/**
 * Dictionary extracting [SuggestEntry] items from stored fields in [reader] using
 * [weightsValueSource] to compute document weights, matching Apache Lucene's
 * `DocumentValueSourceDictionary`.
 *
 * Non-finite or negative weights are coerced to at least `0L` to satisfy [SuggestEntry]'s
 * non-negative weight invariant.
 */
public class DocumentValueSourceDictionary(
    private val reader: IndexReader,
    private val field: String,
    private val weightsValueSource: DoubleValuesSource,
    private val payloadField: String? = null,
    private val contextsField: String? = null,
) : SuggestDictionary {

    override fun iterator(): Iterator<SuggestEntry> = buildEntries().iterator()

    override fun getEntryIterator(): InputIterator {
        val entries = buildEntries()
        val payloadsEnabled = payloadField != null
        val contextsEnabled = contextsField != null
        return object : BufferedInputIterator(entries) {
            override val hasPayloads: Boolean = payloadsEnabled
            override val hasContexts: Boolean = contextsEnabled
        }
    }

    private fun buildEntries(): List<SuggestEntry> {
        val scoreMap: Map<Int, Long>? = when (weightsValueSource) {
            is DoubleValuesSource.Field, is DoubleValuesSource.Constant -> null
            is DoubleValuesSource.FromQuery -> {
                val maxHits = reader.maxDoc.coerceAtLeast(1)
                IndexSearcher(reader).search(weightsValueSource.query, maxHits).scoreDocs
                    .associate { it.docId to it.score.toLong().coerceAtLeast(0L) }
            }
            else -> {
                val maxHits = reader.maxDoc.coerceAtLeast(1)
                IndexSearcher(reader)
                    .search(FunctionScoreQuery(MatchAllDocsQuery, weightsValueSource), maxHits)
                    .scoreDocs
                    .associate { it.docId to it.score.toLong().coerceAtLeast(0L) }
            }
        }

        return collectDocumentEntries(reader, field, payloadField, contextsField) { ctx, globalBase ->
            when (weightsValueSource) {
                is DoubleValuesSource.Constant -> {
                    val value = if (weightsValueSource.value.isNaN()) {
                        0L
                    } else {
                        weightsValueSource.value.toLong().coerceAtLeast(0L)
                    }
                    val fn: (Int, StoredDocument) -> Long = { _, _ -> value }
                    fn
                }
                is DoubleValuesSource.Field -> {
                    val dv = ctx.reader.numericDocValues(weightsValueSource.field)
                    val decoding = weightsValueSource.decoding
                    val fn: (Int, StoredDocument) -> Long = { localDoc, _ ->
                        if (dv != null && dv.advanceExact(localDoc)) {
                            val raw = dv.longValue()
                            val decoded = when (decoding) {
                                DoubleValuesSource.FieldDecoding.LongValue -> raw
                                DoubleValuesSource.FieldDecoding.DoubleBits -> {
                                    val d = Double.fromBits(raw)
                                    if (d.isNaN()) 0L else d.toLong()
                                }
                                DoubleValuesSource.FieldDecoding.FloatBits -> {
                                    val f = Float.fromBits(raw.toInt())
                                    if (f.isNaN()) 0L else f.toLong()
                                }
                            }
                            decoded.coerceAtLeast(0L)
                        } else {
                            0L
                        }
                    }
                    fn
                }
                else -> {
                    val resolvedMap = scoreMap ?: emptyMap()
                    val fn: (Int, StoredDocument) -> Long = { localDoc, _ ->
                        resolvedMap[globalBase + localDoc] ?: 0L
                    }
                    fn
                }
            }
        }
    }
}

private fun splitBufferedLines(content: String): List<String> {
    if (content.isEmpty()) return emptyList()
    val lines = ArrayList<String>()
    var start = 0
    var i = 0
    while (i < content.length) {
        val ch = content[i]
        if (ch == '\n' || ch == '\r') {
            lines.add(content.substring(start, i))
            if (ch == '\r' && i + 1 < content.length && content[i + 1] == '\n') {
                i++
            }
            start = i + 1
        }
        i++
    }
    if (start < content.length) {
        lines.add(content.substring(start))
    }
    return lines
}
