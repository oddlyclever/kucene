package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredValue

/**
 * Source of [SuggestEntry] items fed into a suggester's `build` method, matching Apache Lucene's
 * `org.apache.lucene.search.spell.Dictionary` abstraction.
 */
public interface SuggestDictionary : Iterable<SuggestEntry> {
    /**
     * Returns an [InputIterator] over the entries supplied by this dictionary.
     */
    public fun getEntryIterator(): InputIterator = BufferedInputIterator(this)
}

/**
 * Typealias exposing [SuggestDictionary] under Apache Lucene's `Dictionary` name.
 */
public typealias Dictionary = SuggestDictionary

/**
 * Dictionary extracting [SuggestEntry] items from stored fields (and optional numeric doc-values
 * weights, binary/text payloads, and multi-valued context fields) across all live documents in an
 * [IndexReader], matching Apache Lucene's `DocumentDictionary`.
 */
public class DocumentDictionary(
    private val reader: IndexReader,
    private val field: String,
    private val weightField: String? = null,
    private val payloadField: String? = null,
    private val contextsField: String? = null,
) : SuggestDictionary {

    override fun iterator(): Iterator<SuggestEntry> = buildEntries().iterator()

    private fun buildEntries(): List<SuggestEntry> =
        collectDocumentEntries(reader, field, payloadField, contextsField) { ctx, _ ->
            val weightDv = if (weightField != null) ctx.reader.numericDocValues(weightField) else null
            val fn: (Int, StoredDocument) -> Long = { localDoc, doc ->
                var storedWeight: Long? = null
                if (weightField != null) {
                    for (entry in doc.fields) {
                        if (entry.name == weightField) {
                            storedWeight = when (val v = entry.value) {
                                is StoredValue.IntVal -> v.value.toLong()
                                is StoredValue.LongVal -> v.value
                                is StoredValue.FloatVal -> v.value.toLong()
                                is StoredValue.DoubleVal -> v.value.toLong()
                                is StoredValue.Text, is StoredValue.Binary -> 0L
                            }
                            break
                        }
                    }
                }
                when {
                    storedWeight != null -> storedWeight
                    weightDv != null && weightDv.advanceExact(localDoc) -> weightDv.longValue()
                    else -> 0L
                }
            }
            fn
        }
}

internal fun collectDocumentEntries(
    reader: IndexReader,
    field: String,
    payloadField: String?,
    contextsField: String?,
    leafWeightResolver: (ctx: LeafReaderContext, globalBase: Int) -> (localDoc: Int, doc: StoredDocument) -> Long,
): List<SuggestEntry> {
    val out = ArrayList<SuggestEntry>()
    for (ctx in reader.leaves()) {
        val leaf = ctx.reader
        val live = leaf.liveDocs
        val stored = leaf.storedFields()
        val resolveWeight = leafWeightResolver(ctx, ctx.docBase)

        for (localDoc in 0 until leaf.maxDoc) {
            if (live != null && !live.get(localDoc)) continue

            val doc = stored.document(localDoc)
            val termValues = ArrayList<String>()
            var payloadSeen: ByteArray? = null
            val contextValues = if (contextsField != null) LinkedHashSet<String>() else emptySet()

            for (entry in doc.fields) {
                when (entry.name) {
                    field -> {
                        when (val v = entry.value) {
                            is StoredValue.Text -> termValues.add(v.value)
                            is StoredValue.Binary -> termValues.add(v.value.decodeToString())
                            else -> Unit
                        }
                    }
                    payloadField -> {
                        if (payloadSeen == null) {
                            payloadSeen = when (val v = entry.value) {
                                is StoredValue.Binary -> v.value.copyOf()
                                is StoredValue.Text -> v.value.encodeToByteArray()
                                else -> null
                            }
                        }
                    }
                    contextsField -> {
                        when (val v = entry.value) {
                            is StoredValue.Text -> (contextValues as MutableSet<String>).add(v.value)
                            is StoredValue.Binary -> (contextValues as MutableSet<String>).add(v.value.decodeToString())
                            else -> Unit
                        }
                    }
                }
            }

            if (termValues.isEmpty()) continue

            val resolvedWeight = resolveWeight(localDoc, doc)
            val resolvedPayload = if (payloadField != null) (payloadSeen ?: ByteArray(0)) else null

            for (surface in termValues) {
                out.add(
                    SuggestEntry(
                        term = surface,
                        weight = resolvedWeight,
                        payload = resolvedPayload?.copyOf(),
                        contexts = contextValues.toSet(),
                    ),
                )
            }
        }
    }
    return out
}

/**
 * Dictionary extracting indexed terms from [field] across [reader] whose document frequency meets
 * at least `threshold * totalNumDocs`, matching Apache Lucene's `HighFrequencyDictionary`.
 */
public class HighFrequencyDictionary(
    private val reader: IndexReader,
    private val field: String,
    private val threshold: Float,
) : SuggestDictionary {

    init {
        require(!threshold.isNaN() && threshold in 0.0f..1.0f) {
            "threshold must be in [0.0, 1.0] (got $threshold)"
        }
    }

    override fun iterator(): Iterator<SuggestEntry> = buildEntries().iterator()

    private fun buildEntries(): List<SuggestEntry> {
        val leaves = reader.leaves()
        val totalNumDocs = leaves.sumOf { it.reader.numDocs }
        val minNumDocs = (threshold * totalNumDocs.toFloat()).toInt()

        val docFreqs = HashMap<String, Long>()
        for (ctx in leaves) {
            val terms = ctx.reader.terms(field) ?: continue
            val te = terms.iterator()
            while (true) {
                val term = te.next() ?: break
                docFreqs[term] = (docFreqs[term] ?: 0L) + te.docFreq().toLong()
            }
        }

        return docFreqs.entries
            .asSequence()
            .filter { it.value >= minNumDocs }
            .sortedBy { it.key }
            .map { SuggestEntry(term = it.key, weight = it.value) }
            .toList()
    }
}
