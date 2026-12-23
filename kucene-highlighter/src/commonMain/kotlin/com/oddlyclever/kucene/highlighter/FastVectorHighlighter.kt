package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.AutomatonQuery
import com.oddlyclever.kucene.BayesianScoreQuery
import com.oddlyclever.kucene.BinaryRangeFieldRangeQuery
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ByteVectorSimilarityQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.DocAndScoreQuery
import com.oddlyclever.kucene.Float16VectorSimilarityQuery
import com.oddlyclever.kucene.FloatVectorSimilarityQuery
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.HumanReadableQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IndexSortSortedNumericDocValuesRangeQuery
import com.oddlyclever.kucene.IndriAndQuery
import com.oddlyclever.kucene.LatLonShapeDocValuesQuery
import com.oddlyclever.kucene.LogOddsFusionQuery
import com.oddlyclever.kucene.MoreLikeThisQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.MultiRangeQuery
import com.oddlyclever.kucene.NGramPhraseQuery
import com.oddlyclever.kucene.SortedNumericDocValuesMultiRangeQuery
import com.oddlyclever.kucene.SortedSetDocValuesMultiRangeQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PatienceKnnVectorQuery
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.RescoreTopNQuery
import com.oddlyclever.kucene.SeededKnnVectorQuery
import com.oddlyclever.kucene.SortedDocValuesSetQuery
import com.oddlyclever.kucene.SortedNumericDocValuesSetQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.SynonymQuery
import com.oddlyclever.kucene.XYDocValuesPointInGeometryQuery
import com.oddlyclever.kucene.XYShapeDocValuesQuery
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.matchesTermRange
import com.oddlyclever.kucene.matchesWildcardPattern
import com.oddlyclever.kucene.store.index.IndexReader
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Extracts and expands query terms and phrases into a field-scoped trie ([QueryPhraseMap]) for
 * fast vector highlighting, matching Apache Lucene's `FieldQuery`.
 */
public open class FieldQuery(
    query: Query,
    reader: IndexReader? = null,
    phraseHighlight: Boolean = true,
    public val fieldMatch: Boolean = true,
) {
    internal val rootMaps: MutableMap<String?, QueryPhraseMap> = HashMap()
    internal val termSetMap: MutableMap<String?, MutableSet<String>> = HashMap()
    private var termOrPhraseNumber: Int = 0

    init {
        val flatQueries = LinkedHashSet<Query>()
        flatten(query, reader, flatQueries, 1f)
        saveTerms(flatQueries, reader)
        val expandQueries = expand(flatQueries)

        for (fq in expandQueries) {
            val rootMap = getRootMap(fq)
            rootMap.add(fq)
            var base = fq
            var boost = 1f
            while (base is BoostQuery) {
                boost *= base.boost
                base = base.query
            }
            if (!phraseHighlight && base is PhraseQuery && base.terms.size > 1) {
                val field = base.field
                for (t in base.terms) {
                    rootMap.addTerm(field, t, boost)
                }
            }
        }
    }

    /**
     * Flattens [sourceQuery] into a sequence of single-field [TermQuery], [PhraseQuery], and
     * expanded multi-term queries (wrapped in [BoostQuery] when boosted), ignoring prohibited
     * clauses.
     */
    protected open fun flatten(
        sourceQuery: Query,
        reader: IndexReader?,
        flatQueries: MutableCollection<Query>,
        boost: Float,
    ) {
        var current = sourceQuery
        var currentBoost = boost
        while (current is BoostQuery) {
            currentBoost *= current.boost
            current = current.query
        }
        when (current) {
            is BooleanQuery -> {
                for (clause in current.clauses) {
                    if (clause.occur != Occur.MustNot) {
                        flatten(clause.query, reader, flatQueries, currentBoost)
                    }
                }
            }
            is DisjunctionMaxQuery -> {
                for (sub in current.disjuncts) {
                    flatten(sub, reader, flatQueries, currentBoost)
                }
            }
            is TermQuery -> {
                val out: Query = if (currentBoost != 1f) BoostQuery(current, currentBoost) else current
                if (out !in flatQueries) flatQueries.add(out)
            }
            is SynonymQuery -> {
                for ((term, synBoost) in current.terms) {
                    flatten(TermQuery(current.field, term), reader, flatQueries, currentBoost * synBoost)
                }
            }
            is PhraseQuery -> {
                if (current.terms.isEmpty()) return
                val base: Query = if (current.terms.size == 1) {
                    TermQuery(current.field, current.terms[0])
                } else {
                    current
                }
                val out: Query = if (currentBoost != 1f) BoostQuery(base, currentBoost) else base
                flatQueries.add(out)
            }
            is MultiPhraseQuery -> {
                if (current.termArrays.isEmpty() || current.termArrays.any { it.isEmpty() }) return
                val combinations = expandMultiPhrase(current)
                for (phraseTerms in combinations) {
                    flatten(
                        PhraseQuery(current.field, phraseTerms, current.slop),
                        reader,
                        flatQueries,
                        currentBoost,
                    )
                }
            }
            is ConstantScoreQuery -> flatten(current.query, reader, flatQueries, currentBoost)
            is FunctionScoreQuery -> flatten(current.query, reader, flatQueries, currentBoost)
            is HumanReadableQuery -> flatten(current.wrappedQuery, reader, flatQueries, currentBoost)
            is NGramPhraseQuery -> flatten(current.rewrite(), reader, flatQueries, currentBoost)
            is RescoreTopNQuery -> flatten(current.query, reader, flatQueries, currentBoost)
            is BayesianScoreQuery -> flatten(current.query, reader, flatQueries, currentBoost)
            is LogOddsFusionQuery -> {
                for (clause in current.clauses) flatten(clause, reader, flatQueries, currentBoost)
            }
            is IndriAndQuery -> {
                for (clause in current.clauses) flatten(clause.query, reader, flatQueries, currentBoost)
            }
            is DocAndScoreQuery -> Unit
            is IndexSortSortedNumericDocValuesRangeQuery -> flatten(current.fallbackQuery, reader, flatQueries, currentBoost)
            is MoreLikeThisQuery -> {
                if (reader != null) flatten(current.rewrite(IndexSearcher(reader)), reader, flatQueries, currentBoost)
            }
            is FloatVectorSimilarityQuery, is ByteVectorSimilarityQuery, is Float16VectorSimilarityQuery,
            is SeededKnnVectorQuery, is PatienceKnnVectorQuery,
            is SortedNumericDocValuesSetQuery, is SortedDocValuesSetQuery,
            is BinaryRangeFieldRangeQuery,
            is LatLonShapeDocValuesQuery,
            is XYShapeDocValuesQuery,
            is XYDocValuesPointInGeometryQuery,
            is MultiRangeQuery,
            is SortedNumericDocValuesMultiRangeQuery,
            is SortedSetDocValuesMultiRangeQuery -> Unit
            is TermInSetQuery -> {
                for (term in current.terms) {
                    flatten(TermQuery(current.field, term), reader, flatQueries, currentBoost)
                }
            }
            is PrefixQuery,
            is WildcardQuery,
            is RegexpQuery,
            is AutomatonQuery,
            is FuzzyQuery,
            is TermRangeQuery,
            -> {
                if (reader != null) {
                    for (term in expandMultiTerm(current, reader)) {
                        flatten(TermQuery(multiTermField(current), term), reader, flatQueries, currentBoost)
                    }
                }
            }
            else -> Unit
        }
    }

    internal fun expand(flatQueries: MutableCollection<Query>): Collection<Query> {
        val expandQueries = LinkedHashSet<Query>()
        val remaining = flatQueries.toMutableList()
        while (remaining.isNotEmpty()) {
            var q = remaining.removeAt(0)
            expandQueries.add(q)
            var qBoost = 1f
            while (q is BoostQuery) {
                qBoost *= q.boost
                q = q.query
            }
            if (q !is PhraseQuery) continue
            for (otherRaw in remaining) {
                var qj = otherRaw
                var qjBoost = 1f
                while (qj is BoostQuery) {
                    qjBoost *= qj.boost
                    qj = qj.query
                }
                if (qj !is PhraseQuery) continue
                checkOverlap(expandQueries, q, qBoost, qj, qjBoost)
            }
        }
        return expandQueries
    }

    private fun checkOverlap(
        expandQueries: MutableCollection<Query>,
        a: PhraseQuery,
        aBoost: Float,
        b: PhraseQuery,
        bBoost: Float,
    ) {
        if (a.slop != b.slop) return
        if (fieldMatch && a.field != b.field) return
        checkOverlap(expandQueries, a.field, a.terms, b.terms, a.slop, aBoost)
        checkOverlap(expandQueries, b.field, b.terms, a.terms, b.slop, bBoost)
    }

    private fun checkOverlap(
        expandQueries: MutableCollection<Query>,
        srcField: String,
        src: List<String>,
        dest: List<String>,
        slop: Int,
        boost: Float,
    ) {
        for (i in 1 until src.size) {
            var overlap = true
            for (j in i until src.size) {
                if ((j - i) < dest.size && src[j] != dest[j - i]) {
                    overlap = false
                    break
                }
            }
            if (overlap && src.size - i < dest.size) {
                val combined = ArrayList<String>(src.size + dest.size)
                combined.addAll(src)
                for (k in (src.size - i) until dest.size) {
                    combined.add(dest[k])
                }
                var pq: Query = PhraseQuery(srcField, combined, slop)
                if (boost != 1f) {
                    pq = BoostQuery(pq, 1f)
                }
                if (pq !in expandQueries) {
                    expandQueries.add(pq)
                }
            }
        }
    }

    internal fun getRootMap(query: Query): QueryPhraseMap {
        val key = getKey(query)
        return rootMaps.getOrPut(key) { QueryPhraseMap(this) }
    }

    private fun getKey(query: Query): String? {
        if (!fieldMatch) return null
        var q = query
        while (q is BoostQuery) {
            q = q.query
        }
        return when (q) {
            is TermQuery -> q.field
            is PhraseQuery -> q.field
            is PrefixQuery -> q.field
            is WildcardQuery -> q.field
            is RegexpQuery -> q.field
            is AutomatonQuery -> q.field
            is FuzzyQuery -> q.field
            is TermRangeQuery -> q.field
            else -> error("query \"$query\" must be flattened first")
        }
    }

    private fun saveTerms(flatQueries: Collection<Query>, reader: IndexReader?) {
        for (raw in flatQueries) {
            var q = raw
            while (q is BoostQuery) {
                q = q.query
            }
            val termSet = termSetMap.getOrPut(getKey(q)) { HashSet() }
            when (q) {
                is TermQuery -> termSet.add(q.term)
                is PhraseQuery -> termSet.addAll(q.terms)
                is PrefixQuery,
                is WildcardQuery,
                is RegexpQuery,
                is AutomatonQuery,
                is FuzzyQuery,
                is TermRangeQuery,
                -> if (reader != null) {
                    termSet.addAll(expandMultiTerm(q, reader))
                }
                else -> error("query \"$raw\" must be flattened first")
            }
        }
    }

    internal fun getTermSet(fieldName: String): Set<String>? =
        termSetMap[if (fieldMatch) fieldName else null]

    /** Returns the [QueryPhraseMap] node starting at [term] for [fieldName], or `null`. */
    public fun getFieldTermMap(fieldName: String, term: String): QueryPhraseMap? {
        val rootMap = rootMaps[if (fieldMatch) fieldName else null] ?: return null
        return rootMap.subMap[term]
    }

    /** Looks up a candidate sequence of [FieldTermStack.TermInfo] items against the phrase trie. */
    public fun searchPhrase(
        fieldName: String,
        phraseCandidate: List<FieldTermStack.TermInfo>,
    ): QueryPhraseMap? {
        val root = rootMaps[if (fieldMatch) fieldName else null] ?: return null
        return root.searchPhrase(phraseCandidate)
    }

    internal fun nextTermOrPhraseNumber(): Int = termOrPhraseNumber++

    /** Nested query trie node representing single terms and phrases for highlighting. */
    public class QueryPhraseMap(private val fieldQuery: FieldQuery) {
        /** Whether this node terminates a query term or phrase. */
        public var terminal: Boolean = false
            private set

        /** Allowed position slop when [terminal] is `true`. */
        public var slop: Int = 0
            private set

        /** Accumulated query boost when [terminal] is `true`. */
        public var boost: Float = 0f
            private set

        /** Unique 0-based ordinal assigned to this term/phrase for colored tag indexing. */
        public var termOrPhraseNumber: Int = 0
            private set

        internal val subMap: MutableMap<String, QueryPhraseMap> = HashMap()

        internal fun addTerm(field: String, term: String, boost: Float) {
            val map = subMap.getOrPut(term) { QueryPhraseMap(fieldQuery) }
            map.markTerminal(0, boost)
        }

        internal fun add(rawQuery: Query) {
            var q = rawQuery
            var boost = 1f
            while (q is BoostQuery) {
                boost = q.boost
                q = q.query
            }
            when (q) {
                is TermQuery -> addTerm(q.field, q.term, boost)
                is PhraseQuery -> {
                    var currentMap = subMap
                    var node: QueryPhraseMap? = null
                    for (term in q.terms) {
                        node = currentMap.getOrPut(term) { QueryPhraseMap(fieldQuery) }
                        currentMap = node.subMap
                    }
                    node?.markTerminal(q.slop, boost)
                }
                else -> error("query \"$rawQuery\" must be flattened first")
            }
        }

        /** Returns the child map for [term], or `null`. */
        public fun getTermMap(term: String): QueryPhraseMap? = subMap[term]

        private fun markTerminal(slop: Int, boost: Float) {
            this.terminal = true
            this.slop = slop
            this.boost = boost
            this.termOrPhraseNumber = fieldQuery.nextTermOrPhraseNumber()
        }

        /** Walks [phraseCandidate] through this trie and verifies slop validity. */
        public fun searchPhrase(phraseCandidate: List<FieldTermStack.TermInfo>): QueryPhraseMap? {
            var curr = this
            for (ti in phraseCandidate) {
                curr = curr.subMap[ti.text] ?: return null
            }
            return if (curr.isValidTermOrPhrase(phraseCandidate)) curr else null
        }

        /** Returns `true` if this node is terminal and consecutive candidate positions fit [slop]. */
        public fun isValidTermOrPhrase(phraseCandidate: List<FieldTermStack.TermInfo>): Boolean {
            if (!terminal) return false
            if (phraseCandidate.size == 1) return true
            var pos = phraseCandidate[0].position
            for (i in 1 until phraseCandidate.size) {
                val nextPos = phraseCandidate[i].position
                if (abs(nextPos - pos - 1) > slop) return false
                pos = nextPos
            }
            return true
        }
    }

    public companion object {
        private const val MAX_MTQ_TERMS: Int = 1024

        private fun multiTermField(query: Query): String = when (query) {
            is PrefixQuery -> query.field
            is WildcardQuery -> query.field
            is RegexpQuery -> query.field
            is AutomatonQuery -> query.field
            is FuzzyQuery -> query.field
            is TermRangeQuery -> query.field
            else -> ""
        }

        private fun expandMultiTerm(query: Query, reader: IndexReader): List<String> {
            val field = multiTermField(query)
            val vocab = LinkedHashSet<String>()
            for (ctx in reader.leaves()) {
                val terms = ctx.reader.terms(field) ?: continue
                val te = terms.iterator()
                while (true) {
                    val t = te.next() ?: break
                    val matches = when (query) {
                        is PrefixQuery -> t.startsWith(query.prefix)
                        is WildcardQuery -> matchesWildcardPattern(t, query.pattern)
                        is RegexpQuery -> query.matches(t)
                        is AutomatonQuery -> query.matches(t)
                        is FuzzyQuery -> query.matches(t)
                        is TermRangeQuery -> matchesTermRange(
                            t,
                            query.lowerTerm,
                            query.upperTerm,
                            query.includeLower,
                            query.includeUpper,
                        )
                        else -> false
                    }
                    if (matches) {
                        vocab.add(t)
                        if (vocab.size >= MAX_MTQ_TERMS) return vocab.toList()
                    }
                }
            }
            return vocab.toList()
        }

        private fun expandMultiPhrase(query: MultiPhraseQuery): List<List<String>> {
            var acc: List<List<String>> = listOf(emptyList())
            for (slot in query.termArrays) {
                val next = ArrayList<List<String>>(acc.size * slot.size)
                for (prefix in acc) {
                    for (term in slot) {
                        next.add(prefix + term)
                        if (next.size >= MAX_MTQ_TERMS) return next
                    }
                }
                acc = next
            }
            return acc
        }
    }
}

/**
 * Position-ordered stack of matching document term occurrences for a single field, matching Apache
 * Lucene's `FieldTermStack`.
 */
public class FieldTermStack {
    /** Name of the document field represented by this stack. */
    public val fieldName: String
    private val termList = ArrayDeque<TermInfo>()

    /**
     * Builds a [FieldTermStack] directly from pre-collected [termInfos].
     *
     * Entries are sorted by position/offset and same-position synonyms are linked in circular
     * cycles via [TermInfo.next].
     */
    public constructor(fieldName: String, termInfos: List<TermInfo>) {
        this.fieldName = fieldName
        val sorted = termInfos.sorted().toMutableList()
        linkSamePositionTerms(sorted)
        for (ti in sorted) {
            termList.addLast(ti)
        }
    }

    /**
     * Builds a [FieldTermStack] by analyzing stored values of [fieldName] for global [docId] in
     * [reader] with [analyzer], retaining only terms referenced in [fieldQuery].
     */
    public constructor(
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fieldQuery: FieldQuery,
        analyzer: Analyzer = StandardAnalyzer,
        positionIncrementGap: Int = 0,
    ) {
        this.fieldName = fieldName
        val termSet = fieldQuery.getTermSet(fieldName) ?: return
        val values = readStoredFieldValues(reader, docId, fieldName)
        if (values.isEmpty()) return

        val collected = ArrayList<TermInfo>()
        val weightCache = HashMap<String, Float>()
        val numDocs = reader.maxDoc
        var charBase = 0
        var posBase = 0

        for (value in values) {
            val tokens = analyzer.tokenize(fieldName, value)
            for (tok in tokens) {
                if (tok.term in termSet) {
                    val weight = weightCache.getOrPut(tok.term) {
                        val df = globalDocFreq(reader, fieldName, tok.term)
                        (ln(numDocs / (df.toDouble() + 1.0)) + 1.0).toFloat()
                    }
                    collected.add(
                        TermInfo(
                            text = tok.term,
                            startOffset = charBase + tok.startOffset,
                            endOffset = charBase + tok.endOffset,
                            position = posBase + tok.position,
                            weight = weight,
                        ),
                    )
                }
            }
            charBase += value.length + 1
            posBase += if (tokens.isNotEmpty()) {
                tokens.last().position + 1 + positionIncrementGap
            } else {
                positionIncrementGap
            }
        }

        collected.sort()
        linkSamePositionTerms(collected)
        for (ti in collected) {
            termList.addLast(ti)
        }
    }

    /** Pops and returns the top [TermInfo], or `null` when empty. */
    public fun pop(): TermInfo? = termList.removeFirstOrNull()

    /** Pushes [termInfo] back onto the top of this stack. */
    public fun push(termInfo: TermInfo) {
        termList.addFirst(termInfo)
    }

    /** Returns `true` if no [TermInfo] entries remain on the stack. */
    public fun isEmpty(): Boolean = termList.isEmpty()

    /** Single positioned term occurrence on a [FieldTermStack]. */
    public class TermInfo(
        public val text: String,
        public val startOffset: Int,
        public val endOffset: Int,
        public val position: Int,
        public val weight: Float,
    ) : Comparable<TermInfo> {
        internal var next: TermInfo = this

        /** Circular next synonym/term sharing the same token [position] (`this` if unique). */
        public fun getNext(): TermInfo = next

        override fun compareTo(other: TermInfo): Int {
            if (position != other.position) return position - other.position
            if (startOffset != other.startOffset) return startOffset - other.startOffset
            if (endOffset != other.endOffset) return endOffset - other.endOffset
            return text.compareTo(other.text)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is TermInfo) return false
            return text == other.text &&
                startOffset == other.startOffset &&
                endOffset == other.endOffset &&
                position == other.position
        }

        override fun hashCode(): Int {
            var result = text.hashCode()
            result = 31 * result + startOffset
            result = 31 * result + endOffset
            result = 31 * result + position
            return result
        }

        override fun toString(): String = "$text($startOffset,$endOffset,$position)"
    }

    private companion object {
        private fun linkSamePositionTerms(sorted: MutableList<TermInfo>) {
            var currentPos = -1
            var previous: TermInfo? = null
            var first: TermInfo? = null
            val it = sorted.iterator()
            while (it.hasNext()) {
                val curr = it.next()
                if (curr.position == currentPos) {
                    previous!!.next = curr
                    previous = curr
                    it.remove()
                } else {
                    if (previous != null && first != null) {
                        previous.next = first
                    }
                    first = curr
                    previous = curr
                    currentPos = curr.position
                }
            }
            if (previous != null && first != null) {
                previous.next = first
            }
        }

        private fun globalDocFreq(reader: IndexReader, field: String, term: String): Int {
            var total = 0
            for (ctx in reader.leaves()) {
                val terms = ctx.reader.terms(field) ?: continue
                val te = terms.iterator()
                if (te.seekExact(term)) {
                    total += te.docFreq()
                }
            }
            return total
        }
    }
}

/**
 * List of matched term/phrase offset intervals extracted from a [FieldTermStack] via a [FieldQuery],
 * matching Apache Lucene's `FieldPhraseList`.
 */
public class FieldPhraseList {
    /** Ordered list of non-overlapping [WeightedPhraseInfo] matches. */
    public val phraseList: MutableList<WeightedPhraseInfo>

    /** Extracts matches from [fieldTermStack] up to [phraseLimit]. */
    public constructor(
        fieldTermStack: FieldTermStack,
        fieldQuery: FieldQuery,
        phraseLimit: Int = Int.MAX_VALUE,
    ) {
        phraseList = ArrayList()
        val field = fieldTermStack.fieldName
        val phraseCandidate = ArrayList<FieldTermStack.TermInfo>()

        while (!fieldTermStack.isEmpty() && phraseList.size < phraseLimit) {
            phraseCandidate.clear()
            var ti = fieldTermStack.pop() ?: break
            var first = ti
            var currMap = fieldQuery.getFieldTermMap(field, ti.text)

            while (currMap == null && ti.getNext() !== first) {
                ti = ti.getNext()
                currMap = fieldQuery.getFieldTermMap(field, ti.text)
            }
            if (currMap == null) continue

            phraseCandidate.add(ti)
            while (true) {
                val popped = fieldTermStack.pop()
                var matchedCurr: FieldTermStack.TermInfo? = popped
                var nextMap: FieldQuery.QueryPhraseMap? = null
                if (popped != null) {
                    var c: FieldTermStack.TermInfo = popped
                    nextMap = currMap!!.getTermMap(c.text)
                    while (nextMap == null && c.getNext() !== popped) {
                        c = c.getNext()
                        nextMap = currMap.getTermMap(c.text)
                    }
                    matchedCurr = c
                }
                if (matchedCurr == null || nextMap == null) {
                    if (popped != null) fieldTermStack.push(popped)
                    if (currMap!!.isValidTermOrPhrase(phraseCandidate)) {
                        addIfNoOverlap(
                            WeightedPhraseInfo(phraseCandidate, currMap.boost, currMap.termOrPhraseNumber),
                        )
                    } else {
                        while (phraseCandidate.size > 1) {
                            fieldTermStack.push(phraseCandidate.removeAt(phraseCandidate.lastIndex))
                            val subMap = fieldQuery.searchPhrase(field, phraseCandidate)
                            if (subMap != null) {
                                addIfNoOverlap(
                                    WeightedPhraseInfo(phraseCandidate, subMap.boost, subMap.termOrPhraseNumber),
                                )
                                break
                            }
                        }
                    }
                    break
                } else {
                    phraseCandidate.add(matchedCurr)
                    currMap = nextMap
                }
            }
        }
    }

    /** Merges multiple sorted [FieldPhraseList] instances into a unified phrase list. */
    public constructor(toMerge: List<FieldPhraseList>) {
        phraseList = ArrayList()
        val all = ArrayList<WeightedPhraseInfo>()
        for (fpl in toMerge) {
            all.addAll(fpl.phraseList)
        }
        all.sort()
        if (all.isEmpty()) return

        val work = ArrayList<WeightedPhraseInfo>()
        work.add(all[0])
        var workEndOffset = all[0].endOffset
        for (i in 1 until all.size) {
            val current = all[i]
            if (current.startOffset <= workEndOffset) {
                workEndOffset = maxOf(workEndOffset, current.endOffset)
                work.add(current)
            } else {
                phraseList.add(if (work.size == 1) work[0] else WeightedPhraseInfo(work))
                work.clear()
                work.add(current)
                workEndOffset = current.endOffset
            }
        }
        phraseList.add(if (work.size == 1) work[0] else WeightedPhraseInfo(work))
    }

    /** Adds [wpi] unless its character offsets overlap an existing entry (in which case boosts merge). */
    public fun addIfNoOverlap(wpi: WeightedPhraseInfo) {
        for (existing in phraseList) {
            if (existing.isOffsetOverlap(wpi)) {
                existing.termsInfos.addAll(wpi.termsInfos)
                existing.boost += wpi.boost
                return
            }
        }
        phraseList.add(wpi)
    }

    /** Matched query term or phrase with merged contiguous offset spans and boost weight. */
    public class WeightedPhraseInfo : Comparable<WeightedPhraseInfo> {
        /** Offset spans covered by this match (merged across adjacent positions). */
        public val termsOffsets: MutableList<Toffs>

        /** Accumulated query boost weight. */
        public var boost: Float
            internal set

        /** Term/phrase ordinal identifier used for colored tag selection. */
        public val seqnum: Int

        /** Individual [FieldTermStack.TermInfo] instances belonging to this match. */
        public val termsInfos: MutableList<FieldTermStack.TermInfo>

        public constructor(
            terms: List<FieldTermStack.TermInfo>,
            boost: Float,
            seqnum: Int = 0,
        ) {
            this.boost = boost
            this.seqnum = seqnum
            this.termsInfos = ArrayList(terms)
            this.termsOffsets = ArrayList(terms.size)
            if (terms.isEmpty()) return

            var ti = terms[0]
            termsOffsets.add(Toffs(ti.startOffset, ti.endOffset))
            if (terms.size == 1) return

            var pos = ti.position
            for (i in 1 until terms.size) {
                ti = terms[i]
                if (ti.position - pos == 1) {
                    termsOffsets[termsOffsets.lastIndex].endOffset = ti.endOffset
                } else {
                    termsOffsets.add(Toffs(ti.startOffset, ti.endOffset))
                }
                pos = ti.position
            }
        }

        /** Merging constructor combining overlapping [WeightedPhraseInfo] records. */
        public constructor(toMerge: Collection<WeightedPhraseInfo>) {
            require(toMerge.isNotEmpty()) { "toMerge must contain at least one WeightedPhraseInfo." }
            val iter = toMerge.iterator()
            val first = iter.next()
            seqnum = first.seqnum
            var totalBoost = first.boost
            val mergedInfos = ArrayList<FieldTermStack.TermInfo>(first.termsInfos)
            val allToffs = ArrayList<Toffs>(first.termsOffsets.map { Toffs(it.startOffset, it.endOffset) })
            while (iter.hasNext()) {
                val info = iter.next()
                totalBoost += info.boost
                mergedInfos.addAll(info.termsInfos)
                for (to in info.termsOffsets) {
                    allToffs.add(Toffs(to.startOffset, to.endOffset))
                }
            }
            boost = totalBoost
            termsInfos = mergedInfos
            allToffs.sort()
            termsOffsets = ArrayList()
            if (allToffs.isNotEmpty()) {
                var work = allToffs[0]
                for (i in 1 until allToffs.size) {
                    val current = allToffs[i]
                    if (current.startOffset <= work.endOffset) {
                        work.endOffset = maxOf(work.endOffset, current.endOffset)
                    } else {
                        termsOffsets.add(work)
                        work = current
                    }
                }
                termsOffsets.add(work)
            }
        }

        /** Concatenated matched term text (for debugging). */
        public fun getText(): String = buildString {
            for (ti in termsInfos) append(ti.text)
        }

        /** Start offset of the first span in this match. */
        public val startOffset: Int get() = termsOffsets[0].startOffset

        /** End offset of the last span in this match. */
        public val endOffset: Int get() = termsOffsets[termsOffsets.lastIndex].endOffset

        /** Returns `true` if this match overlaps [other] in character offsets. */
        public fun isOffsetOverlap(other: WeightedPhraseInfo): Boolean {
            val so = startOffset
            val eo = endOffset
            val oso = other.startOffset
            val oeo = other.endOffset
            return (so <= oso && oso < eo) ||
                (so < oeo && oeo <= eo) ||
                (oso <= so && so < oeo) ||
                (oso < eo && eo <= oeo)
        }

        override fun compareTo(other: WeightedPhraseInfo): Int {
            val sDiff = startOffset - other.startOffset
            if (sDiff != 0) return sDiff
            val eDiff = endOffset - other.endOffset
            if (eDiff != 0) return eDiff
            val bDiff = boost - other.boost
            return when {
                bDiff > 0f -> 1
                bDiff < 0f -> -1
                else -> 0
            }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is WeightedPhraseInfo) return false
            return startOffset == other.startOffset &&
                endOffset == other.endOffset &&
                boost == other.boost
        }

        override fun hashCode(): Int {
            var result = startOffset
            result = 31 * result + endOffset
            result = 31 * result + boost.hashCode()
            return result
        }

        override fun toString(): String = buildString {
            append(getText()).append('(').append(boost).append(")(")
            for (to in termsOffsets) append(to)
            append(')')
        }

        /** Character start/end offset pair matching Lucene's `WeightedPhraseInfo.Toffs`. */
        public class Toffs(
            public val startOffset: Int,
            public var endOffset: Int,
        ) : Comparable<Toffs> {
            override fun compareTo(other: Toffs): Int {
                val diff = startOffset - other.startOffset
                return if (diff != 0) diff else endOffset - other.endOffset
            }

            override fun equals(other: Any?): Boolean {
                if (this === other) return true
                if (other !is Toffs) return false
                return startOffset == other.startOffset && endOffset == other.endOffset
            }

            override fun hashCode(): Int = 31 * startOffset + endOffset

            override fun toString(): String = "($startOffset,$endOffset)"
        }
    }
}

/**
 * Container of scored highlight fragments (`WeightedFragInfo`), matching Apache Lucene's
 * `FieldFragList`.
 */
public abstract class FieldFragList(public val fragCharSize: Int) {
    /** Collected fragment entries in this list. */
    public val fragInfos: MutableList<WeightedFragInfo> = ArrayList()

    /** Appends a fragment spanning `[startOffset, endOffset)` with the given [phraseInfoList]. */
    public abstract fun add(
        startOffset: Int,
        endOffset: Int,
        phraseInfoList: List<FieldPhraseList.WeightedPhraseInfo>,
    )

    /** Single candidate fragment window with sub-highlight offsets and aggregate boost. */
    public class WeightedFragInfo(
        public val startOffset: Int,
        public val endOffset: Int,
        public val subInfos: MutableList<SubInfo>,
        public val totalBoost: Float,
    ) {
        override fun toString(): String = buildString {
            append("subInfos=(")
            for (si in subInfos) append(si)
            append(")/").append(totalBoost).append('(').append(startOffset).append(',').append(endOffset).append(')')
        }

        /** Highlight sub-span inside a [WeightedFragInfo]. */
        public class SubInfo(
            public val text: String,
            public val termsOffsets: MutableList<FieldPhraseList.WeightedPhraseInfo.Toffs>,
            public val seqnum: Int,
            public val boost: Float,
        ) {
            override fun toString(): String = buildString {
                append(text).append('(')
                for (to in termsOffsets) append(to)
                append(')')
            }
        }
    }
}

/**
 * [FieldFragList] summing phrase boost values directly per fragment, matching Lucene's
 * `SimpleFieldFragList`.
 */
public class SimpleFieldFragList(fragCharSize: Int) : FieldFragList(fragCharSize) {
    override fun add(
        startOffset: Int,
        endOffset: Int,
        phraseInfoList: List<FieldPhraseList.WeightedPhraseInfo>,
    ) {
        var totalBoost = 0f
        val subInfos = ArrayList<WeightedFragInfo.SubInfo>(phraseInfoList.size)
        for (phraseInfo in phraseInfoList) {
            subInfos.add(
                WeightedFragInfo.SubInfo(
                    text = phraseInfo.getText(),
                    termsOffsets = phraseInfo.termsOffsets,
                    seqnum = phraseInfo.seqnum,
                    boost = phraseInfo.boost,
                ),
            )
            totalBoost += phraseInfo.boost
        }
        fragInfos.add(WeightedFragInfo(startOffset, endOffset, subInfos, totalBoost))
    }
}

/**
 * [FieldFragList] weighting fragments by distinct term TF-IDF weights and sqrt-normalized match
 * count, matching Apache Lucene's `WeightedFieldFragList`.
 */
public class WeightedFieldFragList(fragCharSize: Int) : FieldFragList(fragCharSize) {
    override fun add(
        startOffset: Int,
        endOffset: Int,
        phraseInfoList: List<FieldPhraseList.WeightedPhraseInfo>,
    ) {
        val tempSubInfos = ArrayList<WeightedFragInfo.SubInfo>(phraseInfoList.size)
        val realSubInfos = ArrayList<WeightedFragInfo.SubInfo>(phraseInfoList.size)
        val distinctTerms = HashSet<String>()
        var length = 0

        for (phraseInfo in phraseInfoList) {
            var phraseTotalBoost = 0f
            for (ti in phraseInfo.termsInfos) {
                if (distinctTerms.add(ti.text)) {
                    phraseTotalBoost += ti.weight * phraseInfo.boost
                }
                length++
            }
            tempSubInfos.add(
                WeightedFragInfo.SubInfo(
                    text = phraseInfo.getText(),
                    termsOffsets = phraseInfo.termsOffsets,
                    seqnum = phraseInfo.seqnum,
                    boost = phraseTotalBoost,
                ),
            )
        }

        val norm = if (length == 0) 0f else length * (1f / sqrt(length.toDouble()).toFloat())
        var totalBoost = 0f
        for (sub in tempSubInfos) {
            val subBoost = sub.boost * norm
            realSubInfos.add(
                WeightedFragInfo.SubInfo(
                    text = sub.text,
                    termsOffsets = sub.termsOffsets,
                    seqnum = sub.seqnum,
                    boost = subBoost,
                ),
            )
            totalBoost += subBoost
        }
        fragInfos.add(WeightedFragInfo(startOffset, endOffset, realSubInfos, totalBoost))
    }
}

/** Strategy interface building a [FieldFragList] from extracted [FieldPhraseList] matches. */
public fun interface FragListBuilder {
    /** Builds a [FieldFragList] of window size [fragCharSize] from [fieldPhraseList]. */
    public fun createFieldFragList(fieldPhraseList: FieldPhraseList, fragCharSize: Int): FieldFragList
}

/**
 * Shared fragment window builder centering fragments around matched phrases with configurable
 * leading/trailing [margin], matching Apache Lucene's `BaseFragListBuilder`.
 */
public abstract class BaseFragListBuilder(
    public val margin: Int = MARGIN_DEFAULT,
) : FragListBuilder {
    internal val minFragCharSize: Int

    init {
        require(margin >= 0) { "margin($margin) is too small. It must be 0 or higher." }
        minFragCharSize = maxOf(1, margin * MIN_FRAG_CHAR_SIZE_FACTOR)
    }

    /** Creates fragment windows of [fragCharSize] populating [fieldFragList]. */
    protected fun createFieldFragList(
        fieldPhraseList: FieldPhraseList,
        fieldFragList: FieldFragList,
        fragCharSize: Int,
    ): FieldFragList {
        require(fragCharSize >= minFragCharSize) {
            "fragCharSize($fragCharSize) is too small. It must be $minFragCharSize or higher."
        }
        val phrases = fieldPhraseList.phraseList
        var idx = 0
        val wpil = ArrayList<FieldPhraseList.WeightedPhraseInfo>()
        var startOffset = 0

        while (idx < phrases.size) {
            val head = phrases[idx]
            if (head.startOffset < startOffset) {
                idx++
                continue
            }
            wpil.clear()
            val currentPhraseStartOffset = head.startOffset
            var currentPhraseEndOffset = head.endOffset
            var spanStart = maxOf(currentPhraseStartOffset - margin, startOffset)
            var spanEnd = maxOf(currentPhraseEndOffset, spanStart + fragCharSize)
            idx++
            if (acceptPhrase(head, currentPhraseEndOffset - currentPhraseStartOffset, fragCharSize)) {
                wpil.add(head)
            }
            while (idx < phrases.size) {
                val next = phrases[idx]
                if (next.endOffset <= spanEnd) {
                    currentPhraseEndOffset = next.endOffset
                    idx++
                    if (acceptPhrase(next, currentPhraseEndOffset - currentPhraseStartOffset, fragCharSize)) {
                        wpil.add(next)
                    }
                } else {
                    break
                }
            }
            if (wpil.isEmpty()) continue

            val matchLen = currentPhraseEndOffset - currentPhraseStartOffset
            val newMargin = maxOf(0, (fragCharSize - matchLen) / 2)
            spanStart = currentPhraseStartOffset - newMargin
            if (spanStart < startOffset) {
                spanStart = startOffset
            }
            spanEnd = spanStart + maxOf(matchLen, fragCharSize)
            startOffset = spanEnd
            fieldFragList.add(spanStart, spanEnd, wpil)
        }
        return fieldFragList
    }

    /** Predicate controlling whether [info] should be included in the current fragment window. */
    protected open fun acceptPhrase(
        info: FieldPhraseList.WeightedPhraseInfo,
        matchLength: Int,
        fragCharSize: Int,
    ): Boolean = info.termsOffsets.size <= 1 || matchLength <= fragCharSize

    public companion object {
        /** Default context margin around match starts (`6`). */
        public const val MARGIN_DEFAULT: Int = 6

        /** Multiplier computing minimum allowed fragment character size from [margin] (`3`). */
        public const val MIN_FRAG_CHAR_SIZE_FACTOR: Int = 3
    }
}

/** [FragListBuilder] producing [SimpleFieldFragList] windows, matching Lucene's `SimpleFragListBuilder`. */
public class SimpleFragListBuilder(
    margin: Int = MARGIN_DEFAULT,
) : BaseFragListBuilder(margin) {
    override fun createFieldFragList(fieldPhraseList: FieldPhraseList, fragCharSize: Int): FieldFragList =
        createFieldFragList(fieldPhraseList, SimpleFieldFragList(fragCharSize), fragCharSize)
}

/** [FragListBuilder] producing [WeightedFieldFragList] windows, matching Lucene's `WeightedFragListBuilder`. */
public class WeightedFragListBuilder(
    margin: Int = MARGIN_DEFAULT,
) : BaseFragListBuilder(margin) {
    override fun createFieldFragList(fieldPhraseList: FieldPhraseList, fragCharSize: Int): FieldFragList =
        createFieldFragList(fieldPhraseList, WeightedFieldFragList(fragCharSize), fragCharSize)
}

/** [FragListBuilder] returning a single full-field fragment window, matching Lucene's `SingleFragListBuilder`. */
public class SingleFragListBuilder : FragListBuilder {
    override fun createFieldFragList(fieldPhraseList: FieldPhraseList, fragCharSize: Int): FieldFragList {
        val ffl = SimpleFieldFragList(fragCharSize)
        if (fieldPhraseList.phraseList.isNotEmpty()) {
            ffl.add(0, Int.MAX_VALUE, fieldPhraseList.phraseList.toList())
        }
        return ffl
    }
}

/** Finds natural fragment start/end boundaries, matching Apache Lucene's `BoundaryScanner`. */
public interface BoundaryScanner {
    /** Scans backward from [start] in [buffer] to locate a fragment start boundary. */
    public fun findStartOffset(buffer: StringBuilder, start: Int): Int

    /** Scans forward from [start] in [buffer] to locate a fragment end boundary. */
    public fun findEndOffset(buffer: StringBuilder, start: Int): Int
}

/**
 * [BoundaryScanner] snapping fragment borders to nearby delimiter characters within [maxScan],
 * matching Apache Lucene's `SimpleBoundaryScanner`.
 */
public class SimpleBoundaryScanner(
    public val maxScan: Int = DEFAULT_MAX_SCAN,
    boundaryChars: CharArray = DEFAULT_BOUNDARY_CHARS,
) : BoundaryScanner {
    private val boundaryCharSet: Set<Char> = boundaryChars.toHashSet()

    public constructor(boundaryChars: Set<Char>, maxScan: Int = DEFAULT_MAX_SCAN) : this(
        maxScan = maxScan,
        boundaryChars = boundaryChars.toCharArray(),
    )

    override fun findStartOffset(buffer: StringBuilder, start: Int): Int {
        if (start > buffer.length || start < 1) return start
        var offset = start
        var count = maxScan
        while (offset > 0 && count > 0) {
            if (buffer[offset - 1] in boundaryCharSet) return offset
            offset--
            count--
        }
        if (offset == 0) return 0
        return start
    }

    override fun findEndOffset(buffer: StringBuilder, start: Int): Int {
        if (start > buffer.length || start < 0) return start
        var offset = start
        var count = maxScan
        while (offset < buffer.length && count > 0) {
            if (buffer[offset] in boundaryCharSet) return offset
            offset++
            count--
        }
        return start
    }

    public companion object {
        /** Default maximum scan window (`20`). */
        public const val DEFAULT_MAX_SCAN: Int = 20

        /** Default boundary delimiter characters. */
        public val DEFAULT_BOUNDARY_CHARS: CharArray = charArrayOf('.', ',', '!', '?', ' ', '\t', '\n')
    }
}

/**
 * [BoundaryScanner] backed by Kucene's pure-Kotlin [BreakIterator], matching Apache Lucene's
 * `BreakIteratorBoundaryScanner`.
 */
public class BreakIteratorBoundaryScanner(
    private val breakIterator: BreakIterator,
) : BoundaryScanner {
    override fun findStartOffset(buffer: StringBuilder, start: Int): Int {
        if (start > buffer.length || start < 1) return start
        breakIterator.setText(buffer.substring(0, start))
        breakIterator.last()
        val prev = breakIterator.previous()
        return if (prev == BreakIterator.DONE) 0 else prev
    }

    override fun findEndOffset(buffer: StringBuilder, start: Int): Int {
        if (start > buffer.length || start < 0) return start
        breakIterator.setText(buffer.substring(start))
        val next = breakIterator.next()
        return if (next == BreakIterator.DONE) start else next + start
    }
}

/** Renders [FieldFragList] snippets into highlighted strings, matching Lucene's `FragmentsBuilder`. */
public interface FragmentsBuilder {
    /** Creates the single top-ranked fragment string, or `null` when unavailable. */
    public fun createFragment(
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fieldFragList: FieldFragList,
    ): String?

    /** Creates up to [maxNumFragments] fragments, or `null` if [fieldName] has no stored values. */
    public fun createFragments(
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fieldFragList: FieldFragList,
        maxNumFragments: Int,
    ): List<String>?

    /** Creates a single fragment using custom [preTags], [postTags], and [encoder]. */
    public fun createFragment(
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fieldFragList: FieldFragList,
        preTags: Array<String>,
        postTags: Array<String>,
        encoder: Encoder,
    ): String?

    /** Creates up to [maxNumFragments] fragments using custom [preTags], [postTags], and [encoder]. */
    public fun createFragments(
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fieldFragList: FieldFragList,
        maxNumFragments: Int,
        preTags: Array<String>,
        postTags: Array<String>,
        encoder: Encoder,
    ): List<String>?
}

/**
 * Base snippet builder applying boundary scanning, multi-valued field joining, optional discrete
 * multi-value splitting, tag cycling, and encoding, matching Apache Lucene's `BaseFragmentsBuilder`.
 */
public abstract class BaseFragmentsBuilder(
    protected val preTags: Array<String> = DEFAULT_PRE_TAGS,
    protected val postTags: Array<String> = DEFAULT_POST_TAGS,
    protected val boundaryScanner: BoundaryScanner = SimpleBoundaryScanner(),
) : FragmentsBuilder {
    /** Separator inserted between multiple stored values of the same field (default `' '`). */
    public var multiValuedSeparator: Char = ' '

    /** When `true`, fragments will not span across distinct stored values of a multi-valued field. */
    public var discreteMultiValueHighlighting: Boolean = false

    public constructor(boundaryScanner: BoundaryScanner) : this(
        preTags = DEFAULT_PRE_TAGS,
        postTags = DEFAULT_POST_TAGS,
        boundaryScanner = boundaryScanner,
    )

    /** Orders or transforms candidate [FieldFragList.WeightedFragInfo] entries prior to rendering. */
    public abstract fun getWeightedFragInfoList(
        src: List<FieldFragList.WeightedFragInfo>,
    ): List<FieldFragList.WeightedFragInfo>

    override fun createFragment(
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fieldFragList: FieldFragList,
    ): String? = createFragment(reader, docId, fieldName, fieldFragList, preTags, postTags, DEFAULT_ENCODER)

    override fun createFragments(
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fieldFragList: FieldFragList,
        maxNumFragments: Int,
    ): List<String>? = createFragments(
        reader,
        docId,
        fieldName,
        fieldFragList,
        maxNumFragments,
        preTags,
        postTags,
        DEFAULT_ENCODER,
    )

    override fun createFragment(
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fieldFragList: FieldFragList,
        preTags: Array<String>,
        postTags: Array<String>,
        encoder: Encoder,
    ): String? {
        val fragments = createFragments(reader, docId, fieldName, fieldFragList, 1, preTags, postTags, encoder)
        return if (fragments.isNullOrEmpty()) null else fragments[0]
    }

    override fun createFragments(
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fieldFragList: FieldFragList,
        maxNumFragments: Int,
        preTags: Array<String>,
        postTags: Array<String>,
        encoder: Encoder,
    ): List<String>? {
        require(maxNumFragments >= 0) {
            "maxNumFragments($maxNumFragments) must be non-negative."
        }
        val values = readStoredFieldValues(reader, docId, fieldName)
        if (values.isEmpty()) return null

        var fragInfos: List<FieldFragList.WeightedFragInfo> = fieldFragList.fragInfos
        if (discreteMultiValueHighlighting && values.size > 1) {
            fragInfos = discreteMultiValueHighlighting(fragInfos, values)
        }
        fragInfos = getWeightedFragInfoList(fragInfos)

        val limitFragments = minOf(maxNumFragments, fragInfos.size)
        val fragments = ArrayList<String>(limitFragments)
        val buffer = StringBuilder()
        val nextValueIndex = intArrayOf(0)
        for (n in 0 until limitFragments) {
            fragments.add(makeFragment(buffer, nextValueIndex, values, fragInfos[n], preTags, postTags, encoder))
        }
        return fragments
    }

    protected fun makeFragment(
        buffer: StringBuilder,
        index: IntArray,
        values: List<String>,
        fragInfo: FieldFragList.WeightedFragInfo,
        preTags: Array<String>,
        postTags: Array<String>,
        encoder: Encoder,
    ): String {
        val modifiedStartOffset = intArrayOf(fragInfo.startOffset)
        val src = getFragmentSourceMSO(buffer, index, values, fragInfo.startOffset, fragInfo.endOffset, modifiedStartOffset)
        val fragment = StringBuilder()
        var srcIndex = 0
        val base = modifiedStartOffset[0]
        for (subInfo in fragInfo.subInfos) {
            for (to in subInfo.termsOffsets) {
                val relStart = (to.startOffset - base).coerceIn(srcIndex, src.length)
                val relEnd = (to.endOffset - base).coerceIn(relStart, src.length)
                fragment
                    .append(encoder.encodeText(src.substring(srcIndex, relStart)))
                    .append(getPreTag(preTags, subInfo.seqnum))
                    .append(encoder.encodeText(src.substring(relStart, relEnd)))
                    .append(getPostTag(postTags, subInfo.seqnum))
                srcIndex = relEnd
            }
        }
        fragment.append(encoder.encodeText(src.substring(srcIndex)))
        return fragment.toString()
    }

    protected fun getFragmentSourceMSO(
        buffer: StringBuilder,
        index: IntArray,
        values: List<String>,
        startOffset: Int,
        endOffset: Int,
        modifiedStartOffset: IntArray,
    ): String {
        while (buffer.length < endOffset && index[0] < values.size) {
            buffer.append(values[index[0]++])
            buffer.append(multiValuedSeparator)
        }
        var bufferLength = buffer.length
        if (bufferLength > 0) {
            bufferLength--
        }
        val eo = if (bufferLength < endOffset) bufferLength else boundaryScanner.findEndOffset(buffer, endOffset)
        modifiedStartOffset[0] = boundaryScanner.findStartOffset(buffer, startOffset)
        if (eo <= modifiedStartOffset[0]) return ""
        return buffer.substring(modifiedStartOffset[0], eo)
    }

    protected fun discreteMultiValueHighlighting(
        fragInfos: List<FieldFragList.WeightedFragInfo>,
        values: List<String>,
    ): List<FieldFragList.WeightedFragInfo> {
        val result = ArrayList<FieldFragList.WeightedFragInfo>()
        // Copy mutable subInfo/toffs state so repeated discrete splitting stays idempotent
        val working = fragInfos.map { fi ->
            FieldFragList.WeightedFragInfo(
                fi.startOffset,
                fi.endOffset,
                fi.subInfos.mapTo(ArrayList()) { si ->
                    FieldFragList.WeightedFragInfo.SubInfo(
                        si.text,
                        si.termsOffsets.mapTo(ArrayList()) { to ->
                            FieldPhraseList.WeightedPhraseInfo.Toffs(to.startOffset, to.endOffset)
                        },
                        si.seqnum,
                        si.boost,
                    )
                },
                fi.totalBoost,
            )
        }

        for (fragInfo in working) {
            var fieldStart: Int
            var fieldEnd = 0
            for (value in values) {
                if (value.isEmpty()) {
                    fieldEnd++
                    continue
                }
                fieldStart = fieldEnd
                fieldEnd += value.length + 1

                if (fragInfo.startOffset in fieldStart..fieldEnd &&
                    fragInfo.endOffset in fieldStart..fieldEnd
                ) {
                    result.add(fragInfo)
                    break
                }
                if (fragInfo.subInfos.isEmpty()) break

                val firstToffs = fragInfo.subInfos[0].termsOffsets.firstOrNull() ?: break
                if (fragInfo.startOffset >= fieldEnd || firstToffs.startOffset >= fieldEnd) {
                    continue
                }

                val fragStart = if (fragInfo.startOffset in (fieldStart + 1) until fieldEnd) fragInfo.startOffset else fieldStart
                val fragEnd = if (fragInfo.endOffset in (fieldStart + 1) until fieldEnd) fragInfo.endOffset else fieldEnd

                val newSubInfos = ArrayList<FieldFragList.WeightedFragInfo.SubInfo>()
                var boost = 0f
                val subIt = fragInfo.subInfos.iterator()
                while (subIt.hasNext()) {
                    val subInfo = subIt.next()
                    val toffsList = ArrayList<FieldPhraseList.WeightedPhraseInfo.Toffs>()
                    val toIt = subInfo.termsOffsets.iterator()
                    while (toIt.hasNext()) {
                        val toffs = toIt.next()
                        if (toffs.startOffset >= fieldEnd) break
                        val startsAfterField = toffs.startOffset >= fieldStart
                        val endsBeforeField = toffs.endOffset < fieldEnd
                        when {
                            startsAfterField && endsBeforeField -> {
                                toffsList.add(toffs)
                                toIt.remove()
                            }
                            startsAfterField -> {
                                toffsList.add(FieldPhraseList.WeightedPhraseInfo.Toffs(toffs.startOffset, fieldEnd - 1))
                            }
                            endsBeforeField -> {
                                toffsList.add(FieldPhraseList.WeightedPhraseInfo.Toffs(fieldStart, toffs.endOffset))
                                toIt.remove()
                            }
                            else -> {
                                toffsList.add(FieldPhraseList.WeightedPhraseInfo.Toffs(fieldStart, fieldEnd - 1))
                            }
                        }
                    }
                    if (toffsList.isNotEmpty()) {
                        newSubInfos.add(
                            FieldFragList.WeightedFragInfo.SubInfo(subInfo.text, toffsList, subInfo.seqnum, subInfo.boost),
                        )
                        boost += subInfo.boost
                    }
                    if (subInfo.termsOffsets.isEmpty()) {
                        subIt.remove()
                    }
                }
                if (newSubInfos.isNotEmpty()) {
                    result.add(FieldFragList.WeightedFragInfo(fragStart, fragEnd, newSubInfos, boost))
                }
            }
        }

        result.sortWith { a, b -> a.startOffset - b.startOffset }
        return result
    }

    protected fun getPreTag(num: Int): String = getPreTag(preTags, num)
    protected fun getPostTag(num: Int): String = getPostTag(postTags, num)
    protected fun getPreTag(tags: Array<String>, num: Int): String = tags[num % tags.size]
    protected fun getPostTag(tags: Array<String>, num: Int): String = tags[num % tags.size]

    public companion object {
        private val DEFAULT_ENCODER: Encoder = DefaultEncoder()
        internal val DEFAULT_PRE_TAGS: Array<String> = arrayOf("<b>")
        internal val DEFAULT_POST_TAGS: Array<String> = arrayOf("</b>")

        /** Lucene's 20-color palette for distinguishing distinct query terms/phrases. */
        public val COLORED_PRE_TAGS: Array<String> = arrayOf(
            "<b style=\"background:yellow\">",
            "<b style=\"background:lawngreen\">",
            "<b style=\"background:aquamarine\">",
            "<b style=\"background:magenta\">",
            "<b style=\"background:palegreen\">",
            "<b style=\"background:coral\">",
            "<b style=\"background:wheat\">",
            "<b style=\"background:khaki\">",
            "<b style=\"background:lime\">",
            "<b style=\"background:deepskyblue\">",
            "<b style=\"background:deeppink\">",
            "<b style=\"background:salmon\">",
            "<b style=\"background:peachpuff\">",
            "<b style=\"background:violet\">",
            "<b style=\"background:mediumpurple\">",
            "<b style=\"background:palegoldenrod\">",
            "<b style=\"background:darkkhaki\">",
            "<b style=\"background:springgreen\">",
            "<b style=\"background:turquoise\">",
            "<b style=\"background:powderblue\">",
        )

        /** Matching closing tag for [COLORED_PRE_TAGS]. */
        public val COLORED_POST_TAGS: Array<String> = arrayOf("</b>")
    }
}

/**
 * [FragmentsBuilder] preserving document offset order, matching Lucene's `SimpleFragmentsBuilder`.
 */
public class SimpleFragmentsBuilder : BaseFragmentsBuilder {
    public constructor() : super()
    public constructor(preTags: Array<String>, postTags: Array<String>) : super(preTags, postTags)
    public constructor(boundaryScanner: BoundaryScanner) : super(boundaryScanner)
    public constructor(
        preTags: Array<String>,
        postTags: Array<String>,
        boundaryScanner: BoundaryScanner,
    ) : super(preTags, postTags, boundaryScanner)

    override fun getWeightedFragInfoList(
        src: List<FieldFragList.WeightedFragInfo>,
    ): List<FieldFragList.WeightedFragInfo> = src
}

/**
 * [FragmentsBuilder] ordering fragments by descending total boost, tie-breaking by ascending
 * [FieldFragList.WeightedFragInfo.startOffset], matching Lucene's `ScoreOrderFragmentsBuilder`.
 */
public class ScoreOrderFragmentsBuilder : BaseFragmentsBuilder {
    public constructor() : super()
    public constructor(preTags: Array<String>, postTags: Array<String>) : super(preTags, postTags)
    public constructor(boundaryScanner: BoundaryScanner) : super(boundaryScanner)
    public constructor(
        preTags: Array<String>,
        postTags: Array<String>,
        boundaryScanner: BoundaryScanner,
    ) : super(preTags, postTags, boundaryScanner)

    override fun getWeightedFragInfoList(
        src: List<FieldFragList.WeightedFragInfo>,
    ): List<FieldFragList.WeightedFragInfo> = src.sortedWith(ScoreComparator())

    /** Comparator ordering [FieldFragList.WeightedFragInfo] by boost descending, then startOffset ascending. */
    public class ScoreComparator : Comparator<FieldFragList.WeightedFragInfo> {
        override fun compare(
            a: FieldFragList.WeightedFragInfo,
            b: FieldFragList.WeightedFragInfo,
        ): Int = when {
            a.totalBoost > b.totalBoost -> -1
            a.totalBoost < b.totalBoost -> 1
            a.startOffset < b.startOffset -> -1
            a.startOffset > b.startOffset -> 1
            else -> 0
        }
    }

    public companion object {
        private val SCORE_COMPARATOR: Comparator<FieldFragList.WeightedFragInfo> = ScoreComparator()
    }
}

/**
 * Highlighter building phrase-aware, scored snippets with configurable fragment sizing,
 * boundary snapping, multi-field merging, and custom tags/encoding, matching Apache Lucene's
 * `FastVectorHighlighter`.
 *
 * When highlighting against any [IndexReader], token positions and offsets are computed on demand
 * from stored field values using [analyzer].
 */
public class FastVectorHighlighter(
    public val phraseHighlight: Boolean = DEFAULT_PHRASE_HIGHLIGHT,
    public val fieldMatch: Boolean = DEFAULT_FIELD_MATCH,
    private val fragListBuilder: FragListBuilder = SimpleFragListBuilder(),
    private val fragmentsBuilder: FragmentsBuilder = ScoreOrderFragmentsBuilder(),
    private val analyzer: Analyzer = StandardAnalyzer,
) {
    /** Maximum number of phrases considered per document/field (defaults to [Int.MAX_VALUE]). */
    public var phraseLimit: Int = Int.MAX_VALUE

    /** Builds a [FieldQuery] for [query], optionally rewriting multi-term queries against [reader]. */
    public fun getFieldQuery(query: Query, reader: IndexReader? = null): FieldQuery =
        FieldQuery(query, reader, phraseHighlight, fieldMatch)

    /** Returns the highest-scoring fragment for [fieldName] in global [docId], or `null`. */
    public fun getBestFragment(
        fieldQuery: FieldQuery,
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fragCharSize: Int,
    ): String? {
        val fieldFragList = getFieldFragList(fragListBuilder, fieldQuery, reader, docId, fieldName, fragCharSize)
        return fragmentsBuilder.createFragment(reader, docId, fieldName, fieldFragList)
    }

    /** Returns up to [maxNumFragments] fragments for [fieldName] in global [docId], or `null`. */
    public fun getBestFragments(
        fieldQuery: FieldQuery,
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fragCharSize: Int,
        maxNumFragments: Int,
    ): List<String>? {
        val fieldFragList = getFieldFragList(fragListBuilder, fieldQuery, reader, docId, fieldName, fragCharSize)
        return fragmentsBuilder.createFragments(reader, docId, fieldName, fieldFragList, maxNumFragments)
    }

    /**
     * Returns up to [maxNumFragments] fragments with explicit [fragListBuilder], [fragmentsBuilder],
     * [preTags], [postTags], and [encoder].
     */
    public fun getBestFragments(
        fieldQuery: FieldQuery,
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fragCharSize: Int,
        maxNumFragments: Int,
        fragListBuilder: FragListBuilder,
        fragmentsBuilder: FragmentsBuilder,
        preTags: Array<String>,
        postTags: Array<String>,
        encoder: Encoder,
    ): List<String>? {
        val fieldFragList = getFieldFragList(fragListBuilder, fieldQuery, reader, docId, fieldName, fragCharSize)
        return fragmentsBuilder.createFragments(
            reader,
            docId,
            fieldName,
            fieldFragList,
            maxNumFragments,
            preTags,
            postTags,
            encoder,
        )
    }

    /**
     * Returns the single best highlighted fragment for [fieldName] using explicit builders, tags,
     * and [encoder], matching Apache Lucene's 10-argument `FastVectorHighlighter.getBestFragment`.
     */
    public fun getBestFragment(
        fieldQuery: FieldQuery,
        reader: IndexReader,
        docId: Int,
        fieldName: String,
        fragCharSize: Int,
        fragListBuilder: FragListBuilder,
        fragmentsBuilder: FragmentsBuilder,
        preTags: Array<String>,
        postTags: Array<String>,
        encoder: Encoder,
    ): String? {
        val fieldFragList = getFieldFragList(fragListBuilder, fieldQuery, reader, docId, fieldName, fragCharSize)
        return fragmentsBuilder.createFragment(reader, docId, fieldName, fieldFragList, preTags, postTags, encoder)
    }

    /**
     * Returns up to [maxNumFragments] fragments scanning [matchedFields] for matches and rendering
     * snippets from [storedField].
     */
    public fun getBestFragments(
        fieldQuery: FieldQuery,
        reader: IndexReader,
        docId: Int,
        storedField: String,
        matchedFields: Set<String>,
        fragCharSize: Int,
        maxNumFragments: Int,
        fragListBuilder: FragListBuilder = this.fragListBuilder,
        fragmentsBuilder: FragmentsBuilder = this.fragmentsBuilder,
        preTags: Array<String> = BaseFragmentsBuilder.DEFAULT_PRE_TAGS,
        postTags: Array<String> = BaseFragmentsBuilder.DEFAULT_POST_TAGS,
        encoder: Encoder = DefaultEncoder(),
    ): List<String>? {
        val fieldFragList = getFieldFragList(fragListBuilder, fieldQuery, reader, docId, matchedFields, fragCharSize)
        return fragmentsBuilder.createFragments(
            reader,
            docId,
            storedField,
            fieldFragList,
            maxNumFragments,
            preTags,
            postTags,
            encoder,
        )
    }

    private fun getFieldFragList(
        builder: FragListBuilder,
        fieldQuery: FieldQuery,
        reader: IndexReader,
        docId: Int,
        matchedField: String,
        fragCharSize: Int,
    ): FieldFragList {
        val stack = FieldTermStack(reader, docId, matchedField, fieldQuery, analyzer)
        val phraseList = FieldPhraseList(stack, fieldQuery, phraseLimit)
        return builder.createFieldFragList(phraseList, fragCharSize)
    }

    private fun getFieldFragList(
        builder: FragListBuilder,
        fieldQuery: FieldQuery,
        reader: IndexReader,
        docId: Int,
        matchedFields: Set<String>,
        fragCharSize: Int,
    ): FieldFragList {
        require(matchedFields.isNotEmpty()) { "matchedFields must contain at least one field name." }
        val toMerge = matchedFields.map { field ->
            val stack = FieldTermStack(reader, docId, field, fieldQuery, analyzer)
            FieldPhraseList(stack, fieldQuery, phraseLimit)
        }
        return builder.createFieldFragList(FieldPhraseList(toMerge), fragCharSize)
    }

    public companion object {
        /** Default setting for preserving phrase structure (`true`). */
        public const val DEFAULT_PHRASE_HIGHLIGHT: Boolean = true

        /** Default setting for restricting highlighting to matching fields (`true`). */
        public const val DEFAULT_FIELD_MATCH: Boolean = true
    }
}

private fun readStoredFieldValues(reader: IndexReader, docId: Int, fieldName: String): List<String> {
    if (docId < 0 || docId >= reader.maxDoc) return emptyList()
    for (ctx in reader.leaves()) {
        val localDoc = docId - ctx.docBase
        if (localDoc in 0 until ctx.reader.maxDoc) {
            return ctx.reader.storedFields().document(localDoc).getValues(fieldName)
        }
    }
    return emptyList()
}
