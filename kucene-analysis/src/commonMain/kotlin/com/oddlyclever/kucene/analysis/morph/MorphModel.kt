package com.oddlyclever.kucene.analysis.morph

/**
 * Token type reflecting the dictionary source of a morphologically analyzed token, matching Apache
 * Lucene's `org.apache.lucene.analysis.morph.TokenType`.
 */
public enum class MorphTokenType {
    /** Known words matched in the system dictionary. */
    KNOWN,

    /** Unknown words segmented heuristically by character category. */
    UNKNOWN,

    /** Known words matched in the user dictionary. */
    USER,
}

/**
 * Interface representing morphological attributes (left/right connection IDs and word cost) for
 * dictionary entries, matching Apache Lucene's `org.apache.lucene.analysis.morph.MorphData`.
 */
public interface MorphData {
    /** Returns the left context connection ID for [morphId]. */
    public fun getLeftId(morphId: Int): Int

    /** Returns the right context connection ID for [morphId]. */
    public fun getRightId(morphId: Int): Int

    /** Returns the word cost for [morphId]. */
    public fun getWordCost(morphId: Int): Int
}

/**
 * High-level dictionary contract for morphological analyzers, matching Apache Lucene's
 * `org.apache.lucene.analysis.morph.Dictionary`.
 */
public interface MorphDictionary<T : MorphData> {
    /** Returns the left connection ID of [morphId]. */
    public fun getLeftId(morphId: Int): Int = getMorphAttributes().getLeftId(morphId)

    /** Returns the right connection ID of [morphId]. */
    public fun getRightId(morphId: Int): Int = getMorphAttributes().getRightId(morphId)

    /** Returns the word cost of [morphId]. */
    public fun getWordCost(morphId: Int): Int = getMorphAttributes().getWordCost(morphId)

    /** Returns the backing [MorphData] attribute view for this dictionary. */
    public fun getMorphAttributes(): T
}

/**
 * Analyzed token with morphological metadata, matching Apache Lucene's
 * `org.apache.lucene.analysis.morph.Token`.
 */
public open class MorphToken(
    public val surfaceForm: CharArray,
    public val offset: Int,
    public val length: Int,
    public val startOffset: Int,
    public val endOffset: Int,
    public val type: MorphTokenType,
) {
    /** Position increment relative to the preceding emitted token (`1` by default). */
    public var positionIncrement: Int = 1

    /** Number of positions spanned by this token (`1` by default, >1 on N-best lattice graphs). */
    public var positionLength: Int = 1

    /** Returns the surface slice `[offset, offset + length)` as a [String]. */
    public fun surfaceFormString(): String = surfaceForm.concatToString(offset, offset + length)

    /** Returns the surface slice `[offset, offset + length)` as a [String]. */
    public fun getSurfaceFormString(): String = surfaceFormString()
}

/**
 * Bigram transition connection cost matrix indexed by `(forwardId, backwardId)`, matching Apache
 * Lucene's `org.apache.lucene.analysis.morph.ConnectionCosts`.
 */
public open class ConnectionCosts(
    public val forwardSize: Int,
    public val backwardSize: Int,
    private val costs: ShortArray,
) {
    init {
        require(forwardSize >= 0 && backwardSize >= 0) {
            "ConnectionCosts dimensions must be non-negative: $forwardSize x $backwardSize"
        }
        require(costs.size == forwardSize * backwardSize) {
            "Expected ${forwardSize * backwardSize} connection cost entries, got ${costs.size}"
        }
    }

    /** Returns the transition cost from right context ID [forwardId] to left context ID [backwardId]. */
    public open fun get(forwardId: Int, backwardId: Int): Int =
        costs[backwardId * forwardSize + forwardId].toInt()

    public companion object {
        /** Suffix conventionally used by serialized connection cost tables. */
        public const val FILENAME_SUFFIX: String = ".dat"

        /**
         * Builds a [ConnectionCosts] matrix of size [forwardSize] x [backwardSize] initialized to
         * [defaultCost] and populated via [configure].
         */
        public fun fromMatrix(
            forwardSize: Int,
            backwardSize: Int,
            defaultCost: Short = 0,
            configure: (set: (forwardId: Int, backwardId: Int, cost: Short) -> Unit) -> Unit = {},
        ): ConnectionCosts {
            val matrix = ShortArray(forwardSize * backwardSize) { defaultCost }
            configure { forwardId, backwardId, cost ->
                matrix[backwardId * forwardSize + forwardId] = cost
            }
            return ConnectionCosts(forwardSize, backwardSize, matrix)
        }
    }
}

/**
 * Character category table with per-class `invoke` and `group` unknown-word rules, matching Apache
 * Lucene's `org.apache.lucene.analysis.morph.CharacterDefinition`.
 */
public open class CharacterDefinition(
    protected val characterCategoryMap: ByteArray,
    private val invokeMap: BooleanArray,
    private val groupMap: BooleanArray,
) {
    /**
     * Callback resolving a character class name to its byte class ID, matching Apache Lucene's
     * `CharacterDefinition.LookupCharacterClass`.
     */
    public fun interface LookupCharacterClass {
        /** Returns the class ID associated with [characterClassName]. */
        public fun lookupCharacterClass(characterClassName: String): Byte
    }
    init {
        require(characterCategoryMap.size == 0x10000) {
            "characterCategoryMap must cover all 65536 BMP code units, got ${characterCategoryMap.size}"
        }
        require(invokeMap.size == groupMap.size) {
            "invokeMap (${invokeMap.size}) and groupMap (${groupMap.size}) must match in size"
        }
    }

    /** Number of character classes defined in this table. */
    public val classCount: Int
        get() = invokeMap.size

    /** Returns the category ID assigned to UTF-16 code unit [c]. */
    public open fun getCharacterClass(c: Char): Byte = characterCategoryMap[c.code]

    /** Returns `true` if unknown-word lookup should still be invoked when [c] has known matches. */
    public open fun isInvoke(c: Char): Boolean = invokeMap[characterCategoryMap[c.code].toInt() and 0xFF]

    /** Returns `true` if consecutive characters of [c]'s category should be grouped into one unknown token. */
    public open fun isGroup(c: Char): Boolean = groupMap[characterCategoryMap[c.code].toInt() and 0xFF]

    /** Mutable builder for pure-KMP [CharacterDefinition] instances. */
    public class Builder(
        private val classCount: Int,
        defaultClass: Byte = 0,
    ) {
        private val categoryMap = ByteArray(0x10000) { defaultClass }
        private val invokeMap = BooleanArray(classCount)
        private val groupMap = BooleanArray(classCount)

        init {
            require(classCount > 0 && classCount <= 128) {
                "classCount must be in 1..128, got $classCount"
            }
        }

        /** Assigns character category [category] to code unit [c]. */
        public fun setCategory(c: Char, category: Byte): Builder = apply {
            categoryMap[c.code] = category
        }

        /** Assigns character category [category] to inclusive code-unit range `[from, to]`. */
        public fun setRange(from: Char, to: Char, category: Byte): Builder = apply {
            require(from <= to) { "Invalid range: $from..$to" }
            for (code in from.code..to.code) {
                categoryMap[code] = category
            }
        }

        /** Sets unknown-word [invoke] and [group] flags for character [category]. */
        public fun setClassFlags(category: Byte, invoke: Boolean, group: Boolean): Builder = apply {
            val idx = category.toInt() and 0xFF
            require(idx < classCount) { "Category $idx out of bounds for classCount=$classCount" }
            invokeMap[idx] = invoke
            groupMap[idx] = group
        }

        /** Builds an immutable [CharacterDefinition]. */
        public fun build(): CharacterDefinition = CharacterDefinition(
            characterCategoryMap = categoryMap.copyOf(),
            invokeMap = invokeMap.copyOf(),
            groupMap = groupMap.copyOf(),
        )
    }

    public companion object {
        /** Suffix conventionally used by serialized character definition tables. */
        public const val FILENAME_SUFFIX: String = ".dat"
    }
}

/**
 * Prefix lookup strategy invoked by [Viterbi] to enumerate dictionary entries starting at a buffer
 * offset.
 */
public fun interface MorphPrefixMatcher {
    /**
     * Finds all dictionary surface forms matching prefixes of [text] starting at [startPos],
     * invoking [onMatch] with each exclusive `(endPos, wordIds)` pair.
     */
    public fun matchPrefixes(
        text: CharSequence,
        startPos: Int,
        onMatch: (endPos: Int, wordIds: IntArray) -> Unit,
    )
}

/**
 * Pure Kotlin Multiplatform in-memory morphological dictionary implementing [MorphDictionary] and
 * [MorphPrefixMatcher] over a character trie.
 */
public class InMemoryMorphDictionary private constructor(
    private val leftIds: IntArray,
    private val rightIds: IntArray,
    private val wordCosts: IntArray,
    private val features: Array<String>,
    private val surfaceMap: Map<String, IntArray>,
    private val root: TrieNode,
) : MorphDictionary<InMemoryMorphDictionary.EntryData>, MorphPrefixMatcher {
    private class TrieNode {
        val children: MutableMap<Char, TrieNode> = HashMap(2)
        var wordIds: IntArray? = null
    }

    /** Morphological attribute accessor backed by flat integer arrays for cache-friendly lookup. */
    public inner class EntryData internal constructor() : MorphData {
        override fun getLeftId(morphId: Int): Int = leftIds[morphId]
        override fun getRightId(morphId: Int): Int = rightIds[morphId]
        override fun getWordCost(morphId: Int): Int = wordCosts[morphId]
    }

    private val entryData: EntryData = EntryData()

    override fun getMorphAttributes(): EntryData = entryData

    /** Number of distinct lexicon entries (surface + tag/cost records) in this dictionary. */
    public val size: Int
        get() = leftIds.size

    /** Returns the optional feature/POS tag string associated with [morphId]. */
    public fun getFeature(morphId: Int): String = features[morphId]

    /** Returns all dictionary IDs registered for exact [surface] form, or empty array if absent. */
    public fun lookupWordIds(surface: String): IntArray = surfaceMap[surface] ?: EMPTY_INT_ARRAY

    internal fun hasPrefix(prefix: String): Boolean {
        var node = root
        for (ch in prefix) {
            node = node.children[ch] ?: return false
        }
        return true
    }

    override fun matchPrefixes(
        text: CharSequence,
        startPos: Int,
        onMatch: (endPos: Int, wordIds: IntArray) -> Unit,
    ) {
        var node = root
        for (idx in startPos until text.length) {
            node = node.children[text[idx]] ?: break
            val ids = node.wordIds
            if (ids != null) {
                onMatch(idx + 1, ids)
            }
        }
    }

    /** Mutable builder for [InMemoryMorphDictionary] supporting multiple homographs per surface. */
    public class Builder {
        private val entries = ArrayList<RawEntry>()

        private data class RawEntry(
            val surface: String,
            val leftId: Int,
            val rightId: Int,
            val wordCost: Int,
            val feature: String,
        )

        /** Adds an entry with [surface], context IDs [leftId]/[rightId], [wordCost], and [feature]. */
        public fun add(
            surface: String,
            leftId: Int,
            rightId: Int,
            wordCost: Int,
            feature: String = "",
        ): Builder = apply {
            require(surface.isNotEmpty()) { "Morph dictionary surface form must not be empty" }
            entries.add(RawEntry(surface, leftId, rightId, wordCost, feature))
        }

        /** Builds an immutable [InMemoryMorphDictionary]. */
        public fun build(): InMemoryMorphDictionary {
            val count = entries.size
            val leftIds = IntArray(count)
            val rightIds = IntArray(count)
            val wordCosts = IntArray(count)
            val features = Array(count) { "" }
            val bySurface = LinkedHashMap<String, MutableList<Int>>()
            val root = TrieNode()

            for (id in 0 until count) {
                val e = entries[id]
                leftIds[id] = e.leftId
                rightIds[id] = e.rightId
                wordCosts[id] = e.wordCost
                features[id] = e.feature
                bySurface.getOrPut(e.surface) { ArrayList(1) }.add(id)
            }

            val surfaceMap = LinkedHashMap<String, IntArray>(bySurface.size)
            for ((surface, ids) in bySurface) {
                val arr = ids.toIntArray()
                surfaceMap[surface] = arr
                var node = root
                for (ch in surface) {
                    node = node.children.getOrPut(ch) { TrieNode() }
                }
                node.wordIds = arr
            }
            return InMemoryMorphDictionary(leftIds, rightIds, wordCosts, features, surfaceMap, root)
        }
    }

    public companion object {
        private val EMPTY_INT_ARRAY = IntArray(0)
    }
}

/**
 * Pure-KMP FST wrapper with root-arc caching used by morphological analyzers, matching Apache
 * Lucene's `org.apache.lucene.analysis.morph.TokenInfoFST`.
 */
public open class TokenInfoFST(
    private val matcher: MorphPrefixMatcher,
    public val cacheCeiling: Int = 0x9FFF,
    public val cacheFloor: Int = 0,
) {
    /** Cursor reader state matching `FST.BytesReader` for pure-KMP arc traversal. */
    public class BytesReader(
        /** Mutable read cursor position. */
        public var position: Long = 0L,
    )

    /** Traversal arc state matching `FST.Arc<Long>`. */
    public class Arc(
        /** Accumulated surface prefix along the active FST path. */
        public var prefix: String = "",
        /** Output word IDs when [isFinal] is `true`. */
        public var output: IntArray? = null,
        /** Whether this arc terminates a complete dictionary entry. */
        public var isFinal: Boolean = false,
    ) {
        /** Copies state from [other] into this arc and returns `this`. */
        public fun copyFrom(other: Arc): Arc = apply {
            prefix = other.prefix
            output = other.output
            isFinal = other.isFinal
        }
    }

    init {
        require(cacheCeiling >= cacheFloor) {
            "cacheCeiling must be larger than cacheFloor; cacheCeiling=$cacheCeiling, cacheFloor=$cacheFloor"
        }
    }

    /** Initializes [arc] at the FST root and returns it. */
    public fun getFirstArc(arc: Arc): Arc = arc.apply {
        prefix = ""
        output = null
        isFinal = false
    }

    /** Returns a fresh [BytesReader] for stepping through this FST. */
    public fun getBytesReader(): BytesReader = BytesReader()

    /**
     * Advances from [follow] along character [ch] into [arc] (using [useCache] and [fstReader]),
     * returning `arc` on match or `null` when no transition exists.
     */
    @Suppress("UNUSED_PARAMETER")
    public fun findTargetArc(
        ch: Int,
        follow: Arc,
        arc: Arc,
        useCache: Boolean = true,
        fstReader: BytesReader = getBytesReader(),
    ): Arc? {
        if (ch < 0 || ch > 0xFFFF) return null
        val nextPrefix = follow.prefix + ch.toChar()
        if (matcher is InMemoryMorphDictionary) {
            if (!matcher.hasPrefix(nextPrefix)) return null
            val ids = matcher.lookupWordIds(nextPrefix)
            arc.prefix = nextPrefix
            arc.output = if (ids.isNotEmpty()) ids else null
            arc.isFinal = ids.isNotEmpty()
            return arc
        }
        var hit: IntArray? = null
        matcher.matchPrefixes(nextPrefix, 0) { endPos, wordIds ->
            if (endPos == nextPrefix.length) hit = wordIds
        }
        arc.prefix = nextPrefix
        arc.output = hit
        arc.isFinal = hit != null
        return if (hit != null) arc else null
    }

    /** Invokes [onMatch] for every prefix in [text] starting at [startPos]. */
    public fun matchPrefixes(
        text: CharSequence,
        startPos: Int,
        onMatch: (endPos: Int, wordIds: IntArray) -> Unit,
    ) {
        matcher.matchPrefixes(text, startPos, onMatch)
    }
}
