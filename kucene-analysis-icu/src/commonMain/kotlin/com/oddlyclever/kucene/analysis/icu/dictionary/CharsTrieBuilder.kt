package com.oddlyclever.kucene.analysis.icu.dictionary

/**
 * Builds the serialized form [CharsTrie] reads, ported from ICU4J 77.1's `StringTrieBuilder` and `CharsTrieBuilder`
 * (small, node-sharing build). The output is identical to ICU's.
 */
internal class CharsTrieBuilder {
    private enum class State { Adding, BuildingSmall, Built }

    private var state = State.Adding
    private val strings = StringBuilder()
    private var root: Node? = null
    private val nodes = HashMap<Node, Node>()
    private val lookupFinalValueNode = ValueNode()
    private var chars: CharArray? = null
    private var charsLength = 0
    private val intUnits = CharArray(3)

    /** Adds [s] with [value]; each string may be added once. */
    fun add(s: CharSequence, value: Int): CharsTrieBuilder {
        check(state == State.Adding) { "Cannot add (string, value) pairs after build()." }
        if (s.length > 0xffff) throw IndexOutOfBoundsException("The maximum string length is 0xffff.")
        root = root?.add(this, s, 0, value) ?: createSuffixNode(s, 0, value)
        return this
    }

    /** The serialized trie. */
    fun buildCharSequence(): String {
        if (chars == null) chars = CharArray(1024)
        when (state) {
            State.Adding -> {
                if (root == null) throw IndexOutOfBoundsException("No (string, value) pairs were added.")
                state = State.BuildingSmall
                var r = root!!.register(this)
                r.markRightEdgesFirst(-1)
                r.write(this)
                root = r
                state = State.Built
            }
            State.BuildingSmall -> throw IllegalStateException("Builder failed and must be clear()ed.")
            State.Built -> {}
        }
        val c = chars!!
        return c.concatToString(c.size - charsLength, c.size)
    }

    /** Empties the builder. */
    fun clear(): CharsTrieBuilder {
        strings.setLength(0)
        nodes.clear()
        root = null
        state = State.Adding
        chars = null
        charsLength = 0
        return this
    }

    private fun registerNode(newNode: Node): Node {
        val old = nodes[newNode]
        if (old != null) return old
        nodes[newNode] = newNode
        return newNode
    }

    private fun registerFinalValue(value: Int): ValueNode {
        lookupFinalValueNode.setFinalValue(value)
        val old = nodes[lookupFinalValueNode]
        if (old != null) return old as ValueNode
        val newNode = ValueNode(value)
        nodes[newNode] = newNode
        return newNode
    }

    private fun createSuffixNode(s: CharSequence, start: Int, sValue: Int): ValueNode {
        var node: ValueNode = registerFinalValue(sValue)
        if (start < s.length) {
            val offset = strings.length
            strings.append(s, start, s.length)
            node = LinearMatchNode(strings, offset, s.length - start, node)
        }
        return node
    }

    private abstract class Node {
        var offset = 0

        abstract override fun hashCode(): Int

        override fun equals(other: Any?): Boolean = this === other || (other != null && this::class == other::class)

        open fun add(builder: CharsTrieBuilder, s: CharSequence, start: Int, sValue: Int): Node = this

        open fun register(builder: CharsTrieBuilder): Node = this

        open fun markRightEdgesFirst(edgeNumber: Int): Int {
            if (offset == 0) offset = edgeNumber
            return edgeNumber
        }

        abstract fun write(builder: CharsTrieBuilder)

        fun writeUnlessInsideRightEdge(firstRight: Int, lastRight: Int, builder: CharsTrieBuilder) {
            if (offset < 0 && (offset < lastRight || firstRight < offset)) write(builder)
        }
    }

    private open class ValueNode() : Node() {
        var hasValue = false
        var value = 0

        constructor(v: Int) : this() {
            hasValue = true
            value = v
        }

        fun assignValue(v: Int) {
            hasValue = true
            value = v
        }

        fun setFinalValue(v: Int) {
            hasValue = true
            value = v
        }

        override fun hashCode(): Int {
            var hash = 0x111111
            if (hasValue) hash = hash * 37 + value
            return hash
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (!super.equals(other)) return false
            val o = other as ValueNode
            return hasValue == o.hasValue && (!hasValue || value == o.value)
        }

        override fun add(builder: CharsTrieBuilder, s: CharSequence, start: Int, sValue: Int): Node {
            if (start == s.length) throw IllegalArgumentException("Duplicate string.")
            val node = builder.createSuffixNode(s, start, sValue)
            node.assignValue(value)
            return node
        }

        override fun write(builder: CharsTrieBuilder) {
            offset = builder.writeValueAndFinal(value, true)
        }
    }

    private class IntermediateValueNode(v: Int, private val next: Node) : ValueNode() {
        init {
            assignValue(v)
        }

        override fun hashCode(): Int = (0x222222 * 37 + value) * 37 + next.hashCode()

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (!super.equals(other)) return false
            return next === (other as IntermediateValueNode).next
        }

        override fun markRightEdgesFirst(edgeNumber: Int): Int {
            var e = edgeNumber
            if (offset == 0) {
                e = next.markRightEdgesFirst(e)
                offset = e
            }
            return e
        }

        override fun write(builder: CharsTrieBuilder) {
            next.write(builder)
            offset = builder.writeValueAndFinal(value, false)
        }
    }

    private class LinearMatchNode(
        private val strings: CharSequence,
        private var stringOffset: Int,
        private var length: Int,
        private var next: Node,
    ) : ValueNode() {
        private var hash = 0

        override fun hashCode(): Int = hash

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (!super.equals(other)) return false
            val o = other as LinearMatchNode
            if (length != o.length || next !== o.next) return false
            var i = stringOffset
            var j = o.stringOffset
            val limit = stringOffset + length
            while (i < limit) {
                if (strings[i] != strings[j]) return false
                ++i
                ++j
            }
            return true
        }

        override fun add(builder: CharsTrieBuilder, s: CharSequence, startIn: Int, sValue: Int): Node {
            var start = startIn
            if (start == s.length) {
                if (hasValue) throw IllegalArgumentException("Duplicate string.")
                assignValue(sValue)
                return this
            }
            val limit = stringOffset + length
            var i = stringOffset
            while (i < limit) {
                if (start == s.length) {
                    val prefixLength = i - stringOffset
                    val suffixNode = LinearMatchNode(strings, i, length - prefixLength, next)
                    suffixNode.assignValue(sValue)
                    length = prefixLength
                    next = suffixNode
                    return this
                }
                val thisChar = strings[i]
                val newChar = s[start]
                if (thisChar != newChar) {
                    val branchNode = DynamicBranchNode()
                    val result: Node
                    val thisSuffixNode: Node
                    if (i == stringOffset) {
                        if (hasValue) {
                            branchNode.assignValue(value)
                            value = 0
                            hasValue = false
                        }
                        ++stringOffset
                        --length
                        thisSuffixNode = if (length > 0) this else next
                        result = branchNode
                    } else if (i == limit - 1) {
                        --length
                        thisSuffixNode = next
                        next = branchNode
                        result = this
                    } else {
                        val prefixLength = i - stringOffset
                        ++i
                        thisSuffixNode = LinearMatchNode(strings, i, length - (prefixLength + 1), next)
                        length = prefixLength
                        next = branchNode
                        result = this
                    }
                    val newSuffixNode = builder.createSuffixNode(s, start + 1, sValue)
                    branchNode.add(thisChar, thisSuffixNode)
                    branchNode.add(newChar, newSuffixNode)
                    return result
                }
                ++i
                ++start
            }
            next = next.add(builder, s, start, sValue)
            return this
        }

        override fun register(builder: CharsTrieBuilder): Node {
            next = next.register(builder)
            val maxLinearMatchLength = CharsTrie.MAX_LINEAR_MATCH_LENGTH
            while (length > maxLinearMatchLength) {
                val nextOffset = stringOffset + length - maxLinearMatchLength
                length -= maxLinearMatchLength
                val suffixNode = LinearMatchNode(strings, nextOffset, maxLinearMatchLength, next)
                suffixNode.setHashCode()
                next = builder.registerNode(suffixNode)
            }
            setHashCode()
            return builder.registerNode(this)
        }

        override fun markRightEdgesFirst(edgeNumber: Int): Int {
            var e = edgeNumber
            if (offset == 0) {
                e = next.markRightEdgesFirst(e)
                offset = e
            }
            return e
        }

        override fun write(builder: CharsTrieBuilder) {
            next.write(builder)
            builder.write(stringOffset, length)
            offset = builder.writeValueAndType(hasValue, value, CharsTrie.MIN_LINEAR_MATCH + length - 1)
        }

        fun setHashCode() {
            var h = (0x333333 * 37 + length) * 37 + next.hashCode()
            if (hasValue) h = h * 37 + value
            for (i in stringOffset until stringOffset + length) h = h * 37 + strings[i].code
            hash = h
        }
    }

    private class DynamicBranchNode : ValueNode() {
        private val chars = StringBuilder()
        private val equal = ArrayList<Node>()

        fun add(c: Char, node: Node) {
            val i = find(c)
            chars.insert(i, c)
            equal.add(i, node)
        }

        override fun add(builder: CharsTrieBuilder, s: CharSequence, startIn: Int, sValue: Int): Node {
            var start = startIn
            if (start == s.length) {
                if (hasValue) throw IllegalArgumentException("Duplicate string.")
                assignValue(sValue)
                return this
            }
            val c = s[start++]
            val i = find(c)
            if (i < chars.length && c == chars[i]) {
                equal[i] = equal[i].add(builder, s, start, sValue)
            } else {
                chars.insert(i, c)
                equal.add(i, builder.createSuffixNode(s, start, sValue))
            }
            return this
        }

        override fun register(builder: CharsTrieBuilder): Node {
            val subNode = register(builder, 0, chars.length)
            val head = BranchHeadNode(chars.length, subNode)
            if (hasValue) head.assignValue(value)
            return builder.registerNode(head)
        }

        private fun register(builder: CharsTrieBuilder, startIn: Int, limit: Int): Node {
            var start = startIn
            val length = limit - start
            if (length > CharsTrie.MAX_BRANCH_LINEAR_SUB_NODE_LENGTH) {
                val middle = start + length / 2
                return builder.registerNode(SplitBranchNode(chars[middle], register(builder, start, middle), register(builder, middle, limit)))
            }
            val listNode = ListBranchNode(length)
            do {
                val c = chars[start]
                val node = equal[start]
                if (node::class == ValueNode::class) {
                    listNode.add(c.code, (node as ValueNode).value)
                } else {
                    listNode.add(c.code, node.register(builder))
                }
            } while (++start < limit)
            return builder.registerNode(listNode)
        }

        private fun find(c: Char): Int {
            var start = 0
            var limit = chars.length
            while (start < limit) {
                val i = (start + limit) / 2
                val middleChar = chars[i]
                when {
                    c < middleChar -> limit = i
                    c == middleChar -> return i
                    else -> start = i + 1
                }
            }
            return start
        }
    }

    private abstract class BranchNode : Node() {
        var hash = 0
        var firstEdgeNumber = 0

        override fun hashCode(): Int = hash
    }

    private class ListBranchNode(capacity: Int) : BranchNode() {
        private val equal = arrayOfNulls<Node>(capacity)
        private var length = 0
        private val values = IntArray(capacity)
        private val units = CharArray(capacity)

        init {
            hash = 0x444444 * 37 + capacity
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (!super.equals(other)) return false
            val o = other as ListBranchNode
            for (i in 0 until length) {
                if (units[i] != o.units[i] || values[i] != o.values[i] || equal[i] !== o.equal[i]) return false
            }
            return true
        }

        override fun hashCode(): Int = hash

        override fun markRightEdgesFirst(edgeNumber: Int): Int {
            var e = edgeNumber
            if (offset == 0) {
                firstEdgeNumber = e
                var step = 0
                var i = length
                do {
                    val edge = equal[--i]
                    if (edge != null) e = edge.markRightEdgesFirst(e - step)
                    step = 1
                } while (i > 0)
                offset = e
            }
            return e
        }

        override fun write(builder: CharsTrieBuilder) {
            var unitNumber = length - 1
            val rightEdge = equal[unitNumber]
            val rightEdgeNumber = rightEdge?.offset ?: firstEdgeNumber
            do {
                --unitNumber
                equal[unitNumber]?.writeUnlessInsideRightEdge(firstEdgeNumber, rightEdgeNumber, builder)
            } while (unitNumber > 0)
            unitNumber = length - 1
            if (rightEdge == null) builder.writeValueAndFinal(values[unitNumber], true) else rightEdge.write(builder)
            offset = builder.write(units[unitNumber].code)
            while (--unitNumber >= 0) {
                val node = equal[unitNumber]
                val value: Int
                val isFinal: Boolean
                if (node == null) {
                    value = values[unitNumber]
                    isFinal = true
                } else {
                    value = offset - node.offset
                    isFinal = false
                }
                builder.writeValueAndFinal(value, isFinal)
                offset = builder.write(units[unitNumber].code)
            }
        }

        fun add(c: Int, value: Int) {
            units[length] = c.toChar()
            equal[length] = null
            values[length] = value
            ++length
            hash = (hash * 37 + c) * 37 + value
        }

        fun add(c: Int, node: Node) {
            units[length] = c.toChar()
            equal[length] = node
            values[length] = 0
            ++length
            hash = (hash * 37 + c) * 37 + node.hashCode()
        }
    }

    private class SplitBranchNode(private val unit: Char, private val lessThan: Node, private val greaterOrEqual: Node) : BranchNode() {
        init {
            hash = ((0x555555 * 37 + unit.code) * 37 + lessThan.hashCode()) * 37 + greaterOrEqual.hashCode()
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (!super.equals(other)) return false
            val o = other as SplitBranchNode
            return unit == o.unit && lessThan === o.lessThan && greaterOrEqual === o.greaterOrEqual
        }

        override fun hashCode(): Int = hash

        override fun markRightEdgesFirst(edgeNumber: Int): Int {
            var e = edgeNumber
            if (offset == 0) {
                firstEdgeNumber = e
                e = greaterOrEqual.markRightEdgesFirst(e)
                e = lessThan.markRightEdgesFirst(e - 1)
                offset = e
            }
            return e
        }

        override fun write(builder: CharsTrieBuilder) {
            lessThan.writeUnlessInsideRightEdge(firstEdgeNumber, greaterOrEqual.offset, builder)
            greaterOrEqual.write(builder)
            builder.writeDeltaTo(lessThan.offset)
            offset = builder.write(unit.code)
        }
    }

    private class BranchHeadNode(private val length: Int, private val next: Node) : ValueNode() {
        override fun hashCode(): Int = (0x666666 * 37 + length) * 37 + next.hashCode()

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (!super.equals(other)) return false
            val o = other as BranchHeadNode
            return length == o.length && next === o.next
        }

        override fun markRightEdgesFirst(edgeNumber: Int): Int {
            var e = edgeNumber
            if (offset == 0) {
                e = next.markRightEdgesFirst(e)
                offset = e
            }
            return e
        }

        override fun write(builder: CharsTrieBuilder) {
            next.write(builder)
            offset = if (length <= CharsTrie.MIN_LINEAR_MATCH) {
                builder.writeValueAndType(hasValue, value, length - 1)
            } else {
                builder.write(length - 1)
                builder.writeValueAndType(hasValue, value, 0)
            }
        }
    }

    private fun ensureCapacity(length: Int) {
        val c = chars!!
        if (length > c.size) {
            var newCapacity = c.size
            do {
                newCapacity *= 2
            } while (newCapacity <= length)
            val newChars = CharArray(newCapacity)
            c.copyInto(newChars, newChars.size - charsLength, c.size - charsLength, c.size)
            chars = newChars
        }
    }

    private fun write(unit: Int): Int {
        val newLength = charsLength + 1
        ensureCapacity(newLength)
        charsLength = newLength
        val c = chars!!
        c[c.size - charsLength] = unit.toChar()
        return charsLength
    }

    private fun write(offsetIn: Int, lengthIn: Int): Int {
        var offset = offsetIn
        var length = lengthIn
        val newLength = charsLength + length
        ensureCapacity(newLength)
        charsLength = newLength
        val c = chars!!
        var charsOffset = c.size - charsLength
        while (length > 0) {
            c[charsOffset++] = strings[offset++]
            --length
        }
        return charsLength
    }

    private fun write(s: CharArray, length: Int): Int {
        val newLength = charsLength + length
        ensureCapacity(newLength)
        charsLength = newLength
        val c = chars!!
        s.copyInto(c, c.size - charsLength, 0, length)
        return charsLength
    }

    private fun writeValueAndFinal(i: Int, isFinal: Boolean): Int {
        if (i in 0..CharsTrie.MAX_ONE_UNIT_VALUE) return write(i or (if (isFinal) CharsTrie.VALUE_IS_FINAL else 0))
        val length: Int
        if (i < 0 || i > MAX_TWO_UNIT_VALUE) {
            intUnits[0] = CharsTrie.THREE_UNIT_VALUE_LEAD.toChar()
            intUnits[1] = (i shr 16).toChar()
            intUnits[2] = i.toChar()
            length = 3
        } else {
            intUnits[0] = (CharsTrie.MIN_TWO_UNIT_VALUE_LEAD + (i shr 16)).toChar()
            intUnits[1] = i.toChar()
            length = 2
        }
        intUnits[0] = (intUnits[0].code or (if (isFinal) CharsTrie.VALUE_IS_FINAL else 0)).toChar()
        return write(intUnits, length)
    }

    private fun writeValueAndType(hasValue: Boolean, value: Int, node: Int): Int {
        if (!hasValue) return write(node)
        val length: Int
        if (value < 0 || value > MAX_TWO_UNIT_NODE_VALUE) {
            intUnits[0] = CharsTrie.THREE_UNIT_NODE_VALUE_LEAD.toChar()
            intUnits[1] = (value shr 16).toChar()
            intUnits[2] = value.toChar()
            length = 3
        } else if (value <= CharsTrie.MAX_ONE_UNIT_NODE_VALUE) {
            intUnits[0] = ((value + 1) shl 6).toChar()
            length = 1
        } else {
            intUnits[0] = (CharsTrie.MIN_TWO_UNIT_NODE_VALUE_LEAD + ((value shr 10) and 0x7fc0)).toChar()
            intUnits[1] = value.toChar()
            length = 2
        }
        intUnits[0] = (intUnits[0].code or node).toChar()
        return write(intUnits, length)
    }

    private fun writeDeltaTo(jumpTarget: Int): Int {
        val i = charsLength - jumpTarget
        if (i <= CharsTrie.MAX_ONE_UNIT_DELTA) return write(i)
        var length: Int
        if (i <= MAX_TWO_UNIT_DELTA) {
            intUnits[0] = (CharsTrie.MIN_TWO_UNIT_DELTA_LEAD + (i shr 16)).toChar()
            length = 1
        } else {
            intUnits[0] = CharsTrie.THREE_UNIT_DELTA_LEAD.toChar()
            intUnits[1] = (i shr 16).toChar()
            length = 2
        }
        intUnits[length++] = i.toChar()
        return write(intUnits, length)
    }

    private companion object {
        const val MAX_TWO_UNIT_VALUE = ((CharsTrie.THREE_UNIT_VALUE_LEAD - CharsTrie.MIN_TWO_UNIT_VALUE_LEAD) shl 16) - 1
        const val MAX_TWO_UNIT_NODE_VALUE = 0xfdffff
        const val MAX_TWO_UNIT_DELTA = ((CharsTrie.THREE_UNIT_DELTA_LEAD - CharsTrie.MIN_TWO_UNIT_DELTA_LEAD) shl 16) - 1
    }
}
