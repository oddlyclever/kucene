package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.RamUsageEstimator

/**
 * Single node in a Ternary Search Tree storing split character [splitchar], tree pointers
 * ([loKid], [eqKid], [hiKid]), optional completed [token], and associated [value], matching
 * Apache Lucene's `org.apache.lucene.search.suggest.tst.TernaryTreeNode`.
 */
public class TernaryTreeNode {
    /** Child storing characters strictly less than [splitchar]. */
    public var loKid: TernaryTreeNode? = null

    /** Child storing the next character in keys matching [splitchar]. */
    public var eqKid: TernaryTreeNode? = null

    /** Child storing characters strictly greater than [splitchar]. */
    public var hiKid: TernaryTreeNode? = null

    /** Split character stored at this node. */
    public var splitchar: Char = '\u0000'

    /** Complete token stored when this node marks the end of a key. */
    public var token: String? = null

    /** Arbitrary value payload associated with [token]. */
    public var value: Any? = null

    /** Typed convenience accessor mapping [value] to `Long?` for weighted lookup trees. */
    public var weight: Long?
        get() = (value as? Number)?.toLong()
        set(v) {
            value = v
        }

    /** Returns an approximate memory footprint in bytes for this subtree, matching Lucene's `TernaryTreeNode.sizeInBytes`. */
    public fun sizeInBytes(): Long {
        var mem = NODE_SHALLOW_BYTES
        loKid?.let { mem += it.sizeInBytes() }
        eqKid?.let { mem += it.sizeInBytes() }
        hiKid?.let { mem += it.sizeInBytes() }
        token?.let { tok ->
            mem += STRING_SHALLOW_BYTES +
                RamUsageEstimator.NUM_BYTES_ARRAY_HEADER +
                Char.SIZE_BYTES.toLong() * tok.length
        }
        if (value != null) {
            mem += VALUE_SHALLOW_BYTES
        }
        return mem
    }

    private companion object {
        private val NODE_SHALLOW_BYTES: Long = RamUsageEstimator.alignObjectSize(
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
                5L * RamUsageEstimator.NUM_BYTES_OBJECT_REF +
                Char.SIZE_BYTES,
        )
        private val STRING_SHALLOW_BYTES: Long = RamUsageEstimator.alignObjectSize(
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
                2L * RamUsageEstimator.NUM_BYTES_OBJECT_REF,
        )
        private val VALUE_SHALLOW_BYTES: Long = RamUsageEstimator.alignObjectSize(
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + Long.SIZE_BYTES,
        )
    }
}

/**
 * Ternary Search Trie builder and prefix-completion engine operating on [TernaryTreeNode]s,
 * matching Apache Lucene's `org.apache.lucene.search.suggest.tst.TSTAutocomplete`.
 */
public class TSTAutocomplete {
    /**
     * Inserts sorted [tokens] and parallel [vals] in middle-first recursive order into [root] over
     * inclusive bounds `[lo, hi]` so the resulting trie stays balanced.
     */
    public fun balancedTree(
        tokens: List<CharSequence>,
        vals: List<Any?>,
        lo: Int,
        hi: Int,
        root: TernaryTreeNode,
    ) {
        if (lo > hi) return
        val mid = (lo + hi) ushr 1
        insert(root, tokens[mid], vals[mid], 0)
        balancedTree(tokens, vals, lo, mid - 1, root)
        balancedTree(tokens, vals, mid + 1, hi, root)
    }

    /**
     * Array overload of [balancedTree] accepting sorted [tokens] and parallel [vals] arrays.
     */
    public fun balancedTree(
        tokens: Array<out CharSequence>,
        vals: Array<out Any?>,
        lo: Int,
        hi: Int,
        root: TernaryTreeNode,
    ) {
        if (lo > hi) return
        val mid = (lo + hi) ushr 1
        insert(root, tokens[mid], vals[mid], 0)
        balancedTree(tokens, vals, lo, mid - 1, root)
        balancedTree(tokens, vals, mid + 1, hi, root)
    }

    /**
     * Inserts key [s] with associated [value] starting at character index [x] into [currentNode],
     * returning the resulting node reference.
     */
    public fun insert(
        currentNode: TernaryTreeNode?,
        s: CharSequence?,
        value: Any?,
        x: Int,
    ): TernaryTreeNode? {
        if (s == null || s.length <= x) {
            return currentNode
        }
        var node = currentNode
        val ch = s[x]
        if (node == null) {
            node = TernaryTreeNode().apply { splitchar = ch }
            if (x < s.length - 1) {
                node.eqKid = insert(node.eqKid, s, value, x + 1)
            } else {
                node.token = s.toString()
                node.value = value
                return node
            }
        } else {
            when {
                node.splitchar > ch -> node.loKid = insert(node.loKid, s, value, x)
                node.splitchar == ch -> {
                    if (x < s.length - 1) {
                        node.eqKid = insert(node.eqKid, s, value, x + 1)
                    } else {
                        node.token = s.toString()
                        node.value = value
                        return node
                    }
                }
                else -> node.hiKid = insert(node.hiKid, s, value, x)
            }
        }
        return node
    }

    /**
     * Collects all [TernaryTreeNode] completions in [root] matching prefix [s] starting at index [x].
     */
    public fun prefixCompletion(
        root: TernaryTreeNode?,
        s: CharSequence,
        x: Int = 0,
    ): ArrayList<TernaryTreeNode> {
        val suggest = ArrayList<TernaryTreeNode>()
        if (root == null || x < 0 || x >= s.length) {
            return suggest
        }
        var p: TernaryTreeNode? = root
        var idx = x
        while (p != null) {
            val ch = s[idx]
            when {
                ch < p.splitchar -> p = p.loKid
                ch == p.splitchar -> {
                    if (idx == s.length - 1) break
                    idx++
                    p = p.eqKid
                }
                else -> p = p.hiKid
            }
        }
        if (p == null) return suggest
        if (p.eqKid == null && p.token == null) return suggest
        if (p.eqKid == null && p.token != null) {
            suggest.add(p)
            return suggest
        }
        if (p.token != null) {
            suggest.add(p)
        }
        val start = p.eqKid ?: return suggest
        val stack = ArrayList<TernaryTreeNode>()
        stack.add(start)
        while (stack.isNotEmpty()) {
            val top = stack.removeAt(stack.lastIndex)
            if (top.token != null) {
                suggest.add(top)
            }
            top.eqKid?.let { stack.add(it) }
            top.loKid?.let { stack.add(it) }
            top.hiKid?.let { stack.add(it) }
        }
        return suggest
    }
}

/**
 * Autocomplete suggester backed by a balanced Ternary Search Tree (TST), matching Apache Lucene's
 * `TSTLookup`, `TSTAutocomplete`, and `TernaryTreeNode`.
 *
 * Keys are balanced in UTF-16 code-unit order on [build]. Payloads and context filters are not
 * supported by this lookup implementation.
 */
public class TSTLookup {
    private val autocomplete: TSTAutocomplete = TSTAutocomplete()
    private var root: TernaryTreeNode = TernaryTreeNode()

    /** Number of entries indexed in the most recent [build] or [load]. */
    public var count: Long = 0L
        private set

    /**
     * Builds a balanced ternary search tree from [entries].
     *
     * @throws IllegalArgumentException if any entry specifies a payload or contexts.
     */
    public fun build(entries: Iterable<SuggestEntry>) {
        val list = entries.toList()
        for (entry in list) {
            require(entry.payload == null) { "this suggester doesn't support payloads" }
            require(entry.contexts.isEmpty()) { "this suggester doesn't support contexts" }
        }
        val sorted = list.sortedWith(compareBy<SuggestEntry> { it.term }.thenBy { it.weight })
        root = TernaryTreeNode()
        count = sorted.size.toLong()
        autocomplete.balancedTree(
            tokens = sorted.map { it.term },
            vals = sorted.map { it.weight },
            lo = 0,
            hi = sorted.lastIndex,
            root = root,
        )
    }

    /**
     * Inserts or updates [key] with [weight] directly in the tree, matching Lucene's `TSTLookup.add`.
     * Returns `true`.
     */
    public fun add(key: String, weight: Long): Boolean {
        autocomplete.insert(root, key, weight, 0)
        return true
    }

    /**
     * Returns the weight associated with exact [key], or `null` if [key] is empty or absent.
     */
    public fun get(key: String): Long? {
        if (key.isEmpty()) return null
        val list = prefixCompletion(key)
        for (node in list) {
            if (node.token == key) {
                return node.weight
            }
        }
        return null
    }

    /**
     * Looks up up to [num] prefix completions for [key].
     *
     * When [onlyMorePopular] is `true`, returns the top-[num] highest-weighted completions sorted by
     * descending weight (matching Lucene's `LookupPriorityQueue`); otherwise returns the first
     * [num] completions visited in TST depth-first traversal order.
     */
    public fun lookup(
        key: String,
        num: Int,
        onlyMorePopular: Boolean = false,
    ): List<LookupResult> {
        if (key.isEmpty() || num <= 0) return emptyList()
        val matches = prefixCompletion(key)
        if (matches.isEmpty()) return emptyList()
        val res = ArrayList<LookupResult>(minOf(num, matches.size))
        if (onlyMorePopular) {
            val pq = MinWeightQueue(num)
            for (ttn in matches) {
                val term = ttn.token ?: continue
                val w = ttn.weight ?: continue
                pq.insertWithOverflow(LookupResult(term, w))
            }
            res.addAll(pq.drainDescending())
        } else {
            val maxCnt = minOf(num, matches.size)
            for (i in 0 until maxCnt) {
                val ttn = matches[i]
                res.add(LookupResult(ttn.token!!, ttn.weight!!))
            }
        }
        return res
    }

    /**
     * Serializes the count and ternary tree nodes to [output] in Lucene's `TSTLookup` wire format.
     */
    public fun store(output: DataOutput): Boolean {
        output.writeVLong(count)
        writeRecursively(output, root)
        return true
    }

    /**
     * Loads a ternary tree previously written by [store] from [input].
     */
    public fun load(input: DataInput): Boolean {
        count = input.readVLong()
        root = TernaryTreeNode()
        readRecursively(input, root)
        return true
    }

    private fun prefixCompletion(s: String): ArrayList<TernaryTreeNode> =
        autocomplete.prefixCompletion(root, s, 0)

    private fun writeRecursively(out: DataOutput, node: TernaryTreeNode) {
        out.writeString(node.splitchar.toString())
        var mask = 0
        if (node.eqKid != null) mask = mask or EQ_KID
        if (node.loKid != null) mask = mask or LO_KID
        if (node.hiKid != null) mask = mask or HI_KID
        if (node.token != null) mask = mask or HAS_TOKEN
        if (node.weight != null) mask = mask or HAS_VALUE
        out.writeByte(mask.toByte())
        node.token?.let { out.writeString(it) }
        node.weight?.let { out.writeLong(it) }
        node.loKid?.let { writeRecursively(out, it) }
        node.eqKid?.let { writeRecursively(out, it) }
        node.hiKid?.let { writeRecursively(out, it) }
    }

    private fun readRecursively(input: DataInput, node: TernaryTreeNode) {
        val sp = input.readString()
        node.splitchar = if (sp.isEmpty()) '\u0000' else sp[0]
        val mask = input.readByte().toInt() and 0xFF
        if ((mask and HAS_TOKEN) != 0) {
            node.token = input.readString()
        }
        if ((mask and HAS_VALUE) != 0) {
            node.weight = input.readLong()
        }
        if ((mask and LO_KID) != 0) {
            node.loKid = TernaryTreeNode().also { readRecursively(input, it) }
        }
        if ((mask and EQ_KID) != 0) {
            node.eqKid = TernaryTreeNode().also { readRecursively(input, it) }
        }
        if ((mask and HI_KID) != 0) {
            node.hiKid = TernaryTreeNode().also { readRecursively(input, it) }
        }
    }

    private class MinWeightQueue(private val maxSize: Int) {
        private val heap = ArrayList<LookupResult>(maxSize)

        fun insertWithOverflow(item: LookupResult) {
            if (heap.size < maxSize) {
                heap.add(item)
                upHeap(heap.lastIndex)
            } else if (maxSize > 0 && heap[0].weight < item.weight) {
                heap[0] = item
                downHeap(0)
            }
        }

        fun drainDescending(): List<LookupResult> {
            val out = ArrayList<LookupResult>(heap.size)
            while (heap.isNotEmpty()) {
                out.add(pop())
            }
            out.reverse()
            return out
        }

        private fun pop(): LookupResult {
            val min = heap[0]
            val last = heap.removeAt(heap.lastIndex)
            if (heap.isNotEmpty()) {
                heap[0] = last
                downHeap(0)
            }
            return min
        }

        private fun upHeap(idx: Int) {
            var i = idx
            val node = heap[i]
            while (i > 0) {
                val parent = (i - 1) ushr 1
                if (node.weight < heap[parent].weight) {
                    heap[i] = heap[parent]
                    i = parent
                } else {
                    break
                }
            }
            heap[i] = node
        }

        private fun downHeap(idx: Int) {
            var i = idx
            val node = heap[i]
            val n = heap.size
            while (true) {
                var child = (i shl 1) + 1
                if (child >= n) break
                val right = child + 1
                if (right < n && heap[right].weight < heap[child].weight) {
                    child = right
                }
                if (heap[child].weight < node.weight) {
                    heap[i] = heap[child]
                    i = child
                } else {
                    break
                }
            }
            heap[i] = node
        }
    }

    private companion object {
        const val LO_KID = 0x01
        const val EQ_KID = 0x02
        const val HI_KID = 0x04
        const val HAS_TOKEN = 0x08
        const val HAS_VALUE = 0x10
    }
}
