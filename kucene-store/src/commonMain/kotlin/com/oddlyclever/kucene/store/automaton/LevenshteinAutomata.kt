package com.oddlyclever.kucene.store.automaton

/**
 * Constructs deterministic finite-state automata that match words within a bounded Levenshtein
 * (or Damerau-Levenshtein when transpositions are enabled) edit distance `<= 2`, using Schulz and
 * Mihov's parametric descriptions.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.automaton.LevenshteinAutomata` and its generated
 * `Lev{1,1T,2,2T}ParametricDescription` tables.
 */
public class LevenshteinAutomata(
    private val word: IntArray,
    private val alphaMax: Int,
    withTranspositions: Boolean,
) {
    /**
     * Constructs a [LevenshteinAutomata] for Unicode code points of [input], optionally treating
     * adjacent transpositions as single primitive edits.
     */
    public constructor(
        input: String,
        withTranspositions: Boolean,
    ) : this(codePoints(input), MAX_CODE_POINT, withTranspositions)

    private val alphabet: IntArray
    private val rangeLower: IntArray
    private val rangeUpper: IntArray
    private var numRanges: Int = 0
    private val descriptions: Array<ParametricDescription?>

    init {
        val set = HashSet<Int>()
        for (v in word) {
            require(v <= alphaMax) { "alphaMax exceeded by symbol $v in word" }
            set.add(v)
        }
        alphabet = set.toIntArray().apply { sort() }
        rangeLower = IntArray(alphabet.size + 2)
        rangeUpper = IntArray(alphabet.size + 2)

        var lower = 0
        for (higher in alphabet) {
            if (higher > lower) {
                rangeLower[numRanges] = lower
                rangeUpper[numRanges] = higher - 1
                numRanges++
            }
            lower = higher + 1
        }
        if (lower <= alphaMax) {
            rangeLower[numRanges] = lower
            rangeUpper[numRanges] = alphaMax
            numRanges++
        }

        descriptions = arrayOf(
            null,
            if (withTranspositions) {
                Lev1TParametricDescription(word.size)
            } else {
                Lev1ParametricDescription(word.size)
            },
            if (withTranspositions) {
                Lev2TParametricDescription(word.size)
            } else {
                Lev2ParametricDescription(word.size)
            },
        )
    }

    /**
     * Computes a deterministic automaton accepting all strings within edit distance [n], or `null`
     * if `n > MAXIMUM_SUPPORTED_DISTANCE`.
     */
    public fun toAutomaton(n: Int): Automaton? = toAutomaton(n, "")

    /**
     * Computes a deterministic automaton accepting all strings starting with exact [prefix] whose
     * remaining suffix is within edit distance [n] of [word], or `null` if
     * `n > MAXIMUM_SUPPORTED_DISTANCE`.
     */
    public fun toAutomaton(n: Int, prefix: String): Automaton? {
        if (n == 0) {
            return Automata.makeString(prefix + newString(word))
        }
        if (n < 0 || n >= descriptions.size) {
            return null
        }

        val range = 2 * n + 1
        val description = descriptions[n]!!
        val numStates = description.size()
        val numTransitions = numStates * minOf(1 + 2 * n, alphabet.size)
        val prefixStates = codePointCount(prefix)

        val a = Automaton(numStates + prefixStates, numTransitions)
        var lastState = a.createState()
        var idx = 0
        while (idx < prefix.length) {
            val state = a.createState()
            val cp = codePointAt(prefix, idx)
            a.addTransition(lastState, state, cp, cp)
            lastState = state
            idx += charCount(cp)
        }

        val stateOffset = lastState
        a.setAccept(lastState, description.isAccept(0))
        for (i in 1 until numStates) {
            val state = a.createState()
            a.setAccept(state, description.isAccept(i))
        }

        for (k in 0 until numStates) {
            val xpos = description.getPosition(k)
            if (xpos < 0) continue
            val end = xpos + minOf(word.size - xpos, range)

            for (ch in alphabet) {
                val cvec = getVector(ch, xpos, end)
                val dest = description.transition(k, xpos, cvec)
                if (dest >= 0) {
                    a.addTransition(stateOffset + k, stateOffset + dest, ch)
                }
            }
            val dest = description.transition(k, xpos, 0)
            if (dest >= 0) {
                for (r in 0 until numRanges) {
                    a.addTransition(stateOffset + k, stateOffset + dest, rangeLower[r], rangeUpper[r])
                }
            }
        }

        a.finishState()
        return Operations.removeDeadStates(a)
    }

    internal fun getVector(x: Int, pos: Int, end: Int): Int {
        var vector = 0
        for (i in pos until end) {
            vector = vector shl 1
            if (word[i] == x) vector = vector or 1
        }
        return vector
    }

    public companion object {
        /** Maximum edit distance supported by this builder (`2`). */
        public const val MAXIMUM_SUPPORTED_DISTANCE: Int = 2

        private fun codePointCount(s: String): Int {
            var count = 0
            var i = 0
            while (i < s.length) {
                val cp = codePointAt(s, i)
                count++
                i += charCount(cp)
            }
            return count
        }

        private fun codePoints(input: String): IntArray {
            val len = codePointCount(input)
            val result = IntArray(len)
            var i = 0
            var j = 0
            while (i < input.length) {
                val cp = codePointAt(input, i)
                result[j++] = cp
                i += charCount(cp)
            }
            return result
        }

        private fun newString(word: IntArray): String {
            val sb = StringBuilder(word.size)
            for (cp in word) {
                appendCodePoint(sb, cp)
            }
            return sb.toString()
        }
    }
}

private abstract class ParametricDescription(
    protected val w: Int,
    protected val n: Int,
    private val minErrors: IntArray,
) {
    fun size(): Int = minErrors.size * (w + 1)

    fun isAccept(absState: Int): Boolean {
        val state = absState / (w + 1)
        val offset = absState % (w + 1)
        return w - offset + minErrors[state] <= n
    }

    fun getPosition(absState: Int): Int = absState % (w + 1)

    abstract fun transition(absState: Int, position: Int, vector: Int): Int

    protected fun unpack(data: LongArray, index: Int, bitsPerValue: Int): Int {
        val bitLoc = bitsPerValue.toLong() * index.toLong()
        val dataLoc = (bitLoc ushr 6).toInt()
        val bitStart = (bitLoc and 63L).toInt()
        return if (bitStart + bitsPerValue <= 64) {
            ((data[dataLoc] ushr bitStart) and MASKS[bitsPerValue - 1]).toInt()
        } else {
            val part = 64 - bitStart
            (((data[dataLoc] ushr bitStart) and MASKS[part - 1]) +
                ((data[1 + dataLoc] and MASKS[bitsPerValue - part - 1]) shl part)).toInt()
        }
    }

    private companion object {
        private val MASKS: LongArray = LongArray(63) { i ->
            if (i == 62) 0x7FFFFFFFFFFFFFFFL else (1L shl (i + 1)) - 1L
        }
    }
}

private class Lev1ParametricDescription(w: Int) : ParametricDescription(
    w,
    1,
    intArrayOf(0, 1, 0, -1, -1),
) {
    override fun transition(absState: Int, position: Int, vector: Int): Int {
        var state = absState / (w + 1)
        var offset = absState % (w + 1)

        when (position) {
            w -> if (state < 2) {
                val loc = vector * 2 + state
                offset += unpack(offsetIncrs0, loc, 1)
                state = unpack(toStates0, loc, 2) - 1
            }
            w - 1 -> if (state < 3) {
                val loc = vector * 3 + state
                offset += unpack(offsetIncrs1, loc, 1)
                state = unpack(toStates1, loc, 2) - 1
            }
            w - 2 -> if (state < 5) {
                val loc = vector * 5 + state
                offset += unpack(offsetIncrs2, loc, 2)
                state = unpack(toStates2, loc, 3) - 1
            }
            else -> if (state < 5) {
                val loc = vector * 5 + state
                offset += unpack(offsetIncrs3, loc, 2)
                state = unpack(toStates3, loc, 3) - 1
            }
        }
        return if (state == -1) -1 else state * (w + 1) + offset
    }

    private companion object {
        private val toStates0 = longArrayOf(0x2L)
        private val offsetIncrs0 = longArrayOf(0x0L)
        private val toStates1 = longArrayOf(0xa43L)
        private val offsetIncrs1 = longArrayOf(0x38L)
        private val toStates2 = longArrayOf(0x4da292442420003L)
        private val offsetIncrs2 = longArrayOf(0x5555528000L)
        private val toStates3 = longArrayOf(0x14d0812112018003L, 0xb1a29b46d48a49L)
        private val offsetIncrs3 = longArrayOf(0x555555e80a0f0000L, 0x5555L)
    }
}

private class Lev1TParametricDescription(w: Int) : ParametricDescription(
    w,
    1,
    intArrayOf(0, 1, 0, -1, -1, -1),
) {
    override fun transition(absState: Int, position: Int, vector: Int): Int {
        var state = absState / (w + 1)
        var offset = absState % (w + 1)

        when (position) {
            w -> if (state < 2) {
                val loc = vector * 2 + state
                offset += unpack(offsetIncrs0, loc, 1)
                state = unpack(toStates0, loc, 2) - 1
            }
            w - 1 -> if (state < 3) {
                val loc = vector * 3 + state
                offset += unpack(offsetIncrs1, loc, 1)
                state = unpack(toStates1, loc, 2) - 1
            }
            w - 2 -> if (state < 6) {
                val loc = vector * 6 + state
                offset += unpack(offsetIncrs2, loc, 2)
                state = unpack(toStates2, loc, 3) - 1
            }
            else -> if (state < 6) {
                val loc = vector * 6 + state
                offset += unpack(offsetIncrs3, loc, 2)
                state = unpack(toStates3, loc, 3) - 1
            }
        }
        return if (state == -1) -1 else state * (w + 1) + offset
    }

    private companion object {
        private val toStates0 = longArrayOf(0x2L)
        private val offsetIncrs0 = longArrayOf(0x0L)
        private val toStates1 = longArrayOf(0xa43L)
        private val offsetIncrs1 = longArrayOf(0x38L)
        private val toStates2 = longArrayOf(0xb45a491412180003UL.toLong(), 0x69L)
        private val offsetIncrs2 = longArrayOf(0x5555558a0000L)
        private val toStates3 = longArrayOf(0xa1904864900c0003UL.toLong(), 0x5a6d196a45a49169L, 0x9634L)
        private val offsetIncrs3 = longArrayOf(0x5555ba08a0fc0000L, 0x55555555L)
    }
}

private class Lev2ParametricDescription(w: Int) : ParametricDescription(
    w,
    2,
    intArrayOf(
        0, 1, 2, 0, 1, -1, 0, -1, 0, -1, 0, -1, -1, -1, -1, -2, -1, -2, -1, -2, -1, -2, -2, -2,
        -2, -2, -2, -2, -2, -2,
    ),
) {
    override fun transition(absState: Int, position: Int, vector: Int): Int {
        var state = absState / (w + 1)
        var offset = absState % (w + 1)

        when (position) {
            w -> if (state < 3) {
                val loc = vector * 3 + state
                offset += unpack(offsetIncrs0, loc, 1)
                state = unpack(toStates0, loc, 2) - 1
            }
            w - 1 -> if (state < 5) {
                val loc = vector * 5 + state
                offset += unpack(offsetIncrs1, loc, 1)
                state = unpack(toStates1, loc, 3) - 1
            }
            w - 2 -> if (state < 11) {
                val loc = vector * 11 + state
                offset += unpack(offsetIncrs2, loc, 2)
                state = unpack(toStates2, loc, 4) - 1
            }
            w - 3 -> if (state < 21) {
                val loc = vector * 21 + state
                offset += unpack(offsetIncrs3, loc, 2)
                state = unpack(toStates3, loc, 5) - 1
            }
            w - 4 -> if (state < 30) {
                val loc = vector * 30 + state
                offset += unpack(offsetIncrs4, loc, 3)
                state = unpack(toStates4, loc, 5) - 1
            }
            else -> if (state < 30) {
                val loc = vector * 30 + state
                offset += unpack(offsetIncrs5, loc, 3)
                state = unpack(toStates5, loc, 5) - 1
            }
        }
        return if (state == -1) -1 else state * (w + 1) + offset
    }

    private companion object {
        private val toStates0 = longArrayOf(0xeL)
        private val offsetIncrs0 = longArrayOf(0x0L)
        private val toStates1 = longArrayOf(0x1a688a2cL)
        private val offsetIncrs1 = longArrayOf(0x3e0L)
        private val toStates2 = longArrayOf(0x3a07603570707054L, 0x522323232103773aL, 0x352254543213L)
        private val offsetIncrs2 = longArrayOf(0x5555520880080000L, 0x555555L)
        private val toStates3 = longArrayOf(
            0x7000a560180380a4L, 0xc015a0180a0194aL, 0x8032c58318a301c0UL.toLong(), 0x9d8350d403980318UL.toLong(),
            0x3006028ca73a8602L, 0xc51462640b21a807UL.toLong(), 0x2310c4100c62194eL, 0xce35884218ce248dUL.toLong(),
            0xa9285a0691882358UL.toLong(), 0x1046b5a86b1252b5L, 0x2110a33892521483L, 0xe62906208d63394eUL.toLong(),
            0xd6a29c4921d6a4a0UL.toLong(), 0x1aL,
        )
        private val offsetIncrs3 = longArrayOf(
            0xf0c000c8c0080000UL.toLong(),
            0xca808822003f303L,
            0x5555553fa02f0880L,
            0x5555555555555555L,
            0x5555555555555555L,
            0x5555L,
        )
        private val toStates4 = longArrayOf(
            0x7000a560180380a4L, 0xa000000280e0294aUL.toLong(), 0x6c0b00e029000000L, 0x8c4350c59cdc6039UL.toLong(),
            0x600ad00c03380601L, 0x2962c18c5180e00L, 0x18c4000c6028c4L, 0x8a314603801802b4UL.toLong(),
            0x6328c4520c59c5L, 0x60d43500e600c651L, 0x280e339cea180a7L, 0x4039800000a318c6L,
            0xd57be96039ec3d0dUL.toLong(), 0xc0338d6358c4352L, 0x28c4c81643500e60L, 0x3194a028c4339d8aL,
            0x590d403980018c4L, 0xc4522d57b68e3132UL.toLong(), 0xc4100c6510d6538L, 0x9884218ce248d231UL.toLong(),
            0x318ce318c6398d83L, 0xa3609c370c431046UL.toLong(), 0xea3ad6958568f7beUL.toLong(), 0x2d0348c411d47560L,
            0x9ad43989295ad494UL.toLong(), 0x3104635ad431ad63L, 0x8f73a6b5250b40d2UL.toLong(), 0x57350eab9d693956L,
            0x8ce24948520c411dUL.toLong(), 0x294a398d85608442L, 0x5694831046318ce5L, 0x958460f7b623609cUL.toLong(),
            0xc411d475616258d6UL.toLong(), 0x9243ad4941cc520L, 0x5ad4529ce39ad456L, 0xb525073148310463UL.toLong(),
            0x27656939460f7358L, 0x1d573516L,
        )
        private val offsetIncrs4 = longArrayOf(
            0x610600010000000L, 0x2040000000001000L, 0x1044209245200L, 0x80d86d86006d80c0UL.toLong(),
            0x2001b6030000006dL, 0x8200011b6237237L, 0x12490612400410L, 0x2449001040208000L,
            0x4d80820001044925L, 0x6da4906da400L, 0x9252369001360208UL.toLong(), 0x24924924924911b6L,
            0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(),
            0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L,
            0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x24924924L,
        )
        private val toStates5 = longArrayOf(
            0x7000a560180380a4L, 0xa000000280e0294aUL.toLong(), 0x580600e029000000L, 0x80e0600e529c0029UL.toLong(),
            0x380a418c6388c631L, 0x316737180e5b02c0L, 0x300ce01806310d4L, 0xc60396c0b00e0290UL.toLong(),
            0xca328c4350c59cdL, 0x80e00600ad194656UL.toLong(), 0x28c402962c18c51L, 0x802b40018c4000c6UL.toLong(),
            0xe58b06314603801L, 0x8d6b48c6b580e348UL.toLong(), 0x28c5180e00600ad1L, 0x18ca31148316716L,
            0x3801802b4031944L, 0xc4520c59c58a3146UL.toLong(), 0xe61956748cab38L, 0x39cea180a760d435L,
            0xa318c60280e3L, 0x6029d8350d403980L, 0x6b5a80e060d873a8L, 0xf43500e618c638dL,
            0x10d4b55efa580e7bL, 0x3980300ce358d63L, 0x57be96039ec3d0d4L, 0x4656567598c4352dL,
            0x8c4c81643500e619UL.toLong(), 0x194a028c4339d8a2L, 0x590d403980018c43L, 0xe348d87628a31320UL.toLong(),
            0xe618d6b4d6b1880L, 0x5eda38c4c8164350L, 0x19443594e31148b5L, 0x31320590d4039803L,
            0x7160c4522d57b68eL, 0xd2310c41195674d6UL.toLong(), 0x8d839884218ce248UL.toLong(), 0x1046318ce318c639L,
            0x2108633892348c43L, 0xdebfbdef0f63b0f6UL.toLong(), 0xd8270dc310c41f7bUL.toLong(), 0x8eb5a5615a3defa8UL.toLong(),
            0x70c43104751d583aL, 0x58568f7bea3609c3L, 0x41f77ddb7bbeed69L, 0x9295ad4942d0348cUL.toLong(),
            0xad431ad639ad4398UL.toLong(), 0x5250b40d23104635L, 0xce0f6bd0f624a56bUL.toLong(), 0x348c41f7b9cd7bdL,
            0xe55a3dce9ad4942dUL.toLong(), 0x4755cd43aae75a4L, 0x73a6b5250b40d231L, 0xbd7bbcdd6939568fUL.toLong(),
            0xe24948520c41f779UL.toLong(), 0x4a398d856084428cL, 0x14831046318ce529L, 0xb16c2110a3389252UL.toLong(),
            0x1f7bdebe739c8f63L, 0xed88d82715a520c4UL.toLong(), 0x58589635a561183dL, 0x9c569483104751dL,
            0xc56958460f7b6236UL.toLong(), 0x520c41f77ddb6719L, 0x45609243ad4941ccL, 0x4635ad4529ce39adL,
            0x90eb525073148310UL.toLong(), 0xd6737b8f6bd16c24UL.toLong(), 0x941cc520c41f7b9cUL.toLong(), 0x95a4e5183dcd62d4UL.toLong(),
            0x483104755cd4589dL, 0x460f7358b5250731L, 0xf779bd6717b56939UL.toLong(),
        )
        private val offsetIncrs5 = longArrayOf(
            0x610600010000000L, 0x40000000001000L, 0xb6d56da184180L, 0x824914800810000L,
            0x2002040000000411L, 0xc0000b2c5659245L, 0x6d80d86d86006d8L, 0x1b61801b60300000L,
            0x6d80c0000b5b76b6L, 0x46d88dc8dc800L, 0x6372372001b60300L, 0x400410082000b1b7L,
            0x2080000012490612L, 0x6d49241849001040L, 0x912400410082000bUL.toLong(), 0x402080004112494L,
            0xb2c49252449001L, 0x4906da4004d80820L, 0x136020800006daL, 0x82000b5b69241b69UL.toLong(),
            0x6da4948da4004d80L, 0x3690013602080004L, 0x49249249b1b69252L, 0x2492492492492492L,
            0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(),
            0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L,
            0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L,
            0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(),
            0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L,
            0x2492492492492492L,
        )
    }
}

private class Lev2TParametricDescription(w: Int) : ParametricDescription(
    w,
    2,
    intArrayOf(
        0, 1, 2, 0, 1, -1, 0, -1, 0, -1, 0, -1, 0, -1, -1, -1, -1, -1, -2, -1, -1, -2, -1, -2, -1,
        -1, -1, -2, -2, -2, -2, -2, -2, -2, -2, -2, -2, -2, -2, -2, -2, -2, -2, -2, -2,
    ),
) {
    override fun transition(absState: Int, position: Int, vector: Int): Int {
        var state = absState / (w + 1)
        var offset = absState % (w + 1)

        when (position) {
            w -> if (state < 3) {
                val loc = vector * 3 + state
                offset += unpack(offsetIncrs0, loc, 1)
                state = unpack(toStates0, loc, 2) - 1
            }
            w - 1 -> if (state < 5) {
                val loc = vector * 5 + state
                offset += unpack(offsetIncrs1, loc, 1)
                state = unpack(toStates1, loc, 3) - 1
            }
            w - 2 -> if (state < 13) {
                val loc = vector * 13 + state
                offset += unpack(offsetIncrs2, loc, 2)
                state = unpack(toStates2, loc, 4) - 1
            }
            w - 3 -> if (state < 28) {
                val loc = vector * 28 + state
                offset += unpack(offsetIncrs3, loc, 2)
                state = unpack(toStates3, loc, 5) - 1
            }
            w - 4 -> if (state < 45) {
                val loc = vector * 45 + state
                offset += unpack(offsetIncrs4, loc, 3)
                state = unpack(toStates4, loc, 6) - 1
            }
            else -> if (state < 45) {
                val loc = vector * 45 + state
                offset += unpack(offsetIncrs5, loc, 3)
                state = unpack(toStates5, loc, 6) - 1
            }
        }
        return if (state == -1) -1 else state * (w + 1) + offset
    }

    private companion object {
        private val toStates0 = longArrayOf(0xeL)
        private val offsetIncrs0 = longArrayOf(0x0L)
        private val toStates1 = longArrayOf(0x1a688a2cL)
        private val offsetIncrs1 = longArrayOf(0x3e0L)
        private val toStates2 = longArrayOf(
            0xdc0703570707054L, 0x2323213a03dd3a3aL, 0x2254543215435223L, 0x5435L,
        )
        private val offsetIncrs2 = longArrayOf(0x5558208800080000L, 0x5555555555L)
        private val toStates3 = longArrayOf(
            0x700a5701c0380a4L, 0x180a000ca529c0L, 0xc5498e60a80af180UL.toLong(), 0x8c4300e85a546398UL.toLong(),
            0xd8d43501ac18c601UL.toLong(), 0x51976d6a863500adL, 0xc3501ac28ca0180aUL.toLong(), 0x76dda8a5b0c5be16L,
            0xc41294a018c4519L, 0x1086520ce248d231L, 0x13946358ce31ac42L, 0x6732d4942d0348c4L,
            0xd635ad4b1ad224a5UL.toLong(), 0xce24948520c4139L, 0x58ce729d22110a52L, 0x941cc520c41394e3UL.toLong(),
            0x4729d22490e732d4L, 0x39ce35adL,
        )
        private val offsetIncrs3 = longArrayOf(
            0xc0c83000080000L,
            0x2200fcff300f3c30L,
            0x3c2200a8caa00a08L,
            0x55555555a8fea00aL,
            0x5555555555555555L,
            0x5555555555555555L,
            0x5555555555555555L,
        )
        private val toStates4 = longArrayOf(
            0x1453803801c0144L, 0xc000514514700038UL.toLong(), 0x1400001401L, 0x140000L,
            0x6301f00700510000L, 0xa186178301f00d1L, 0xc20c30c20ca0c3L, 0xc00c00cd0c30030cUL.toLong(),
            0x4c054014f0c00c30L, 0x55150c34c30944c3L, 0x430c014308300550L, 0xc30850c00050c31L,
            0x50053c50c3143000L, 0x850d30c25130d301UL.toLong(), 0xc21441430a08608L, 0x2145003143142145L,
            0x4c1431451400c314L, 0x28014d6c32832803L, 0x1c50c76cd34a0c3L, 0x430c30c31c314014L,
            0xc30050000001431L, 0xd36d0e40ca00d303UL.toLong(), 0xcb2abb2c90b0e400UL.toLong(), 0x2c32ca2c70c20ca1L,
            0x31c00c00cd2c70cbL, 0x558328034c2c32cL, 0x6cd6ca14558309b7L, 0x51c51401430850c7L,
            0xc30871430c714L, 0xca00d3071451450L, 0xb9071560c26dc156UL.toLong(), 0xc70c21441cb2abb2UL.toLong(),
            0x1421c70cb1c51ca1L, 0x30811c51c51c00c3L, 0xc51031c224324308UL.toLong(), 0x5c33830d70820820L,
            0x30c30c30c33850c3L, 0x451450c30c30c31cL, 0xda0920d20c20c20L, 0x365961145145914fL,
            0xd964365351965865UL.toLong(), 0x51964364365a6590L, 0x920b203243081505UL.toLong(), 0xd72422492c718b28UL.toLong(),
            0x2cb3872c35cb28b0L, 0xb0c32cb2972c30d7UL.toLong(), 0xc80c90c204e1c75cUL.toLong(), 0x4504171c62ca2482L,
            0x33976585d65d9610L, 0x4b5ca5d70d95cb5dL, 0x1030813873975c36L, 0x41451031c2245105L,
            0xc35c338714e24208UL.toLong(), 0x1c51c51451453851L, 0x20451450c70c30c3L, 0x4f0da09214f1440cL,
            0x6533944d04513d41L, 0xe15450551350e658UL.toLong(), 0x551938364365a50L, 0x2892071851030815L,
            0x714e2422441c718bL, 0x4e1c73871c35cb28L, 0x5c70c32cb28e1c51L, 0x81c61440c204e1c7UL.toLong(),
            0xd04503ce1c62ca24UL.toLong(), 0x39338e6585d63944L, 0x364b5ca38e154387L, 0x38739738L,
        )
        private val offsetIncrs4 = longArrayOf(
            0xc0000010000000L, 0x40000060061L, 0x8001000800000000UL.toLong(), 0x8229048249248a4L,
            0x6c360300002092L, 0x6db6036db61b6c30L, 0x361b0180000db6c0L, 0xdb11b71b91b72000UL.toLong(),
            0x100820006db6236L, 0x2492490612480012L, 0x8041000248200049UL.toLong(), 0x4924a48924000900L,
            0x2080012510822492L, 0x9241b69200048360UL.toLong(), 0x4000926806da4924L, 0x291b49000241b010L,
            0x494934236d249249L, 0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L,
            0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L,
            0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(),
            0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L,
            0x2492492492492492L, 0x249249249249L,
        )
        private val toStates5 = longArrayOf(
            0x1453803801c0144L, 0xc000514514700038UL.toLong(), 0x1400001401L, 0x140000L,
            0x4e00e00700510000L, 0x3451451c000e0051L, 0x30cd00000d015000L, 0xc30c30d40c30c30cUL.toLong(),
            0x7c01c01440c30c30L, 0x185e0c07c03458c0L, 0x830c30832830c286UL.toLong(), 0x33430c00c30030L,
            0x70051030030c3003L, 0x8301f00d16301f00UL.toLong(), 0xc20ca0c30a18617L, 0xb1450c51431420c3UL.toLong(),
            0x4f14314514314315L, 0x4c30944c34c05401L, 0x30830055055150c3L, 0xc00050c31430c014UL.toLong(),
            0xc31430000c30850L, 0x25130d30150053c5L, 0xc03541545430d30cUL.toLong(), 0x1cb2cd0c300d0c90L,
            0x72c30cb2c91cb0c3L, 0xc34c054014f1cb2cUL.toLong(), 0x8218221434c30944UL.toLong(), 0x50851430851050c2L,
            0x30c50851400c50cL, 0x150053c50c51450L, 0x8850d30c25130d3L, 0x450c21441430a086L,
            0x1c91c70c51cb1c21L, 0x34c1cb1c71c314bL, 0xc328014d6c328328UL.toLong(), 0x1401c50c76cd34a0L,
            0x31430c30c31c3140L, 0x30c300500000014L, 0x535b0ca0ca00d3L, 0x514369b34d2830caL,
            0x5965965a0c500d01L, 0x6435030c30d46546L, 0xdb4390328034c659UL.toLong(), 0xcaaecb242c390034UL.toLong(),
            0xcb28b1c30832872L, 0x700300334b1c32cbL, 0xe40ca00d30b0cb0cUL.toLong(), 0xb2c90b0e400d36d0UL.toLong(),
            0xa2c70c20ca1cb2abUL.toLong(), 0x4315b5ce6575d95cL, 0x28034c5d95c53831L, 0xa14558309b705583UL.toLong(),
            0x401430850c76cd6cL, 0x871430c71451c51L, 0xd3071451450000c3UL.toLong(), 0x560c26dc1560ca00L,
            0xc914369b35b2851L, 0x465939451a14500dL, 0x945075030cb2c939UL.toLong(), 0x9b70558328034c3L,
            0x72caaecae41c5583L, 0xc71472871c308510UL.toLong(), 0x1470030c50871c32L, 0xc1560ca00d307147UL.toLong(),
            0xabb2b9071560c26dUL.toLong(), 0x38a1c70c21441cb2L, 0x314b1c938e657394L, 0x4308308139438738L,
            0x820c51031c22432L, 0x50c35c33830d7082L, 0xc31c30c30c30c338UL.toLong(), 0xc20451450c30c30L,
            0x31440c70890c90c2L, 0xea0df0c3a8208208UL.toLong(), 0xa28a28a28a231430UL.toLong(), 0x1861868a28a28a1eL,
            0xc368248348308308UL.toLong(), 0x4d96584514516453L, 0x36590d94d4659619L, 0x546590d90d969964L,
            0x920d20c20c20541L, 0x961145145914f0daUL.toLong(), 0xe89d351965865365UL.toLong(), 0x9e89e89e99e7a279UL.toLong(),
            0xb203243081821827UL.toLong(), 0x422492c718b28920L, 0x3872c35cb28b0d72L, 0x32cb2972c30d72cbL,
            0xc90c204e1c75cb0cUL.toLong(), 0x24b1c62ca2482c80L, 0xb0ea2e42c3a89089UL.toLong(), 0xa4966a289669a31cUL.toLong(),
            0x8175e7a59a8a269L, 0x718b28920b203243L, 0x175976584114105cL, 0x5c36572d74ce5d96L,
            0xe1ce5d70d92d7297UL.toLong(), 0xca2482c80c90c204UL.toLong(), 0x5d96104504171c62L, 0x79669533976585d6L,
            0x659689e6964965a2L, 0x24510510308175e7L, 0xe2420841451031c2UL.toLong(), 0x453851c35c338714L,
            0xc30c31c51c51451L, 0x41440c20451450c7L, 0x821051440c708914UL.toLong(), 0x1470ea0df1c58c90L,
            0x8a1e85e861861863UL.toLong(), 0x30818618687a8a2L, 0x5053c36824853c51L, 0x96194ce51341144fUL.toLong(),
            0x943855141544d439UL.toLong(), 0x5415464e0d90d96L, 0xf0da09214f1440c2UL.toLong(), 0x533944d04513d414L,
            0x86082181350e6586UL.toLong(), 0x18277689e89e981dL, 0x8920718510308182UL.toLong(), 0x14e2422441c718b2L,
            0xe1c73871c35cb287UL.toLong(), 0xc70c32cb28e1c514UL.toLong(), 0x1c61440c204e1c75L, 0x90891071c62ca248UL.toLong(),
            0xa31c70ea2e41c58cUL.toLong(), 0xa269a475e86175e7UL.toLong(), 0x510308175e7a57a8L, 0xf38718b28920718L,
            0x39961758e5134114L, 0x728e38550e1ce4ceL, 0xc204e1ce5ce0d92dUL.toLong(), 0x1c62ca2481c61440L,
            0x85d63944d04503ceUL.toLong(), 0x5d86075e75338e65L, 0x75e7657689e69647L,
        )
        private val offsetIncrs5 = longArrayOf(
            0xc0000010000000L, 0x40000060061L, 0x6000000800000000L, 0xdb6ab6db6b003080UL.toLong(),
            0x80040000002db6L, 0x1148241249245240L, 0x4002000000104904L, 0xa4b2592492292000UL.toLong(),
            0xd80c00009649658L, 0x80db6d86db0c001bUL.toLong(), 0xc06000036db01b6dUL.toLong(), 0x6db6c36d86000d86L,
            0x300001b6ddadb6edL, 0xe37236e40006c360UL.toLong(), 0xdb6c46db6236L, 0xb91b72000361b018UL.toLong(),
            0x6db7636dbb1b71L, 0x6124800120100820L, 0x2482000492492490L, 0x9240009008041000UL.toLong(),
            0x555b6a4924924830L, 0x2000480402080012L, 0x8411249249252449UL.toLong(), 0x24020104000928L,
            0x5892492492922490L, 0x120d808200049456L, 0x6924924906da4800L, 0x6c041000249a01bL,
            0x924924836d240009UL.toLong(), 0x6020800124d5adb4L, 0x2492523692000483L, 0x104000926846da49L,
            0x49291b49000241b0L, 0x92494935636d2492UL.toLong(), 0x4924924924924924L, 0x2492492492492492L,
            0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(),
            0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L,
            0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L,
            0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(),
            0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L,
            0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L,
            0x9249249249249249UL.toLong(), 0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(),
            0x4924924924924924L, 0x2492492492492492L, 0x9249249249249249UL.toLong(), 0x24924924L,
        )
    }
}
