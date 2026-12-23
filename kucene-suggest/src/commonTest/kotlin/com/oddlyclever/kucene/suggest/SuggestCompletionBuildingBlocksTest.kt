package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.analysis.WhitespaceAnalyzer
import com.oddlyclever.kucene.compat.lucene.OfflineSorter
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.Operations
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SuggestCompletionBuildingBlocksTest {

    @Test
    fun dictionaryAndInputIteratorAndLookupBaseContract() {
        val entries = listOf(
            SuggestEntry("alpha", 10L, payload = byteArrayOf(1, 2), contexts = setOf("c1")),
            SuggestEntry("alpine", 20L, payload = byteArrayOf(3), contexts = emptySet()),
            SuggestEntry("beta", 5L),
        )
        val dict: Dictionary = object : Dictionary {
            override fun iterator(): Iterator<SuggestEntry> = entries.iterator()
        }

        val entryIter: InputIterator = dict.getEntryIterator()
        assertTrue(entryIter.hasPayloads)
        assertTrue(entryIter.hasContexts)
        assertEquals(0L, entryIter.weight())
        assertNull(entryIter.payload())
        assertTrue(entryIter.contexts().isEmpty())

        val first = entryIter.next()
        assertNotNull(first)
        assertEquals("alpha", first.term)
        assertEquals(10L, entryIter.weight())
        assertContentEquals(byteArrayOf(1, 2), entryIter.payload())
        assertEquals(setOf("c1"), entryIter.contexts())

        assertEquals(20L, entryIter.next()?.weight)
        assertEquals(5L, entryIter.next()?.weight)
        assertNull(entryIter.next())

        assertFalse(InputIterator.EMPTY.hasPayloads)
        assertFalse(InputIterator.EMPTY.hasContexts)
        assertNull(InputIterator.EMPTY.next())

        val lookup = object : Lookup() {
            private val stored = ArrayList<SuggestEntry>()

            override fun ramBytesUsed(): Long = stored.size.toLong() * 32L

            override fun getCount(): Long = stored.size.toLong()

            override fun build(inputIterator: InputIterator) {
                stored.clear()
                while (true) {
                    val item = inputIterator.next() ?: break
                    stored.add(item)
                }
            }

            override fun lookup(
                key: CharSequence,
                contexts: Set<String>?,
                onlyMorePopular: Boolean,
                num: Int,
            ): List<LookupResult> {
                val prefix = key.toString()
                return stored
                    .asSequence()
                    .filter { it.term.startsWith(prefix) }
                    .filter { contexts == null || it.contexts.any(contexts::contains) }
                    .sortedByDescending { it.weight }
                    .take(num)
                    .map { LookupResult(it.term, it.weight, it.payload, contexts = it.contexts) }
                    .toList()
            }

            override fun store(output: DataOutput): Boolean = false

            override fun load(input: DataInput): Boolean = false
        }

        lookup.build(dict)
        assertEquals(3L, lookup.getCount())
        assertEquals(96L, lookup.ramBytesUsed())
        assertEquals(listOf("alpine", "alpha"), lookup.lookup("al", onlyMorePopular = false, num = 5).map { it.key })
        assertEquals(listOf("alpha"), lookup.lookup("al", contexts = setOf("c1"), onlyMorePopular = false, num = 5).map { it.key })
        assertNull(lookup.lookup("al", contextFilterQuery = BooleanQuery(emptyList()), num = 5, allTermsRequired = true, doHighlight = false))
        assertTrue(Lookup.CHARSEQUENCE_COMPARATOR.compare("ab", "abc") < 0)
        assertTrue(Lookup.CHARSEQUENCE_COMPARATOR.compare("abd", "abc") > 0)
        assertEquals(0, Lookup.CHARSEQUENCE_COMPARATOR.compare("abc", "abc"))
    }

    @Test
    fun suggestWordQueueOrdersByScoreAndFrequency() {
        val defaultQueue = SuggestWordQueue(2)
        defaultQueue.insertWithOverflow(SuggestWord("z", score = 0.5f, freq = 100))
        defaultQueue.insertWithOverflow(SuggestWord("a", score = 0.9f, freq = 1))
        defaultQueue.insertWithOverflow(SuggestWord("b", score = 0.9f, freq = 5))
        defaultQueue.insertWithOverflow(SuggestWord("c", score = 0.2f, freq = 999))

        val popped = ArrayList<String>()
        while (defaultQueue.size() > 0) {
            popped.add(defaultQueue.pop()!!.string)
        }
        // Min-heap pops worst retained first, leaving highest priority last.
        assertEquals(listOf("a", "b"), popped)

        val freqQueue = SuggestWordQueue(3, SuggestWordFrequencyComparator)
        freqQueue.insertWithOverflow(SuggestWord("lowFreq", score = 0.95f, freq = 2))
        freqQueue.insertWithOverflow(SuggestWord("tieB", score = 0.8f, freq = 10))
        freqQueue.insertWithOverflow(SuggestWord("tieA", score = 0.8f, freq = 10))
        freqQueue.insertWithOverflow(SuggestWord("topFreq", score = 0.3f, freq = 50))

        val freqPopped = ArrayList<String>()
        while (freqQueue.size() > 0) {
            freqPopped.add(freqQueue.pop()!!.string)
        }
        assertEquals(listOf("tieB", "tieA", "topFreq"), freqPopped)
    }

    @Test
    fun inMemoryAndExternalRefSortersSortAndCleanUp() {
        val inMem = InMemorySorter()
        inMem.add(BytesRef.fromUtf8("cherry"))
        inMem.add(BytesRef.fromUtf8("apple"))
        inMem.add(BytesRef.fromUtf8("banana"))
        assertEquals(OfflineSorter.DEFAULT_COMPARATOR, inMem.getComparator())

        val memIter = inMem.iterator()
        val memOut = ArrayList<String>()
        while (true) {
            memOut.add(memIter.next()?.utf8ToString() ?: break)
        }
        assertEquals(listOf("apple", "banana", "cherry"), memOut)
        assertFailsWith<IllegalStateException> { inMem.add(BytesRef.fromUtf8("date")) }

        val dir = ByteArrayDirectory()
        val revComparator = Comparator<BytesRef> { a, b -> b.compareTo(a) }
        val extSorter = ExternalRefSorter(OfflineSorter(dir, "ext", comparator = revComparator))
        extSorter.add(BytesRef.fromUtf8("alpha"))
        extSorter.add(BytesRef.fromUtf8("gamma"))
        extSorter.add(BytesRef.fromUtf8("beta"))
        assertEquals(revComparator, extSorter.getComparator())

        val extIter = extSorter.iterator()
        val extOut = ArrayList<String>()
        while (true) {
            extOut.add(extIter.next()?.utf8ToString() ?: break)
        }
        assertEquals(listOf("gamma", "beta", "alpha"), extOut)
        assertFailsWith<IllegalStateException> { extSorter.add(BytesRef.fromUtf8("delta")) }

        extSorter.close()
        assertEquals(0, dir.listAll().size)
    }

    @Test
    fun fstCompletionBuilderAndFSTCompletionSupportBucketsExactFirstAndAlphabetical() {
        assertFailsWith<IllegalArgumentException> { FSTCompletionBuilder(buckets = 0, sorter = InMemorySorter(), suffixRamLimitMB = 1.0) }
        assertFailsWith<IllegalArgumentException> { FSTCompletionBuilder(buckets = 256, sorter = InMemorySorter(), suffixRamLimitMB = 1.0) }
        assertFailsWith<IllegalArgumentException> { FSTCompletionBuilder(buckets = 5, sorter = InMemorySorter(), suffixRamLimitMB = 0.0) }

        val emptyCompletion = FSTCompletionBuilder().build()
        assertNull(emptyCompletion.getFST())
        assertEquals(0, emptyCompletion.getBucketCount())
        assertEquals(-1, emptyCompletion.getBucket("anything"))
        assertTrue(emptyCompletion.lookup("anything", 5).isEmpty())

        val builder = FSTCompletionBuilder()
        assertFailsWith<IllegalArgumentException> { builder.add(BytesRef.fromUtf8("bad"), -1) }
        assertFailsWith<IllegalArgumentException> { builder.add(BytesRef.fromUtf8("bad"), FSTCompletionBuilder.DEFAULT_BUCKETS) }

        builder.add(BytesRef.fromUtf8("car"), 2)
        builder.add(BytesRef.fromUtf8("cart"), 8)
        builder.add(BytesRef.fromUtf8("card"), 5)
        builder.add(BytesRef.fromUtf8("card"), 5) // duplicate in same bucket should dedup
        builder.add(BytesRef.fromUtf8("cat"), 9)

        val completion = builder.build()
        assertNotNull(completion.getFST())
        assertEquals(4, completion.getBucketCount())
        assertEquals(2, completion.getBucket("car"))
        assertEquals(9, completion.getBucket("cat"))
        assertEquals(-1, completion.getBucket("missing"))

        // exactFirst=true promotes exact "car" even though its bucket (2) is lower than "cart" (8).
        val exactFirstList = completion.lookup("car", 10)
        assertEquals(listOf("car/2", "cart/8", "card/5"), exactFirstList.map { it.toString() })

        // exactFirst=false keeps strictly highest bucket first.
        val weightOnly = FSTCompletion(completion.getFST(), higherWeightsFirst = true, exactFirst = false)
        assertEquals(listOf("cart/8", "card/5", "car/2"), weightOnly.lookup("car", 10).map { it.toString() })

        // higherWeightsFirst=false sorts alphabetically (UTF-8 byte order).
        val alphaOnly = FSTCompletion(completion.getFST(), higherWeightsFirst = false, exactFirst = false)
        assertEquals(listOf("car/2", "card/5", "cart/8"), alphaOnly.lookup("car", 10).map { it.toString() })

        assertEquals(listOf("cat/9", "cart/8"), completion.lookup("ca").take(2).map { it.toString() }.toList())
        assertTrue(completion.lookup("", 5).isEmpty())
    }

    @Test
    fun fstUtilIntersectsPrefixPathsWithAutomatonAndFst() {
        val compiler = FstCompiler(InputType.Byte1, PositiveIntOutputs)
        val sortedEntries = listOf(
            "abacus" to 10L,
            "ap" to 5L,
            "apple" to 25L,
            "apply" to 30L,
            "apricot" to 15L,
            "banana" to 40L,
        ).sortedBy { it.first }
        for ((term, value) in sortedEntries) {
            compiler.add(BytesRef.fromUtf8(term), value)
        }
        val fst = compiler.compileToFst()!!

        val exactPrefixAuto = Automata.makeString("ap")
        val exactPaths = FSTUtil.intersectPrefixPaths(exactPrefixAuto, fst)
        assertEquals(1, exactPaths.size)
        assertEquals("ap", exactPaths.single().input.get().ints.copyOf(exactPaths.single().input.length()).map { it.toChar() }.joinToString(""))
        assertEquals(5L, exactPaths.single().output)

        val rangeAuto = Operations.concatenate(
            Automata.makeString("ap"),
            Automata.makeCharRange('p'.code, 's'.code),
        )
        val rangePaths = FSTUtil.intersectPrefixPaths(rangeAuto, fst)
        val decoded = rangePaths.map { path ->
            val len = path.input.length()
            val text = buildString(len) {
                for (i in 0 until len) append(path.input.intAt(i).toChar())
            }
            text to path.output
        }.sortedBy { it.first }
        assertEquals(listOf("app" to 25L, "apr" to 15L), decoded)
    }

    @Test
    fun tstAutocompleteBuildsBalancedTreeAndCompletesPrefixes() {
        val tst = TSTAutocomplete()
        val root = TernaryTreeNode()
        val tokens = listOf("alpha", "alpine", "anchor", "beta", "bravo")
        val values = listOf(1L, 5L, 2L, 8L, 4L)
        tst.balancedTree(tokens, values, 0, tokens.lastIndex, root)

        val matches = tst.prefixCompletion(root, "al", 0)
        assertEquals(setOf("alpha", "alpine"), matches.mapNotNull { it.token }.toSet())
        assertTrue(root.sizeInBytes() > 0L)

        val arrRoot = TernaryTreeNode()
        tst.balancedTree(tokens.toTypedArray(), values.toTypedArray(), 0, tokens.lastIndex, arrRoot)
        tst.insert(arrRoot, "alps", "tag", 0)
        val afterInsert = tst.prefixCompletion(arrRoot, "al", 0)
        val byToken = afterInsert.associateBy { it.token!! }
        assertEquals(setOf("alpha", "alpine", "alps"), byToken.keys)
        assertEquals("tag", byToken.getValue("alps").value)
        assertTrue(tst.prefixCompletion(arrRoot, "zzz", 0).isEmpty())
    }

    @Test
    fun suggestStopFilterFactoryParsesFormatsAndCreatesFilters() {
        assertEquals("suggestStop", SuggestStopFilterFactory.NAME)
        assertEquals("wordset", SuggestStopFilterFactory.FORMAT_WORDSET)
        assertEquals("snowball", SuggestStopFilterFactory.FORMAT_SNOWBALL)

        assertFailsWith<IllegalArgumentException> {
            SuggestStopFilterFactory(mapOf("unknown" to "value"))
        }
        assertFailsWith<IllegalArgumentException> {
            SuggestStopFilterFactory(mapOf("format" to "wordset"))
        }

        val defaultFactory = SuggestStopFilterFactory(mapOf("ignoreCase" to "true"))
        assertTrue(defaultFactory.isIgnoreCase())
        assertEquals(SuggestStopFilterFactory.ENGLISH_STOP_WORDS, defaultFactory.getStopWords())
        val defaultAnalyzer = defaultFactory.create(WhitespaceAnalyzer)
        assertEquals(listOf("find"), defaultAnalyzer.tokenize("s", "find THE ").map { it.term })
        assertEquals(listOf("find", "THE"), defaultAnalyzer.tokenize("s", "find THE").map { it.term })

        val wordsetFactory = SuggestStopFilterFactory(
            mapOf("words" to "stop.txt", "format" to "wordset", "ignoreCase" to "true"),
        )
        wordsetFactory.inform {
            """
            # comment line
            FOO

            bar
            """.trimIndent()
        }
        assertEquals(setOf("foo", "bar"), wordsetFactory.getStopWords())
        assertEquals(listOf("baz"), wordsetFactory.create(WhitespaceAnalyzer).tokenize("s", "Foo baz bar ").map { it.term })

        val snowballFactory = SuggestStopFilterFactory(
            mapOf("words" to "snow.txt", "format" to "snowball", "ignoreCase" to "false"),
        )
        snowballFactory.inform {
            """
            | whole-line comment
            one   two | inline comment
            three
            """.trimIndent()
        }
        assertEquals(setOf("one", "two", "three"), snowballFactory.getStopWords())
        assertEquals(listOf("One", "four"), snowballFactory.create(WhitespaceAnalyzer).tokenize("s", "One two four three ").map { it.term })
    }
}
