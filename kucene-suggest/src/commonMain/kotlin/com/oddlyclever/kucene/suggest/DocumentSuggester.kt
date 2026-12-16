package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.CollectionTerminatedException
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.PositionIncrementAttribute
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryTerm
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.ScoreMode
import com.oddlyclever.kucene.SimpleCollector
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.TokenStream
import com.oddlyclever.kucene.Weight
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.Automaton
import com.oddlyclever.kucene.store.automaton.FiniteStringsIterator
import com.oddlyclever.kucene.store.automaton.LevenshteinAutomata
import com.oddlyclever.kucene.store.automaton.Operations
import com.oddlyclever.kucene.store.automaton.RegExp
import com.oddlyclever.kucene.store.automaton.UTF32ToUTF8
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms

/**
 * Wraps an [Analyzer] to convert analyzed token graphs into completion strings with optional token
 * separators ([SEP_LABEL]) and missing-position holes, matching Apache Lucene's
 * `CompletionAnalyzer`.
 *
 * @property delegate Underlying [Analyzer] producing token streams for indexed fields and queries.
 * @property preserveSep When `true`, inserts [SEP_LABEL] (`U+001F`) between adjacent tokens.
 * @property preservePositionIncrements When `true`, preserves position gaps (`posInc > 1`) as
 *   repeated separators (hole edges) matching Lucene's `ConcatenateGraphFilter`.
 * @property maxGraphExpansions Maximum number of paths expanded when an analyzer emits multiple
 *   tokens at the same position before throwing [IllegalStateException].
 */
public class CompletionAnalyzer(
    public val delegate: Analyzer = StandardAnalyzer,
    public val preserveSep: Boolean = DEFAULT_PRESERVE_SEP,
    public val preservePositionIncrements: Boolean = DEFAULT_PRESERVE_POSITION_INCREMENTS,
    public val maxGraphExpansions: Int = DEFAULT_MAX_GRAPH_EXPANSIONS,
) : Analyzer {
    init {
        require(maxGraphExpansions > 0) {
            "maxGraphExpansions must be > 0 (got $maxGraphExpansions)"
        }
    }

    override fun tokenize(fieldName: String, text: String): List<Token> =
        delegate.tokenize(fieldName, text)

    internal fun toCompletionStrings(fieldName: String, text: String): List<String> =
        expandTokenGraphToStrings(
            tokens = delegate.tokenize(fieldName, text),
            textLength = text.length,
            preserveSep = preserveSep,
            preservePositionIncrements = preservePositionIncrements,
            maxGraphExpansions = maxGraphExpansions,
        )

    private data class GraphEdge(val dest: Int, val label: String)

    public companion object {
        /** Separator inserted between tokens in completion strings (`U+001F`). */
        public const val SEP_LABEL: Char = '\u001F'

        /** Reserved hole marker matching Lucene's `TokenStreamToAutomaton.HOLE` (`U+001E`). */
        public const val HOLE_CHARACTER: Char = '\u001E'

        /** Default [preserveSep] setting (`true`). */
        public const val DEFAULT_PRESERVE_SEP: Boolean = true

        /** Default [preservePositionIncrements] setting (`true`). */
        public const val DEFAULT_PRESERVE_POSITION_INCREMENTS: Boolean = true

        /** Default maximum number of finite graph expansions (`10_000`). */
        public const val DEFAULT_MAX_GRAPH_EXPANSIONS: Int = 10_000

        internal fun expandTokenGraphToStrings(
            tokens: List<Token>,
            textLength: Int?,
            preserveSep: Boolean,
            preservePositionIncrements: Boolean,
            maxGraphExpansions: Int,
        ): List<String> {
            if (tokens.isEmpty()) return emptyList()

            // Group edges by normalized graph position mirroring ConcatenateGraphFilter.
            val edgesByStart = HashMap<Int, MutableList<GraphEdge>>()
            val hasIncoming = HashSet<Int>()
            val hasOutgoing = HashSet<Int>()
            var prevOrigPos = -1
            var effPos = -1
            var maxNode = 0

            for (token in tokens) {
                var posInc = token.position - prevOrigPos
                if (!preservePositionIncrements && posInc > 1) {
                    posInc = 1
                }
                if (posInc > 0) {
                    effPos += posInc
                }
                prevOrigPos = token.position

                val startPos = maxOf(0, effPos)
                val endPos = startPos + maxOf(1, token.positionLength)
                if (endPos > maxNode) maxNode = endPos

                val label = if (preserveSep) escapeSep(token.term) else token.term
                edgesByStart.getOrPut(startPos) { ArrayList(1) }.add(GraphEdge(endPos, label))
                hasOutgoing.add(startPos)
                hasIncoming.add(endPos)
            }

            val lastStartPos = maxOf(0, effPos)
            if (preservePositionIncrements) {
                val holeAdded = HashSet<Pair<Int, Int>>()
                for (p in 1..lastStartPos) {
                    if (hasOutgoing.contains(p) && !hasIncoming.contains(p)) {
                        var cur = p
                        while (cur > 0) {
                            val prev = cur - 1
                            if (holeAdded.add(prev to cur)) {
                                edgesByStart.getOrPut(prev) { ArrayList(1) }.add(GraphEdge(cur, ""))
                                hasOutgoing.add(prev)
                                hasIncoming.add(cur)
                            }
                            if (hasIncoming.contains(prev)) break
                            cur = prev
                        }
                    }
                }
            }

            val acceptNodes = HashSet<Int>()
            for (node in (lastStartPos + 1)..maxNode) {
                if (hasIncoming.contains(node)) {
                    acceptNodes.add(node)
                }
            }
            if (acceptNodes.isEmpty()) {
                acceptNodes.add(maxNode)
            }

            val results = LinkedHashSet<String>()
            val path = ArrayList<String>()
            val sepStr = if (preserveSep) SEP_LABEL.toString() else ""
            var expandedPaths = 0

            fun dfs(node: Int) {
                if (acceptNodes.contains(node)) {
                    expandedPaths++
                    if (expandedPaths > maxGraphExpansions) {
                        throw IllegalStateException(
                            "Token graph exceeded maxGraphExpansions ($maxGraphExpansions)",
                        )
                    }
                    results.add(path.joinToString(sepStr))
                }
                val edges = edgesByStart[node] ?: return
                for (edge in edges) {
                    path.add(edge.label)
                    dfs(edge.dest)
                    path.removeAt(path.lastIndex)
                }
            }

            dfs(0)
            return results.toList()
        }

        private fun escapeSep(term: String): String {
            if (SEP_LABEL !in term) return term
            return buildString(term.length + 2) {
                for (ch in term) {
                    if (ch == SEP_LABEL) {
                        append(SEP_LABEL).append(SEP_LABEL)
                    } else {
                        append(ch)
                    }
                }
            }
        }
    }
}

/**
 * Field that indexes a surface completion string [value] under [name] with ranking [weight] for
 * lookup via [SuggestIndexSearcher], matching Apache Lucene's `SuggestField`.
 */
public open class SuggestField(
    public val name: String,
    public val value: String,
    public val weight: Int,
) {
    init {
        require(name.isNotEmpty()) { "Field name cannot be empty" }
        require(value.isNotEmpty()) { "Field value cannot be empty" }
        require(weight >= 0) { "Weight must be non-negative (got $weight)" }
        require(CompletionAnalyzer.SEP_LABEL !in value && CompletionAnalyzer.HOLE_CHARACTER !in value) {
            "SuggestField value contains reserved separator character"
        }
    }

    /**
     * Produces the indexing [CompletionTokenStream] for this field using [analyzer] (and optional
     * [reuse] stream), with the Lucene-format completion payload attached, matching Apache
     * Lucene's `SuggestField.tokenStream`.
     */
    public open fun tokenStream(analyzer: Analyzer, reuse: TokenStream? = null): TokenStream {
        val baseStream: TokenStream = if (reuse != null) {
            reuse
        } else if (analyzer is CompletionAnalyzer) {
            CompletionTokenStream(
                input = TokenStream.fromTokens(analyzer.delegate.tokenize(name, value)),
                preserveSep = analyzer.preserveSep,
                preservePositionIncrements = analyzer.preservePositionIncrements,
                maxGraphExpansions = analyzer.maxGraphExpansions,
            )
        } else {
            TokenStream.fromTokens(analyzer.tokenize(name, value))
        }
        val completionStream = wrapTokenStream(baseStream)
        completionStream.setPayload(buildSuggestPayload())
        return completionStream
    }

    /**
     * Wraps [stream] in a [CompletionTokenStream] ready for completion payload indexing, matching
     * Apache Lucene's `SuggestField.wrapTokenStream`.
     */
    protected open fun wrapTokenStream(stream: TokenStream): CompletionTokenStream =
        stream as? CompletionTokenStream ?: CompletionTokenStream(stream)

    /** Returns the completion field type discriminator byte (`0` for [SuggestField]). */
    protected open fun type(): Byte = TYPE

    private fun buildSuggestPayload(): ByteArray {
        val surfaceBytes = value.encodeToByteArray()
        val out = ByteBuffersDataOutput()
        out.writeVInt(surfaceBytes.size)
        out.writeBytes(surfaceBytes, 0, surfaceBytes.size)
        out.writeVInt(weight + 1)
        out.writeByte(type())
        return out.toArrayCopy()
    }

    public companion object {
        /** Completion field type discriminator for plain suggestions (`0`). */
        public const val TYPE: Byte = 0
    }
}

/**
 * Context-enabled [SuggestField] attaching searchable/boostable [contexts] to a completion entry,
 * matching Apache Lucene's `ContextSuggestField`.
 */
public class ContextSuggestField(
    name: String,
    value: String,
    weight: Int,
    public val contexts: List<String> = emptyList(),
) : SuggestField(name, value, weight) {
    /** Creates a [ContextSuggestField] with vararg [contexts]. */
    public constructor(
        name: String,
        value: String,
        weight: Int,
        vararg contexts: String,
    ) : this(name, value, weight, contexts.toList())

    init {
        for (ctx in contexts) {
            require(ctx.isNotEmpty()) { "Context value cannot be empty" }
            require(CONTEXT_SEPARATOR !in ctx) {
                "Context value '$ctx' contains reserved separator character"
            }
        }
    }

    override fun type(): Byte = TYPE

    override fun wrapTokenStream(stream: TokenStream): CompletionTokenStream {
        val prefixStream = if (stream is CompletionTokenStream) {
            CompletionTokenStream(
                input = PrefixContextTokenStream(stream.input, CONTEXT_SEPARATOR, contexts),
                preserveSep = stream.preserveSep,
                preservePositionIncrements = stream.preservePositionIncrements,
                maxGraphExpansions = stream.maxGraphExpansions,
            )
        } else {
            CompletionTokenStream(PrefixContextTokenStream(stream, CONTEXT_SEPARATOR, contexts))
        }
        return prefixStream
    }

    private class PrefixContextTokenStream(
        private val input: TokenStream,
        private val separator: Char,
        private val prefixes: List<String>,
    ) : TokenStream() {
        private val termAtt = addAttribute<CharTermAttribute>()
        private val posIncAtt = addAttribute<PositionIncrementAttribute>()
        private var idx: Int = -1
        private var emittedEmptySeparator: Boolean = false

        override fun incrementToken(): Boolean {
            if (idx == -1) {
                idx = 0
                clearAttributes()
                posIncAtt.setPositionIncrement(1)
                if (idx < prefixes.size) {
                    termAtt.setEmpty().append(prefixes[idx++]).append(separator)
                } else {
                    emittedEmptySeparator = true
                    termAtt.setEmpty().append(separator)
                }
                return true
            }
            if (idx < prefixes.size) {
                clearAttributes()
                posIncAtt.setPositionIncrement(0)
                termAtt.setEmpty().append(prefixes[idx++]).append(separator)
                return true
            }
            return input.incrementToken().also { hasMore ->
                if (hasMore) {
                    val upTerm = input.getAttribute<CharTermAttribute>()
                    val upPos = input.getAttribute<PositionIncrementAttribute>()
                    clearAttributes()
                    termAtt.setEmpty().append(upTerm?.toString() ?: "")
                    posIncAtt.setPositionIncrement(upPos?.getPositionIncrement() ?: 1)
                }
            }
        }

        override fun reset() {
            super.reset()
            input.reset()
            idx = -1
            emittedEmptySeparator = false
        }

        override fun end() {
            super.end()
            input.end()
        }

        override fun close() {
            super.close()
            input.close()
        }
    }

    public companion object {
        /** Separator between context labels and completion tokens (`U+001D`). */
        public const val CONTEXT_SEPARATOR: Char = '\u001D'

        /** Completion field type discriminator for context-enabled suggestions (`1`). */
        public const val TYPE: Byte = 1
    }
}

/**
 * Search results returned by [SuggestIndexSearcher.suggest], mirroring Apache Lucene's
 * `TopSuggestDocs`.
 */
public class TopSuggestDocs(
    public val totalHits: Long,
    public val scoreLookupDocs: List<SuggestScoreDoc>,
) {
    /**
     * Single matched completion hit with document id, matched surface [key], optional [context],
     * and completion [score], matching Apache Lucene's `TopSuggestDocs.SuggestScoreDoc`.
     */
    public class SuggestScoreDoc(
        public val doc: Int,
        public val key: String,
        public val context: String?,
        public val score: Float,
    ) : Comparable<SuggestScoreDoc> {
        /** Compares [key] lexicographically, matching Lucene's `SuggestScoreDoc.compareTo`. */
        override fun compareTo(other: SuggestScoreDoc): Int = key.compareTo(other.key)

        override fun equals(other: Any?): Boolean =
            other is SuggestScoreDoc && key == other.key

        override fun hashCode(): Int = key.hashCode()

        override fun toString(): String = "key=$key doc=$doc score=$score context=$context"
    }

    public companion object {
        /** Singleton for empty [TopSuggestDocs]. */
        public val EMPTY: TopSuggestDocs = TopSuggestDocs(0L, emptyList())

        /**
         * Merges up to [topN] sorted hits across multiple [shardHits], ordering by descending
         * [SuggestScoreDoc.score], ascending [SuggestScoreDoc.key], and ascending
         * [SuggestScoreDoc.doc], matching Lucene's `TopSuggestDocs.merge`.
         */
        public fun merge(topN: Int, shardHits: List<TopSuggestDocs>): TopSuggestDocs {
            if (topN <= 0) return EMPTY
            val collected = ArrayList<SuggestScoreDoc>()
            for (shard in shardHits) {
                for (doc in shard.scoreLookupDocs) {
                    collected.add(doc)
                }
            }
            if (collected.isEmpty()) return EMPTY
            collected.sortWith(SUGGEST_COMPARATOR)
            val top = if (collected.size > topN) collected.subList(0, topN).toList() else collected
            return TopSuggestDocs(top.size.toLong(), top)
        }

        internal val SUGGEST_COMPARATOR: Comparator<SuggestScoreDoc> = Comparator { a, b ->
            val scoreCmp = b.score.compareTo(a.score)
            if (scoreCmp != 0) return@Comparator scoreCmp
            val keyCmp = a.key.compareTo(b.key)
            if (keyCmp != 0) return@Comparator keyCmp
            val docCmp = a.doc.compareTo(b.doc)
            if (docCmp != 0) return@Comparator docCmp
            val ac = a.context
            val bc = b.context
            when {
                ac == null && bc == null -> 0
                ac == null -> -1
                bc == null -> 1
                else -> ac.compareTo(bc)
            }
        }
    }
}

/**
 * Produces per-leaf [Bits] masks for filtering completion suggestions, matching Apache Lucene's
 * `org.apache.lucene.search.suggest.BitsProducer`.
 */
public abstract class BitsProducer {
    /** Returns [Bits] of length `context.reader.maxDoc` filtering matching documents in [context]. */
    public abstract fun getBits(context: LeafReaderContext): Bits
}

/**
 * [SimpleCollector] collecting up to [num] highest-scored completion hits via
 * [collect(docID, key, context, score)], with optional surface-form deduplication across segments,
 * matching Apache Lucene's `org.apache.lucene.search.suggest.document.TopSuggestDocsCollector`.
 */
public open class TopSuggestDocsCollector(
    private val num: Int,
    private val skipDuplicates: Boolean = false,
) : SimpleCollector() {
    init {
        require(num > 0) { "'num' must be > 0" }
    }

    private val queue: ArrayList<TopSuggestDocs.SuggestScoreDoc> = ArrayList(num)
    private val pendingResults: ArrayList<TopSuggestDocs.SuggestScoreDoc>? =
        if (skipDuplicates) ArrayList(num) else null
    private val seenSurfaceForms: HashSet<String>? =
        if (skipDuplicates) HashSet(num * 2) else null

    /** Global docBase offset of the current leaf segment. */
    protected var docBase: Int = 0

    /** Returns `true` when duplicate surface forms are filtered out in [get]. */
    protected open fun doSkipDuplicates(): Boolean = skipDuplicates

    /** Returns the maximum number of top completions retained by this collector. */
    public fun getCountToCollect(): Int = num

    override fun doSetNextReader(context: LeafReaderContext) {
        docBase = context.docBase
    }

    override fun finish() {
        if (seenSurfaceForms != null && pendingResults != null) {
            pendingResults.addAll(queue)
            queue.clear()
            seenSurfaceForms.clear()
        }
    }

    /**
     * Records a completion match with surface [key], optional [context], and pre-computed [score],
     * throwing [CollectionTerminatedException] once [num] strictly better hits have been collected.
     */
    public open fun collect(docID: Int, key: CharSequence, context: CharSequence?, score: Float) {
        val current = TopSuggestDocs.SuggestScoreDoc(
            doc = docBase + docID,
            key = key.toString(),
            context = context?.toString(),
            score = score,
        )
        if (queue.size < num) {
            queue.add(current)
            return
        }
        var worstIdx = 0
        for (i in 1 until queue.size) {
            if (TopSuggestDocs.SUGGEST_COMPARATOR.compare(queue[i], queue[worstIdx]) > 0) {
                worstIdx = i
            }
        }
        if (TopSuggestDocs.SUGGEST_COMPARATOR.compare(current, queue[worstIdx]) >= 0) {
            throw CollectionTerminatedException()
        }
        queue[worstIdx] = current
    }

    /** Returns up to [num] highest-ranked completion hits collected so far. */
    public fun get(): TopSuggestDocs {
        val hits: List<TopSuggestDocs.SuggestScoreDoc> = if (seenSurfaceForms != null && pendingResults != null) {
            if (queue.isNotEmpty()) {
                pendingResults.addAll(queue)
                queue.clear()
            }
            seenSurfaceForms.clear()
            pendingResults.sortWith(TopSuggestDocs.SUGGEST_COMPARATOR)
            val deduped = ArrayList<TopSuggestDocs.SuggestScoreDoc>(minOf(num, pendingResults.size))
            for (hit in pendingResults) {
                if (seenSurfaceForms.add(hit.key)) {
                    deduped.add(hit)
                    if (deduped.size == num) break
                }
            }
            deduped
        } else {
            queue.sortedWith(TopSuggestDocs.SUGGEST_COMPARATOR)
        }
        return if (hits.isEmpty()) {
            TopSuggestDocs.EMPTY
        } else {
            TopSuggestDocs(hits.size.toLong(), hits)
        }
    }

    /** Ignored; completion collectors use [collect(docID, key, context, score)]. */
    override fun collect(doc: Int) {}

    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE
}

/**
 * Base completion query evaluated by [SuggestIndexSearcher] or via [Query.createWeight] over
 * [CompletionTerms] segments, matching Apache Lucene's
 * `org.apache.lucene.search.suggest.document.CompletionQuery`.
 */
public sealed class CompletionQuery(
    public val field: String,
    public val text: String,
    public val filter: ((Int) -> Boolean)? = null,
) : Query {
    /** Returns the query `(field, text)` term, matching Lucene's `CompletionQuery.getTerm`. */
    public fun getTerm(): QueryTerm = QueryTerm(field, text)

    /**
     * Inspects segment [CompletionTerms] metadata on [field] and rewrites non-context queries into
     * [ContextQuery] when targeting [ContextSuggestField] segments, matching Lucene's
     * `CompletionQuery.rewrite`.
     *
     * @throws IllegalStateException if [field] mixes [SuggestField] and [ContextSuggestField] types
     *   across segments, or if a [ContextQuery] is run against a non-context [SuggestField].
     */
    override fun rewrite(searcher: IndexSearcher): Query {
        var type: Byte = 0
        var first = true
        for (context in searcher.getLeafContexts()) {
            val terms = context.reader.terms(field) ?: continue
            if (terms is CompletionTerms) {
                val t = terms.getType()
                if (first) {
                    type = t
                    first = false
                } else if (type != t) {
                    throw IllegalStateException("$field has values of multiple types")
                }
            }
        }
        if (!first) {
            if (this is ContextQuery) {
                if (type == SuggestField.TYPE) {
                    throw IllegalStateException(
                        "${this::class.simpleName} can not be executed against a non context-enabled SuggestField: $field",
                    )
                }
            } else if (type == ContextSuggestField.TYPE) {
                return ContextQuery(this)
            }
        }
        return this
    }

    override fun visit(visitor: QueryVisitor) {
        visitor.visitLeaf(this)
    }
}

/**
 * Analyzed prefix completion query matching indexed completions on [field] whose analyzed prefix
 * matches analyzed [text], mirroring Lucene's `PrefixCompletionQuery`.
 */
public open class PrefixCompletionQuery(
    analyzer: Analyzer,
    field: String,
    text: String,
    filter: ((Int) -> Boolean)? = null,
) : CompletionQuery(field, text, filter) {
    /** [CompletionAnalyzer] used to analyze the query prefix. */
    public val analyzer: CompletionAnalyzer =
        analyzer as? CompletionAnalyzer ?: CompletionAnalyzer(analyzer)

    init {
        require(field.isNotEmpty()) { "Field name cannot be empty" }
    }

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val stream = CompletionTokenStream(
            input = TokenStream.fromTokens(analyzer.delegate.tokenize(field, text)),
            preserveSep = analyzer.preserveSep,
            preservePositionIncrements = analyzer.preservePositionIncrements,
            maxGraphExpansions = analyzer.maxGraphExpansions,
        )
        return stream.use { CompletionWeight(this, it.toAutomaton()) }
    }

    override fun visit(visitor: QueryVisitor) {
        visitor.visitLeaf(this)
    }
}

/**
 * Analyzed typo-tolerant prefix completion query matching completions within [maxEdits] edits of
 * analyzed [text] on [field], mirroring Lucene's `FuzzyCompletionQuery`.
 */
public class FuzzyCompletionQuery(
    analyzer: Analyzer,
    field: String,
    text: String,
    filter: ((Int) -> Boolean)? = null,
    public val maxEdits: Int = DEFAULT_MAX_EDITS,
    public val transpositions: Boolean = DEFAULT_TRANSPOSITIONS,
    public val nonFuzzyPrefix: Int = DEFAULT_NON_FUZZY_PREFIX,
    public val minFuzzyLength: Int = DEFAULT_MIN_FUZZY_LENGTH,
    public val unicodeAware: Boolean = DEFAULT_UNICODE_AWARE,
    public val determinizeWorkLimit: Int = Operations.DEFAULT_DETERMINIZE_WORK_LIMIT,
) : PrefixCompletionQuery(analyzer, field, text, filter) {
    init {
        require(maxEdits in 0..MAX_SUPPORTED_EDITS) {
            "maxEdits must be between 0 and $MAX_SUPPORTED_EDITS (got $maxEdits)"
        }
        require(nonFuzzyPrefix >= 0) {
            "nonFuzzyPrefix must be >= 0 (got $nonFuzzyPrefix)"
        }
        require(minFuzzyLength >= 0) {
            "minFuzzyLength must be >= 0 (got $minFuzzyLength)"
        }
        require(determinizeWorkLimit > 0) {
            "determinizeWorkLimit must be > 0 (got $determinizeWorkLimit)"
        }
    }

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val stream = CompletionTokenStream(
            input = TokenStream.fromTokens(analyzer.delegate.tokenize(field, text)),
            preserveSep = analyzer.preserveSep,
            preservePositionIncrements = analyzer.preservePositionIncrements,
            maxGraphExpansions = analyzer.maxGraphExpansions,
        )
        val originalAutomaton = stream.use { it.toAutomaton(unicodeAware) }
        val refs = ArrayList<IntArray>()
        var automaton = toLevenshteinAutomata(originalAutomaton, refs)
        if (unicodeAware) {
            automaton = Operations.determinize(UTF32ToUTF8().convert(automaton), determinizeWorkLimit)
        }
        return FuzzyCompletionWeight(this, automaton, refs)
    }

    private fun toLevenshteinAutomata(automaton: Automaton, refs: MutableList<IntArray>): Automaton {
        val subs = ArrayList<Automaton>()
        val finiteStrings = FiniteStringsIterator(automaton)
        while (true) {
            val string = finiteStrings.next() ?: break
            refs.add(string.copyOf())
            if (string.size <= nonFuzzyPrefix || string.size < minFuzzyLength || maxEdits == 0) {
                subs.add(Automata.makeString(string, 0, string.size))
            } else {
                val suffixInts = string.copyOfRange(nonFuzzyPrefix, string.size)
                val prefix = buildString(nonFuzzyPrefix) {
                    for (i in 0 until nonFuzzyPrefix) {
                        val cp = string[i]
                        if (unicodeAware && cp > 0xFFFF) {
                            val rem = cp - 0x10000
                            append((0xD800 + (rem ushr 10)).toChar())
                            append((0xDC00 + (rem and 0x3FF)).toChar())
                        } else {
                            append(cp.toChar())
                        }
                    }
                }
                val lev = LevenshteinAutomata(
                    word = suffixInts,
                    alphaMax = if (unicodeAware) 0x10FFFF else 255,
                    withTranspositions = transpositions,
                )
                subs.add(
                    lev.toAutomaton(maxEdits, prefix)
                        ?: Automata.makeString(string, 0, string.size),
                )
            }
        }
        return when (subs.size) {
            0 -> Automata.makeEmpty()
            1 -> subs[0]
            else -> Operations.determinize(Operations.union(subs), determinizeWorkLimit)
        }
    }

    private class FuzzyCompletionWeight(
        query: CompletionQuery,
        automaton: Automaton,
        private val refs: List<IntArray>,
    ) : CompletionWeight(query, automaton) {
        private var currentBoost: Float = 0f

        override fun setNextMatch(pathPrefix: com.oddlyclever.kucene.compat.lucene.fst.IntsRef) {
            var maxCount = 0
            for (ref in refs) {
                val minLen = minOf(ref.size, pathPrefix.length)
                var count = 0
                for (i in 0 until minLen) {
                    if (ref[i] == pathPrefix.ints[pathPrefix.offset + i]) {
                        count++
                    } else {
                        break
                    }
                }
                if (count > maxCount) maxCount = count
            }
            currentBoost = maxCount.toFloat()
        }

        override fun boost(): Float = currentBoost
    }

    public companion object {
        /** Default maximum edits (`1`). */
        public const val DEFAULT_MAX_EDITS: Int = 1

        /** Maximum edits supported (`2`). */
        public const val MAX_SUPPORTED_EDITS: Int = 2

        /** Whether transpositions count as a single edit by default (`true`). */
        public const val DEFAULT_TRANSPOSITIONS: Boolean = true

        /** Default non-fuzzy leading prefix length (`1`). */
        public const val DEFAULT_NON_FUZZY_PREFIX: Int = 1

        /** Default minimum analyzed prefix length before fuzzy edits apply (`3`). */
        public const val DEFAULT_MIN_FUZZY_LENGTH: Int = 3

        /** Default Unicode code-point mode (`false`, operating on UTF-8 bytes). */
        public const val DEFAULT_UNICODE_AWARE: Boolean = false
    }
}

/**
 * Regular-expression completion query matching completions on [field] anchored at the start of the
 * analyzed completion sequence, mirroring Lucene's `RegexCompletionQuery`.
 */
public class RegexCompletionQuery(
    field: String,
    public val pattern: String,
    filter: ((Int) -> Boolean)? = null,
    public val flags: Int = RegExp.ALL,
    public val determinizeWorkLimit: Int = Operations.DEFAULT_DETERMINIZE_WORK_LIMIT,
) : CompletionQuery(field, pattern, filter) {
    init {
        require(field.isNotEmpty()) { "Field name cannot be empty" }
        require(determinizeWorkLimit > 0) {
            "determinizeWorkLimit must be > 0 (got $determinizeWorkLimit)"
        }
    }

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val automaton = if (pattern.isEmpty()) {
            Automata.makeEmpty()
        } else {
            Operations.determinize(RegExp(pattern, flags).toAutomaton(), determinizeWorkLimit)
        }
        return CompletionWeight(this, automaton)
    }

    override fun visit(visitor: QueryVisitor) {
        visitor.visitLeaf(this)
    }
}

/**
 * Wraps an inner [CompletionQuery] to filter and/or boost suggestions indexed in
 * [ContextSuggestField] by context labels, matching Apache Lucene's `ContextQuery`.
 */
public class ContextQuery(
    public val innerQuery: CompletionQuery,
) : CompletionQuery(innerQuery.field, innerQuery.text, innerQuery.filter) {
    private data class ContextSpec(val context: String, val boost: Float, val exact: Boolean)

    private val contextSpecs = ArrayList<ContextSpec>()
    private var matchAllContexts: Boolean = false

    init {
        require(innerQuery !is ContextQuery) {
            "'query' parameter must not be of type ContextQuery"
        }
    }

    /**
     * Adds an allowed/boosted [context] label (`exact = true` for exact context match, or `false`
     * for prefix match), returning `this` for chaining.
     */
    public fun addContext(
        context: String,
        boost: Float = DEFAULT_CONTEXT_BOOST,
        exact: Boolean = true,
    ): ContextQuery {
        require(boost >= 0f) { "'boost' must be >= 0" }
        require(context.isNotEmpty()) { "Context cannot be empty" }
        require(ContextSuggestField.CONTEXT_SEPARATOR !in context) {
            "Illegal context value containing reserved separator"
        }
        contextSpecs.add(ContextSpec(context, boost, exact))
        return this
    }

    /**
     * Matches suggestions from all contexts in addition to any explicitly boosted contexts,
     * returning `this` for chaining.
     */
    public fun addAllContexts(): ContextQuery {
        matchAllContexts = true
        return this
    }

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val innerWeight = innerQuery.createWeight(searcher, scoreMode, boost) as CompletionWeight
        val innerAutomaton = innerWeight.getAutomaton()
        if (Operations.isEmpty(innerAutomaton)) {
            return CompletionWeight(this, Automata.makeEmpty())
        }
        val optionalSepLabel = Operations.optional(Automata.makeChar(CompletionAnalyzer.SEP_LABEL.code))
        val contextAutomaton = Operations.concatenate(
            listOf(toContextAutomaton(contextSpecs, matchAllContexts), optionalSepLabel, innerAutomaton),
        )
        val determinized = Operations.determinize(contextAutomaton, Operations.DEFAULT_DETERMINIZE_WORK_LIMIT)

        val boostMap = HashMap<String, Float>(contextSpecs.size)
        for (spec in contextSpecs) {
            boostMap[spec.context] = spec.boost
        }
        val lengths = contextSpecs.map { it.context.encodeToByteArray().size }.distinct().sortedDescending().toIntArray()
        return ContextCompletionWeight(this, determinized, innerWeight, boostMap, lengths)
    }

    override fun visit(visitor: QueryVisitor) {
        visitor.visitLeaf(this)
    }

    private fun toContextAutomaton(specs: List<ContextSpec>, allContexts: Boolean): Automaton {
        val matchAll = Operations.repeat(Automata.makeAnyString())
        val sep = Automata.makeChar(ContextSuggestField.CONTEXT_SEPARATOR.code)
        if (allContexts || specs.isEmpty()) {
            return Operations.concatenate(listOf(matchAll, sep))
        }
        val parts = ArrayList<Automaton>(specs.size)
        for (spec in specs) {
            val seq = ArrayList<Automaton>(3)
            seq.add(Automata.makeBinary(spec.context.encodeToByteArray()))
            if (!spec.exact) {
                seq.add(matchAll)
            }
            seq.add(sep)
            parts.add(Operations.concatenate(seq))
        }
        return if (parts.size == 1) parts[0] else Operations.union(parts)
    }

    private class ContextCompletionWeight(
        query: CompletionQuery,
        automaton: Automaton,
        private val innerWeight: CompletionWeight,
        private val boostMap: Map<String, Float>,
        private val sortedByteLengthsDesc: IntArray,
    ) : CompletionWeight(query, automaton) {
        private var currentContext: CharSequence? = null
        private var currentBoost: Float = 0f

        override fun setNextMatch(pathPrefix: com.oddlyclever.kucene.compat.lucene.fst.IntsRef) {
            val sepCode = ContextSuggestField.CONTEXT_SEPARATOR.code
            val totalLen = pathPrefix.length
            val off = pathPrefix.offset
            var sepIdx = -1
            for (i in 0 until totalLen) {
                if (pathPrefix.ints[off + i] == sepCode) {
                    sepIdx = i
                    break
                }
            }
            if (sepIdx > 0) {
                val ctxBytes = ByteArray(sepIdx) { i -> pathPrefix.ints[off + i].toByte() }
                val ctxStr = ctxBytes.decodeToString()
                currentContext = ctxStr
                var matchedBoost: Float? = null
                for (len in sortedByteLengthsDesc) {
                    if (len > ctxBytes.size) continue
                    val prefixStr = ctxBytes.decodeToString(0, len)
                    val b = boostMap[prefixStr]
                    if (b != null) {
                        matchedBoost = b
                        break
                    }
                }
                currentBoost = matchedBoost ?: 0f
            } else {
                currentContext = null
                currentBoost = 0f
            }
            if (sepIdx >= 0) {
                var innerStart = sepIdx + 1
                if (innerStart < totalLen && pathPrefix.ints[off + innerStart] == CompletionAnalyzer.SEP_LABEL.code) {
                    innerStart++
                }
                val innerLen = (totalLen - innerStart).coerceAtLeast(0)
                innerWeight.applyMatch(
                    com.oddlyclever.kucene.compat.lucene.fst.IntsRef(
                        pathPrefix.ints,
                        off + innerStart,
                        innerLen,
                    ),
                )
            }
        }

        override fun context(): CharSequence? = currentContext

        override fun boost(): Float = currentBoost + innerWeight.currentBoost()
    }

    internal fun evaluateContext(fieldContexts: List<String>?): List<Pair<String?, Float>> {
        // Non-context SuggestField entries ignore context filters/boosts in Lucene.
        if (fieldContexts == null) {
            return listOf(null to 0f)
        }
        if (fieldContexts.isEmpty()) {
            return if (contextSpecs.isEmpty() || matchAllContexts) listOf(null to 0f) else emptyList()
        }
        if (contextSpecs.isEmpty()) {
            return fieldContexts.map { it to 0f }
        }

        val matches = ArrayList<Pair<String?, Float>>()
        // Match longest configured context prefix first, matching Lucene's ContextCompletionWeight.
        val sortedSpecs = contextSpecs.sortedByDescending { it.context.length }
        for (ctx in fieldContexts) {
            var matchedBoost: Float? = null
            for (spec in sortedSpecs) {
                val isMatch = if (spec.exact) ctx == spec.context else ctx.startsWith(spec.context)
                if (isMatch) {
                    matchedBoost = spec.boost
                    break
                }
            }
            if (matchedBoost != null) {
                matches.add(ctx to matchedBoost)
            } else if (matchAllContexts) {
                matches.add(ctx to 0f)
            }
        }
        return matches
    }

    public companion object {
        /** Default boost applied to [addContext] when omitted (`1f`). */
        public const val DEFAULT_CONTEXT_BOOST: Float = 1f
    }
}

/**
 * In-memory document-backed completion index supporting [SuggestField], [ContextSuggestField],
 * [PrefixCompletionQuery], [FuzzyCompletionQuery], [RegexCompletionQuery], [ContextQuery], document
 * deletions, filtering, and deduplication, matching Apache Lucene's `SuggestIndexSearcher`.
 */
public class SuggestIndexSearcher(
    public val indexAnalyzer: CompletionAnalyzer = CompletionAnalyzer(),
) {
    /** Convenience constructor wrapping any [Analyzer] in a [CompletionAnalyzer]. */
    public constructor(analyzer: Analyzer) : this(
        analyzer as? CompletionAnalyzer ?: CompletionAnalyzer(analyzer),
    )

    private class IndexedFieldEntry(
        val docId: Int,
        val field: String,
        val surface: String,
        val weight: Int,
        val analyzedPaths: List<String>,
        val contexts: List<String>?,
    )

    private val entries = ArrayList<IndexedFieldEntry>()
    private val deletedDocs = HashSet<Int>()

    /** Total number of assigned document IDs (including deleted documents). */
    public var maxDoc: Int = 0
        private set

    /** Number of live (non-deleted) indexed documents. */
    public val numDocs: Int
        get() = maxDoc - deletedDocs.size

    /** Indexes a document containing [fields] and returns its assigned 0-based `docId`. */
    public fun addDocument(vararg fields: SuggestField): Int = addDocument(fields.toList())

    /** Indexes a document containing [fields] and returns its assigned 0-based `docId`. */
    public fun addDocument(fields: List<SuggestField>): Int {
        val docId = maxDoc++
        for (field in fields) {
            val analyzed = indexAnalyzer.toCompletionStrings(field.name, field.value)
            if (analyzed.isEmpty()) continue
            val contexts: List<String>? = if (field is ContextSuggestField) field.contexts else null
            entries.add(
                IndexedFieldEntry(
                    docId = docId,
                    field = field.name,
                    surface = field.value,
                    weight = field.weight,
                    analyzedPaths = analyzed,
                    contexts = contexts,
                ),
            )
        }
        return docId
    }

    /** Marks [docId] deleted so subsequent [suggest] calls ignore it; returns `true` if newly deleted. */
    public fun deleteDocument(docId: Int): Boolean {
        if (docId !in 0 until maxDoc) return false
        return deletedDocs.add(docId)
    }

    /**
     * Executes [query] and returns at most [num] matching completion hits ranked by descending score,
     * ascending surface key, and ascending docId.
     */
    public fun suggest(
        query: CompletionQuery,
        num: Int,
        skipDuplicates: Boolean = false,
    ): TopSuggestDocs {
        if (num <= 0) return TopSuggestDocs.EMPTY
        val rawHits = evaluateHits(query)
        if (rawHits.isEmpty()) return TopSuggestDocs.EMPTY
        rawHits.sortWith(TopSuggestDocs.SUGGEST_COMPARATOR)

        val finalHits = if (skipDuplicates) {
            val seen = HashSet<String>()
            val deduped = ArrayList<TopSuggestDocs.SuggestScoreDoc>(minOf(num, rawHits.size))
            for (hit in rawHits) {
                if (seen.add(hit.key)) {
                    deduped.add(hit)
                    if (deduped.size == num) break
                }
            }
            deduped
        } else {
            if (rawHits.size > num) rawHits.subList(0, num).toList() else rawHits
        }

        return if (finalHits.isEmpty()) {
            TopSuggestDocs.EMPTY
        } else {
            TopSuggestDocs(finalHits.size.toLong(), finalHits)
        }
    }

    /**
     * Executes [query] and pushes descending-score completion hits into [collector], matching
     * Apache Lucene's `SuggestIndexSearcher.suggest(CompletionQuery, TopSuggestDocsCollector)`.
     */
    public fun suggest(
        query: CompletionQuery,
        collector: TopSuggestDocsCollector,
    ) {
        val dummyContext = LeafReaderContext(
            reader = EmptySuggestLeafReader(maxDoc),
            ord = 0,
            docBase = 0,
        )
        val leafCollector = collector.getLeafCollector(dummyContext)
        val rawHits = evaluateHits(query)
        if (rawHits.isNotEmpty() && leafCollector is TopSuggestDocsCollector) {
            rawHits.sortWith(TopSuggestDocs.SUGGEST_COMPARATOR)
            try {
                for (hit in rawHits) {
                    leafCollector.collect(hit.doc, hit.key, hit.context, hit.score)
                }
            } catch (_: CollectionTerminatedException) {
                // Bounded collector overflow terminates leaf collection early.
            }
        }
        collector.finish()
    }

    private fun evaluateHits(query: CompletionQuery): ArrayList<TopSuggestDocs.SuggestScoreDoc> {
        val rawHits = ArrayList<TopSuggestDocs.SuggestScoreDoc>()
        if (query.text.isEmpty()) return rawHits

        val contextWrapper = query as? ContextQuery
        val baseQuery = contextWrapper?.innerQuery ?: query
        if (baseQuery.text.isEmpty()) return rawHits

        val compiledMatcher = compileBaseMatcher(baseQuery) ?: return rawHits

        for (entry in entries) {
            if (entry.docId in deletedDocs) continue
            if (entry.field != baseQuery.field) continue
            if (query.filter?.invoke(entry.docId) == false) continue

            val ctxPairs = if (contextWrapper != null) {
                contextWrapper.evaluateContext(entry.contexts)
            } else {
                // Non-ContextQuery against SuggestField has context=null; against ContextSuggestField
                // still matches completions with context metadata (matching ContextSuggestField prefixing).
                if (entry.contexts == null || entry.contexts.isEmpty()) {
                    listOf(null to 0f)
                } else {
                    entry.contexts.map { it to 0f }
                }
            }
            if (ctxPairs.isEmpty()) continue

            val innerBoost = compiledMatcher(entry.analyzedPaths) ?: continue
            val weightF = entry.weight.toFloat()

            for ((matchedCtx, ctxBoost) in ctxPairs) {
                val combinedBoost = ctxBoost + innerBoost
                val score = completionScore(weightF, combinedBoost)
                rawHits.add(
                    TopSuggestDocs.SuggestScoreDoc(
                        doc = entry.docId,
                        key = entry.surface,
                        context = matchedCtx,
                        score = score,
                    ),
                )
            }
        }
        return rawHits
    }

    private class EmptySuggestLeafReader(override val maxDoc: Int) : LeafReader() {
        override val numDocs: Int get() = maxDoc
        override val liveDocs: Bits? get() = null
        override val fieldInfos: FieldInfos get() = FieldInfos.EMPTY
        override fun terms(field: String): Terms? = null
        override fun norms(field: String): NumericDocValues? = null
        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument = StoredDocument()
        }
        override fun close() {}
    }

    private fun completionScore(weight: Float, boost: Float): Float {
        if (boost == 0f) return weight
        if (weight == 0f) return boost
        return weight * boost
    }

    private fun compileBaseMatcher(query: CompletionQuery): ((List<String>) -> Float?)? {
        return when (query) {
            is FuzzyCompletionQuery -> {
                val qPaths = query.analyzer.toCompletionStrings(query.field, query.text)
                if (qPaths.isEmpty()) return null
                val matcher: (List<String>) -> Float? = { candidatePaths ->
                    var bestBoost: Int? = null
                    for (cand in candidatePaths) {
                        for (qPath in qPaths) {
                            val boost = fuzzyMatchBoost(cand, qPath, query)
                            if (boost != null && (bestBoost == null || boost > bestBoost)) {
                                bestBoost = boost
                            }
                        }
                    }
                    bestBoost?.toFloat()
                }
                matcher
            }
            is PrefixCompletionQuery -> {
                val qPaths = query.analyzer.toCompletionStrings(query.field, query.text)
                if (qPaths.isEmpty()) return null
                val matcher: (List<String>) -> Float? = { candidatePaths ->
                    var matched = false
                    outer@ for (cand in candidatePaths) {
                        for (qPath in qPaths) {
                            if (cand.startsWith(qPath)) {
                                matched = true
                                break@outer
                            }
                        }
                    }
                    if (matched) 0f else null
                }
                matcher
            }
            is RegexCompletionQuery -> {
                val regex = Regex("^(?:${query.pattern})")
                val matcher: (List<String>) -> Float? = { candidatePaths ->
                    if (candidatePaths.any { regex.find(it) != null }) 0f else null
                }
                matcher
            }
            is ContextQuery -> null
        }
    }

    private fun fuzzyMatchBoost(
        candidate: String,
        queryPath: String,
        query: FuzzyCompletionQuery,
    ): Int? {
        val qSymbols = toSymbolArray(queryPath, query.unicodeAware)
        val cSymbols = toSymbolArray(candidate, query.unicodeAware)

        if (qSymbols.size <= query.nonFuzzyPrefix || qSymbols.size < query.minFuzzyLength || query.maxEdits == 0) {
            if (cSymbols.size < qSymbols.size) return null
            for (i in qSymbols.indices) {
                if (cSymbols[i] != qSymbols[i]) return null
            }
            return qSymbols.size
        }

        val prefixLen = query.nonFuzzyPrefix
        if (cSymbols.size < prefixLen) return null
        for (i in 0 until prefixLen) {
            if (cSymbols[i] != qSymbols[i]) return null
        }

        val qSuffix = qSymbols.copyOfRange(prefixLen, qSymbols.size)
        val cSuffix = cSymbols.copyOfRange(prefixLen, cSymbols.size)
        val matched = matchesFuzzyPrefix(qSuffix, cSuffix, query.maxEdits, query.transpositions)
        if (!matched) return null

        // Longest common prefix length matching Lucene's FuzzyCompletionWeight.
        val minLen = minOf(qSymbols.size, cSymbols.size)
        var common = 0
        while (common < minLen && qSymbols[common] == cSymbols[common]) {
            common++
        }
        return common
    }

    private fun matchesFuzzyPrefix(
        pattern: IntArray,
        candidate: IntArray,
        maxEdits: Int,
        transpositions: Boolean,
    ): Boolean {
        val m = pattern.size
        var dpPrev2: IntArray? = null
        var dpPrev = IntArray(m + 1) { it }
        if (dpPrev[m] <= maxEdits) return true

        var prevChar = -1
        for (idx in candidate.indices) {
            val ch = candidate[idx]
            val dpCurr = IntArray(m + 1)
            dpCurr[0] = idx + 1
            for (j in 1..m) {
                val sub = if (pattern[j - 1] == ch) 0 else 1
                var d = minOf(dpCurr[j - 1] + 1, dpPrev[j] + 1, dpPrev[j - 1] + sub)
                if (transpositions && idx >= 1 && j >= 2 && dpPrev2 != null &&
                    pattern[j - 1] == prevChar && pattern[j - 2] == ch
                ) {
                    d = minOf(d, dpPrev2[j - 2] + 1)
                }
                dpCurr[j] = d
            }
            if (dpCurr[m] <= maxEdits) return true

            var rowMin = dpCurr[0]
            for (j in 1..m) {
                if (dpCurr[j] < rowMin) rowMin = dpCurr[j]
            }
            if (rowMin > maxEdits && (!transpositions || dpPrev.min() + 1 > maxEdits)) {
                return false
            }

            dpPrev2 = dpPrev
            dpPrev = dpCurr
            prevChar = ch
        }
        return false
    }

    private fun toSymbolArray(s: String, unicodeAware: Boolean): IntArray {
        if (!unicodeAware) {
            val bytes = s.encodeToByteArray()
            return IntArray(bytes.size) { bytes[it].toInt() and 0xFF }
        }
        val cps = ArrayList<Int>(s.length)
        var i = 0
        while (i < s.length) {
            val hi = s[i]
            if (hi.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                val lo = s[i + 1]
                val cp = 0x10000 + ((hi.code - 0xD800) shl 10) + (lo.code - 0xDC00)
                cps.add(cp)
                i += 2
            } else {
                cps.add(hi.code)
                i++
            }
        }
        return cps.toIntArray()
    }
}
