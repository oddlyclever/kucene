package com.oddlyclever.kucene.analysis.morph

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MorphViterbiTest {
    private fun sampleModel(nBestCost: Int = 0, longestUserOnly: Boolean = false): MorphTokenizer {
        // Categories: 0 = DEFAULT (invoke=false, group=false), 1 = ALPHA (invoke=true, group=true)
        val charDef = CharacterDefinition.Builder(classCount = 2, defaultClass = 0)
            .setClassFlags(0, invoke = false, group = false)
            .setClassFlags(1, invoke = true, group = true)
            .setRange('A', 'Z', 1)
            .build()

        // Connection IDs:
        // 0 = BOS/EOS
        // 1 = NOUN
        // 2 = PARTICLE
        // 3 = VERB
        // 4 = UNK
        val costs = ConnectionCosts.fromMatrix(forwardSize = 5, backwardSize = 5, defaultCost = 500) { set ->
            set(0, 1, 10) // BOS -> NOUN
            set(1, 2, 5) // NOUN -> PARTICLE
            set(2, 3, 5) // PARTICLE -> VERB
            set(2, 0, 10) // PARTICLE -> EOS
            set(3, 0, 10) // VERB -> EOS
            set(1, 0, 10) // NOUN -> EOS
            set(0, 4, 50) // BOS -> UNK
            set(4, 0, 50) // UNK -> EOS
            set(4, 2, 10) // UNK -> PARTICLE
            set(2, 4, 10) // PARTICLE -> UNK
            set(1, 3, 15) // NOUN -> VERB
        }

        val sysDict = InMemoryMorphDictionary.Builder()
            .add("ab", leftId = 1, rightId = 1, wordCost = 100, feature = "NOUN")
            .add("cd", leftId = 2, rightId = 2, wordCost = 100, feature = "PARTICLE")
            .add("ef", leftId = 3, rightId = 3, wordCost = 100, feature = "VERB")
            // Compound "abcd" has higher total cost (450 + 10 + 15) = 475 vs "ab"+"cd" (100+10+5+100=215)
            .add("abcd", leftId = 1, rightId = 1, wordCost = 450, feature = "COMPOUND")
            // Competitive ambiguity for N-best: "xy" (cost 100 + 10 + 10 = 120) vs "x" (80) + "y" (80) + conn(20) -> delta 80
            .add("xy", leftId = 1, rightId = 1, wordCost = 100, feature = "XY")
            .add("x", leftId = 1, rightId = 1, wordCost = 80, feature = "X")
            .add("y", leftId = 1, rightId = 1, wordCost = 80, feature = "Y")
            .build()

        val unkDict = InMemoryMorphDictionary.Builder()
            .add("0", leftId = 4, rightId = 4, wordCost = 1000, feature = "UNK_DEF")
            .add("1", leftId = 4, rightId = 4, wordCost = 900, feature = "UNK_ALPHA")
            .build()

        val userDict = InMemoryMorphDictionary.Builder()
            .add("userterm", leftId = 1, rightId = 1, wordCost = -500, feature = "USER")
            .add("user", leftId = 1, rightId = 1, wordCost = 50, feature = "USER_SHORT")
            .build()

        return MorphTokenizer(
            systemDictionary = sysDict,
            connectionCosts = costs,
            characterDefinition = charDef,
            unknownDictionary = unkDict,
            userDictionary = userDict,
            nBestCost = nBestCost,
            outputLongestUserEntryOnly = longestUserOnly,
        )
    }

    @Test
    fun oneBestViterbiUnknownGroupingUserDictAndGapSafety() {
        val tok = sampleModel(nBestCost = 0, longestUserOnly = true)

        assertEquals(emptyList(), tok.tokenize("f", ""))
        assertEquals(listOf("ab", "cd", "ef"), tok.tokenize("f", "abcdef").map { it.term })

        // Unknown word grouped over ALPHA range 'ZZZZ'
        val unkAnalyzed = tok.analyze("ZZZZcd")
        assertEquals(listOf("ZZZZ", "cd"), unkAnalyzed.map { it.surfaceFormString() })
        assertEquals(listOf(MorphTokenType.UNKNOWN, MorphTokenType.KNOWN), unkAnalyzed.map { it.type })

        // Longest user dictionary entry overrides prefix
        val userAnalyzed = tok.analyze("userterm")
        assertEquals(listOf("userterm"), userAnalyzed.map { it.surfaceFormString() })
        assertEquals(listOf(MorphTokenType.USER), userAnalyzed.map { it.type })

        // Graphviz DOT formatting highlights best path
        val dot = tok.formatDot("abcdef")
        assertTrue(dot.startsWith("digraph viterbi {"))
        assertTrue("BOS" in dot)
        assertTrue("EOS" in dot)
        assertTrue("penwidth=3" in dot)

        // Exercise MAX_BACKTRACE_GAP (>1024 ambiguous nodes without frontier) via repeated "xy"
        val longAmbiguous = "xy".repeat(600) // 1200 chars -> crosses MAX_BACKTRACE_GAP
        val longTok = MorphTokenizer(
            systemDictionary = InMemoryMorphDictionary.Builder()
                .add("x", 1, 1, 10)
                .add("y", 1, 1, 10)
                .add("xy", 1, 1, 5)
                .add("yx", 1, 1, 8)
                .build(),
            connectionCosts = ConnectionCosts.fromMatrix(2, 2, defaultCost = 1),
            characterDefinition = CharacterDefinition.Builder(1).build(),
            unknownDictionary = InMemoryMorphDictionary.Builder().add("0", 1, 1, 500).build(),
        )
        val longTokens = longTok.tokenize("f", longAmbiguous)
        assertTrue(longTokens.size == 600 && longTokens.all { it.term == "xy" })
    }

    @Test
    fun nBestEmitsAlternativeLatticePathsAndPositionLengths() {
        val tok = sampleModel(nBestCost = 300)
        // Best for "abcd" is "ab" + "cd" (cost ~215), N-best delta for "abcd" is 475-215 = 260 <= 300
        val tokens = tok.tokenize("f", "abcd")
        assertEquals(setOf("ab", "cd", "abcd"), tokens.map { it.term }.toSet())
        val compound = tokens.first { it.term == "abcd" }
        assertEquals(0, compound.position)
        assertEquals(2, compound.positionLength)
        val firstPart = tokens.first { it.term == "ab" }
        assertEquals(0, firstPart.position)
        assertEquals(1, firstPart.positionLength)

        val dot = tok.formatDot("abcd")
        assertFalse(dot.isEmpty())
    }
}
