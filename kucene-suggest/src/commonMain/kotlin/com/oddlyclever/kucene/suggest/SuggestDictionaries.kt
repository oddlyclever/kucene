package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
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
public open class DocumentDictionary(
    protected val reader: IndexReader,
    private val field: String,
    private val weightField: String? = null,
    protected val payloadField: String? = null,
    protected val contextsField: String? = null,
) : SuggestDictionary {

    override fun getEntryIterator(): InputIterator =
        DocumentInputIterator(hasPayloads = payloadField != null, hasContexts = contextsField != null)

    override fun iterator(): Iterator<SuggestEntry> {
        val iter = getEntryIterator()
        return iterator {
            while (true) {
                val entry = iter.next() ?: break
                yield(entry)
            }
        }
    }

    /**
     * Streaming [InputIterator] reading term, weight, optional payload, and optional context fields
     * across live documents in [reader], matching Apache Lucene's
     * `DocumentDictionary.DocumentInputIterator`.
     */
    public open inner class DocumentInputIterator(
        override val hasPayloads: Boolean,
        override val hasContexts: Boolean,
    ) : InputIterator {
        private val leaves: List<LeafReaderContext> = reader.leaves()
        private var leafIdx: Int = 0
        private var currentLeafStored = if (leaves.isNotEmpty()) leaves[0].reader.storedFields() else null
        private var currentLeafLive = if (leaves.isNotEmpty()) leaves[0].reader.liveDocs else null
        private var currentLeafWeightDv: NumericDocValues? =
            if (leaves.isNotEmpty() && weightField != null) leaves[0].reader.numericDocValues(weightField) else null
        private var currentLocalDoc: Int = -1

        private val currentDocTerms = ArrayList<String>()
        private var nextTermIdx: Int = 0
        private var currentWeight: Long = 0L
        private var currentPayload: ByteArray? = null
        private var currentContexts: Set<String> = emptySet()

        override fun weight(): Long = currentWeight

        override fun payload(): ByteArray? = currentPayload?.copyOf()

        override fun contexts(): Set<String> = if (hasContexts) currentContexts else emptySet()

        /**
         * Returns the weight for [doc] at leaf-local [docId] from a stored [weightField] value,
         * falling back to numeric doc values or `0L`, matching Lucene's
         * `DocumentInputIterator.getWeight`.
         */
        protected open fun getWeight(doc: StoredDocument, docId: Int): Long {
            if (weightField != null) {
                for (entry in doc.fields) {
                    if (entry.name == weightField) {
                        return when (val v = entry.value) {
                            is StoredValue.IntVal -> v.value.toLong()
                            is StoredValue.LongVal -> v.value
                            is StoredValue.FloatVal -> v.value.toLong()
                            is StoredValue.DoubleVal -> v.value.toLong()
                            is StoredValue.Text, is StoredValue.Binary -> 0L
                        }
                    }
                }
            }
            val dv = currentLeafWeightDv
            return if (dv != null && dv.advanceExact(docId)) dv.longValue() else 0L
        }

        override fun next(): SuggestEntry? {
            while (true) {
                if (nextTermIdx < currentDocTerms.size) {
                    val term = currentDocTerms[nextTermIdx++]
                    return SuggestEntry(
                        term = term,
                        weight = currentWeight.coerceAtLeast(0L),
                        payload = currentPayload?.copyOf(),
                        contexts = if (hasContexts) currentContexts else emptySet(),
                    )
                }

                if (leafIdx >= leaves.size) {
                    return null
                }

                val leaf = leaves[leafIdx].reader
                currentLocalDoc++
                if (currentLocalDoc >= leaf.maxDoc) {
                    leafIdx++
                    if (leafIdx < leaves.size) {
                        val nextLeaf = leaves[leafIdx].reader
                        currentLeafStored = nextLeaf.storedFields()
                        currentLeafLive = nextLeaf.liveDocs
                        currentLeafWeightDv =
                            if (weightField != null) nextLeaf.numericDocValues(weightField) else null
                        currentLocalDoc = -1
                    }
                    continue
                }

                val live = currentLeafLive
                if (live != null && !live.get(currentLocalDoc)) {
                    continue
                }

                val doc = checkNotNull(currentLeafStored).document(currentLocalDoc)
                currentDocTerms.clear()
                nextTermIdx = 0

                var tempPayload: ByteArray? = null
                val tempContexts = if (hasContexts) LinkedHashSet<String>() else emptySet()

                for (entry in doc.fields) {
                    when (entry.name) {
                        field -> when (val v = entry.value) {
                            is StoredValue.Text -> currentDocTerms.add(v.value)
                            is StoredValue.Binary -> currentDocTerms.add(v.value.decodeToString())
                            else -> Unit
                        }
                        payloadField -> if (hasPayloads && tempPayload == null) {
                            tempPayload = when (val v = entry.value) {
                                is StoredValue.Binary -> v.value.copyOf()
                                is StoredValue.Text -> v.value.encodeToByteArray()
                                else -> null
                            }
                        }
                        contextsField -> if (hasContexts) {
                            when (val v = entry.value) {
                                is StoredValue.Text -> (tempContexts as MutableSet<String>).add(v.value)
                                is StoredValue.Binary -> (tempContexts as MutableSet<String>).add(v.value.decodeToString())
                                else -> Unit
                            }
                        }
                    }
                }

                if (currentDocTerms.isEmpty()) {
                    continue
                }

                currentPayload = if (hasPayloads) (tempPayload ?: ByteArray(0)) else null
                currentContexts = if (hasContexts) tempContexts.toSet() else emptySet()
                currentWeight = getWeight(doc, currentLocalDoc)
            }
        }

        override fun iterator(): Iterator<SuggestEntry> = iterator {
            while (true) {
                val entry = next() ?: break
                yield(entry)
            }
        }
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
