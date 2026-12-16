package com.oddlyclever.kucene.store.index

/** Unsigned lexicographic comparison of two byte arrays, as Lucene orders `BytesRef`. */
internal fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
    val n = minOf(a.size, b.size)
    for (i in 0 until n) {
        val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
        if (d != 0) return d
    }
    return a.size - b.size
}

/** Lucene's `lookupTerm` binary search over [count] ordinals read by [lookup]. */
internal fun binarySearchOrds(key: ByteArray, count: Int, lookup: (Int) -> ByteArray): Int {
    var low = 0
    var high = count - 1
    while (low <= high) {
        val mid = (low + high) ushr 1
        val cmp = compareUnsignedBytes(lookup(mid), key)
        when {
            cmp < 0 -> low = mid + 1
            cmp > 0 -> high = mid - 1
            else -> return mid
        }
    }
    return -(low + 1)
}

/** A [TermsEnum] over an ordinal dictionary of [count] values read by [lookup]; it has no postings. */
internal class OrdinalTermsEnum(private val count: Int, private val lookup: (Int) -> ByteArray) : TermsEnum() {
    private var ord = -1
    private var current: ByteArray? = null

    /** The ordinal of the current term, like Lucene's `TermsEnum.ord`. */
    override fun ord(): Long = ord.toLong()

    override fun next(): String? {
        if (ord + 1 >= count) {
            ord = count
            current = null
            return null
        }
        ord++
        current = lookup(ord)
        return current!!.decodeToString()
    }

    override fun seekCeil(term: String): SeekStatus {
        val r = binarySearchOrds(term.encodeToByteArray(), count, lookup)
        return if (r >= 0) {
            ord = r
            current = lookup(r)
            SeekStatus.FOUND
        } else {
            val ins = -r - 1
            if (ins >= count) {
                ord = count
                current = null
                SeekStatus.END
            } else {
                ord = ins
                current = lookup(ins)
                SeekStatus.NOT_FOUND
            }
        }
    }

    override fun term(): String = checkNotNull(current) { "unpositioned" }.decodeToString()

    override fun termBytes(): ByteArray = checkNotNull(current) { "unpositioned" }.copyOf()

    override fun docFreq(): Int = throw UnsupportedOperationException("doc values dictionaries have no statistics")

    override fun totalTermFreq(): Long = throw UnsupportedOperationException("doc values dictionaries have no statistics")

    override fun postings(flags: Int): PostingsEnum = throw UnsupportedOperationException("doc values dictionaries have no postings")
}

/** The sorted distinct values of [values], in unsigned UTF-8 order, as Lucene orders a doc-values dictionary. */
internal fun ordinalDictionary(values: Iterable<String>): List<ByteArray> =
    values.toSet().map { it.encodeToByteArray() }.sortedWith(::compareUnsignedBytes)

/**
 * [SortedDocValues] over ascending [docs] and their [values], with ordinals ranked in unsigned UTF-8 order as a
 * Lucene segment's dictionary ranks them. For readers that hold their values in memory.
 */
public open class ArraySortedDocValues(
    private val docs: IntArray,
    values: List<String>,
) : SortedDocValues() {
    private val dictionary = ordinalDictionary(values)
    private val ords: IntArray = run {
        val index = HashMap<String, Int>()
        dictionary.forEachIndexed { i, b -> index[b.decodeToString()] = i }
        IntArray(values.size) { index.getValue(values[it]) }
    }
    private var i = -1

    override fun docID(): Int = if (i < 0) -1 else if (i >= docs.size) NO_MORE_DOCS else docs[i]

    override fun nextDoc(): Int {
        if (i < docs.size) i++
        return docID()
    }

    override fun advance(target: Int): Int {
        while (docID() < target) nextDoc()
        return docID()
    }

    /** Positions on [target] by binary search, so it may also move backwards, as the in-memory readers allow. */
    override fun advanceExact(target: Int): Boolean {
        var lo = 0
        var hi = docs.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (docs[mid] < target) lo = mid + 1 else hi = mid
        }
        i = lo
        return lo < docs.size && docs[lo] == target
    }

    override fun cost(): Long = docs.size.toLong()

    override fun ordValue(): Int = ords[i]

    override fun lookupOrd(ord: Int): ByteArray = dictionary[ord].copyOf()

    override fun getValueCount(): Int = dictionary.size
}

/**
 * [SortedSetDocValues] over ascending [docs] and each one's [values], with ordinals ranked in unsigned UTF-8 order
 * as a Lucene segment's dictionary ranks them. For readers that hold their values in memory.
 */
public open class ArraySortedSetDocValues(
    private val docs: IntArray,
    values: List<Collection<String>>,
) : SortedSetDocValues() {
    private val dictionary = ordinalDictionary(values.flatten())
    private val ords: List<LongArray> = run {
        val index = HashMap<String, Long>()
        dictionary.forEachIndexed { i, b -> index[b.decodeToString()] = i.toLong() }
        values.map { vs -> vs.map { index.getValue(it) }.distinct().sorted().toLongArray() }
    }
    private var i = -1
    private var next = 0

    override fun docID(): Int = if (i < 0) -1 else if (i >= docs.size) NO_MORE_DOCS else docs[i]

    override fun nextDoc(): Int {
        if (i < docs.size) i++
        next = 0
        return docID()
    }

    override fun advance(target: Int): Int {
        while (docID() < target) nextDoc()
        return docID()
    }

    /** Positions on [target] by binary search, so it may also move backwards, as the in-memory readers allow. */
    override fun advanceExact(target: Int): Boolean {
        var lo = 0
        var hi = docs.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (docs[mid] < target) lo = mid + 1 else hi = mid
        }
        i = lo
        next = 0
        return lo < docs.size && docs[lo] == target
    }

    override fun cost(): Long = docs.size.toLong()

    override fun docValueCount(): Int = ords[i].size

    override fun nextOrd(): Long = ords[i][next++]

    override fun lookupOrd(ord: Long): ByteArray = dictionary[ord.toInt()].copyOf()

    override fun getValueCount(): Long = dictionary.size.toLong()
}

/**
 * Maps each segment's doc-values ordinals to global ordinals over the union of the segments' dictionaries, like
 * Lucene's `OrdinalMap`: the global dictionary is the sorted distinct values of all segments.
 */
public class OrdinalMap private constructor(
    private val globalValues: List<ByteArray>,
    private val segmentToGlobal: List<LongArray>,
    private val firstSegment: IntArray,
    private val firstSegmentOrd: LongArray,
) {
    /** The number of global ordinals, like Lucene's `OrdinalMap.getValueCount`. */
    public fun getValueCount(): Long = globalValues.size.toLong()

    /** Segment [segmentIndex]'s ordinals mapped to global ordinals, like Lucene's `OrdinalMap.getGlobalOrds`. */
    public fun getGlobalOrds(segmentIndex: Int): LongArray = segmentToGlobal[segmentIndex]

    /** The first segment holding [globalOrd], like Lucene's `OrdinalMap.getFirstSegmentNumber`. */
    public fun getFirstSegmentNumber(globalOrd: Long): Int = firstSegment[globalOrd.toInt()]

    /** [globalOrd]'s ordinal in its first segment, like Lucene's `OrdinalMap.getFirstSegmentOrd`. */
    public fun getFirstSegmentOrd(globalOrd: Long): Long = firstSegmentOrd[globalOrd.toInt()]

    /** The value with global ordinal [globalOrd]. */
    public fun lookupGlobalOrd(globalOrd: Long): ByteArray = globalValues[globalOrd.toInt()].copyOf()

    public companion object {
        /** Builds the map from each segment's [SortedDocValues], like Lucene's `OrdinalMap.build`. */
        public fun build(values: List<SortedDocValues>): OrdinalMap =
            fromDictionaries(values.map { dv -> List(dv.getValueCount()) { dv.lookupOrd(it) } })

        /** Builds the map from each segment's [SortedSetDocValues], like Lucene's `OrdinalMap.build`. */
        public fun buildForSets(values: List<SortedSetDocValues>): OrdinalMap =
            fromDictionaries(values.map { dv -> List(dv.getValueCount().toInt()) { dv.lookupOrd(it.toLong()) } })

        private fun fromDictionaries(dictionaries: List<List<ByteArray>>): OrdinalMap {
            val merged = ArrayList<ByteArray>()
            val firstSeg = ArrayList<Int>()
            val firstOrd = ArrayList<Long>()
            val maps = dictionaries.map { LongArray(it.size) }
            val pos = IntArray(dictionaries.size)
            while (true) {
                var min: ByteArray? = null
                for ((s, dict) in dictionaries.withIndex()) {
                    if (pos[s] < dict.size && (min == null || compareUnsignedBytes(dict[pos[s]], min) < 0)) min = dict[pos[s]]
                }
                if (min == null) break
                val global = merged.size.toLong()
                merged += min
                var first = true
                for ((s, dict) in dictionaries.withIndex()) {
                    if (pos[s] < dict.size && compareUnsignedBytes(dict[pos[s]], min) == 0) {
                        if (first) {
                            firstSeg += s
                            firstOrd += pos[s].toLong()
                            first = false
                        }
                        maps[s][pos[s]++] = global
                    }
                }
            }
            return OrdinalMap(merged, maps, firstSeg.toIntArray(), firstOrd.toLongArray())
        }
    }
}
