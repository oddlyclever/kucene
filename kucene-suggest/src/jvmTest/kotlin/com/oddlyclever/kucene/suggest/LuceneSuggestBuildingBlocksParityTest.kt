package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.analysis.WhitespaceAnalyzer
import com.oddlyclever.kucene.compat.lucene.OfflineSorter
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.Operations
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.search.spell.SuggestWord as LuceneSuggestWord
import org.apache.lucene.search.spell.SuggestWordFrequencyComparator as LuceneSuggestWordFrequencyComparator
import org.apache.lucene.search.spell.SuggestWordQueue as LuceneSuggestWordQueue
import org.apache.lucene.search.suggest.InMemorySorter as LuceneInMemorySorter
import org.apache.lucene.search.suggest.InputIterator as LuceneInputIterator
import org.apache.lucene.search.suggest.Lookup as LuceneLookup
import org.apache.lucene.search.suggest.analyzing.FSTUtil as LuceneFSTUtil
import org.apache.lucene.search.suggest.analyzing.SuggestStopFilterFactory as LuceneSuggestStopFilterFactory
import org.apache.lucene.search.suggest.fst.ExternalRefSorter as LuceneExternalRefSorter
import org.apache.lucene.search.suggest.fst.FSTCompletion as LuceneFSTCompletion
import org.apache.lucene.search.suggest.fst.FSTCompletionBuilder as LuceneFSTCompletionBuilder
import org.apache.lucene.search.suggest.tst.TSTLookup as LuceneTSTLookup
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.OfflineSorter as LuceneOfflineSorter
import org.apache.lucene.util.ResourceLoader
import org.apache.lucene.util.automaton.Automata as LuceneAutomata
import org.apache.lucene.util.automaton.Operations as LuceneOperations
import org.apache.lucene.util.fst.FST as LuceneFST
import org.apache.lucene.util.fst.FSTCompiler as LuceneFSTCompiler
import org.apache.lucene.util.fst.PositiveIntOutputs as LucenePositiveIntOutputs
import org.apache.lucene.util.fst.Util as LuceneFstUtil
import java.io.ByteArrayInputStream
import java.io.StringReader
import kotlin.math.sign
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneSuggestBuildingBlocksParityTest {

    @Test
    fun suggestWordQueueAndLookupComparatorMatchLucene() {
        val samples = listOf(
            SuggestWord("gamma", 0.5f, 10),
            SuggestWord("alpha", 0.9f, 5),
            SuggestWord("beta", 0.9f, 20),
            SuggestWord("delta", 0.7f, 20),
            SuggestWord("ab", 0.9f, 20),
        )

        val kDefault = SuggestWordQueue(3)
        val lDefault = LuceneSuggestWordQueue(3)
        for (w in samples) {
            kDefault.insertWithOverflow(w)
            lDefault.insertWithOverflow(
                LuceneSuggestWord().apply {
                    string = w.string
                    score = w.score
                    freq = w.freq
                },
            )
        }
        val kPopped = generateSequence { kDefault.pop()?.string }.toList()
        val lPopped = generateSequence { lDefault.pop()?.string }.toList()
        assertEquals(lPopped, kPopped)

        val kFreq = SuggestWordQueue(3, SuggestWordFrequencyComparator)
        val lFreq = LuceneSuggestWordQueue(3, LuceneSuggestWordFrequencyComparator())
        for (w in samples) {
            kFreq.insertWithOverflow(w)
            lFreq.insertWithOverflow(
                LuceneSuggestWord().apply {
                    string = w.string
                    score = w.score
                    freq = w.freq
                },
            )
        }
        assertEquals(
            generateSequence { lFreq.pop()?.string }.toList(),
            generateSequence { kFreq.pop()?.string }.toList(),
        )

        val charPairs = listOf("a" to "b", "ab" to "abc", "abc" to "ab", "same" to "same", "ä" to "z")
        for ((x, y) in charPairs) {
            assertEquals(
                LuceneLookup.CHARSEQUENCE_COMPARATOR.compare(x, y).sign,
                Lookup.CHARSEQUENCE_COMPARATOR.compare(x, y).sign,
            )
        }
    }

    @Test
    fun inMemoryAndExternalRefSortersMatchLucene() {
        val inputs = listOf("zebra", "apple", "apricot", "mango", "banana", "apple")

        val kMem = InMemorySorter()
        val lMem = LuceneInMemorySorter(Comparator.naturalOrder())
        for (s in inputs) {
            kMem.add(BytesRef.fromUtf8(s))
            lMem.add(LuceneBytesRef(s))
        }
        val kMemIter = kMem.iterator()
        val lMemIter = lMem.iterator()
        val kMemList = generateSequence { kMemIter.next()?.utf8ToString() }.toList()
        val lMemList = generateSequence { lMemIter.next()?.utf8ToString() }.toList()
        assertEquals(lMemList, kMemList)

        val kDir = ByteArrayDirectory()
        val lDir = ByteBuffersDirectory()
        val revK = Comparator<BytesRef> { a, b -> b.compareTo(a) }
        val revL = Comparator<LuceneBytesRef> { a, b -> b.compareTo(a) }
        ExternalRefSorter(OfflineSorter(kDir, "p", comparator = revK)).use { kExt ->
            LuceneExternalRefSorter(LuceneOfflineSorter(lDir, "p", revL)).use { lExt ->
                for (s in inputs) {
                    kExt.add(BytesRef.fromUtf8(s))
                    lExt.add(LuceneBytesRef(s))
                }
                val kIter = kExt.iterator()
                val lIter = lExt.iterator()
                val kList = generateSequence { kIter.next()?.utf8ToString() }.toList()
                val lList = generateSequence { lIter.next()?.utf8ToString() }.toList()
                assertEquals(lList, kList)
            }
        }
    }

    @Test
    fun fstCompletionBuilderAndLookupMatchLucene() {
        val entries = listOf(
            "car" to 2,
            "cart" to 7,
            "card" to 5,
            "carbon" to 9,
            "care" to 5,
            "dog" to 6,
            "door" to 3,
        )

        val kBuilder = FSTCompletionBuilder()
        val lBuilder = LuceneFSTCompletionBuilder()
        for ((term, bucket) in entries) {
            kBuilder.add(BytesRef.fromUtf8(term), bucket)
            lBuilder.add(LuceneBytesRef(term), bucket)
        }
        val kDefault = kBuilder.build()
        val lDefault = lBuilder.build()

        assertEquals(lDefault.bucketCount, kDefault.getBucketCount())
        for (key in listOf("car", "cart", "missing", "")) {
            assertEquals(lDefault.getBucket(key), kDefault.getBucket(key))
        }

        for (higherWeights in listOf(true, false)) {
            for (exactFirst in listOf(true, false)) {
                val kComp = FSTCompletion(kDefault.getFST(), higherWeightsFirst = higherWeights, exactFirst = exactFirst)
                val lComp = LuceneFSTCompletion(lDefault.getFST(), higherWeights, exactFirst)
                for (query in listOf("ca", "car", "do", "zz")) {
                    val expected = lComp.lookup(query, 10).map { it.toString() }
                    val actual = kComp.lookup(query, 10).map { it.toString() }
                    assertEquals(expected, actual, "mismatch for query='$query' higherWeights=$higherWeights exactFirst=$exactFirst")
                }
            }
        }
    }

    @Test
    fun fstUtilIntersectPrefixPathsMatchesLucene() {
        val terms = listOf(
            "abacus" to 4L,
            "ap" to 5L,
            "apple" to 25L,
            "apply" to 30L,
            "apricot" to 15L,
            "apsis" to 18L,
            "banana" to 40L,
        ).sortedBy { it.first }

        val kCompiler = FstCompiler(InputType.Byte1, PositiveIntOutputs)
        val lOutputs = LucenePositiveIntOutputs.getSingleton()
        val lCompiler = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, lOutputs).build()
        val scratch = org.apache.lucene.util.IntsRefBuilder()
        for ((term, v) in terms) {
            kCompiler.add(BytesRef.fromUtf8(term), v)
            lCompiler.add(LuceneFstUtil.toIntsRef(LuceneBytesRef(term), scratch), v)
        }
        val kFst = kCompiler.compileToFst()!!
        val lFst = LuceneFST.fromFSTReader(lCompiler.compile(), lCompiler.getFSTReader())!!

        val kAuto = Operations.concatenate(Automata.makeString("ap"), Automata.makeCharRange('p'.code, 's'.code))
        val lAuto = LuceneOperations.concatenate(
            listOf(LuceneAutomata.makeString("ap"), LuceneAutomata.makeCharRange('p'.code, 's'.code)),
        )

        val kRes = FSTUtil.intersectPrefixPaths(kAuto, kFst)
            .map { path ->
                val ints = path.input.get()
                (0 until ints.length).map { ints.ints[ints.offset + it] } to path.output
            }
            .sortedBy { it.first.joinToString(",") }

        val lRes = LuceneFSTUtil.intersectPrefixPaths(lAuto, lFst)
            .map { path ->
                val ints = path.input().get()
                (0 until ints.length).map { ints.ints[ints.offset + it] } to path.output()
            }
            .sortedBy { it.first.joinToString(",") }

        assertEquals(lRes, kRes)
    }

    @Test
    fun tstAutocompleteAndStopFilterFactoryMatchLucene() {
        val entries = listOf(
            SuggestEntry("alpha", 10L),
            SuggestEntry("alpine", 30L),
            SuggestEntry("alps", 20L),
            SuggestEntry("anchor", 5L),
            SuggestEntry("beta", 40L),
        )
        val tst = TSTAutocomplete()
        val root = TernaryTreeNode()
        val sorted = entries.sortedBy { it.term }
        tst.balancedTree(sorted.map { it.term }, sorted.map { it.weight }, 0, sorted.lastIndex, root)
        val kTokens = tst.prefixCompletion(root, "al", 0).mapNotNull { it.token }.toSet()

        val lTstLookup = LuceneTSTLookup(ByteBuffersDirectory(), "tst")
        lTstLookup.build(
            object : LuceneInputIterator {
                private val iter = entries.iterator()
                private var current: SuggestEntry? = null
                override fun next(): LuceneBytesRef? = if (iter.hasNext()) {
                    iter.next().also { current = it }.let { LuceneBytesRef(it.term) }
                } else null
                override fun weight(): Long = current!!.weight
                override fun payload(): LuceneBytesRef? = null
                override fun hasPayloads(): Boolean = false
                override fun contexts(): MutableSet<LuceneBytesRef>? = null
                override fun hasContexts(): Boolean = false
            },
        )
        val lTokens = lTstLookup.lookup("al", false, 10).map { it.key.toString() }.toSet()
        assertEquals(lTokens, kTokens)

        fun tokenizeLucene(factory: LuceneSuggestStopFilterFactory, text: String): List<Triple<String, Int, Int>> {
            val tok = LuceneWhitespaceTokenizer().apply { setReader(StringReader(text)) }
            val ts = factory.create(tok)
            val termAttr = ts.addAttribute(CharTermAttribute::class.java)
            val posAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
            val offAttr = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var pos = -1
            val out = ArrayList<Triple<String, Int, Int>>()
            while (ts.incrementToken()) {
                pos += posAttr.positionIncrement
                out.add(Triple(termAttr.toString(), pos, offAttr.endOffset()))
            }
            ts.end()
            ts.close()
            return out
        }

        val configs = listOf(
            Triple(mapOf("ignoreCase" to "true"), emptyMap<String, String>(), listOf("find the", "find the ", "find THE popsicle")),
            Triple(
                mapOf("words" to "w.txt", "format" to "wordset", "ignoreCase" to "true"),
                mapOf("w.txt" to "# header\nalpha\nBETA\n"),
                listOf("ALPHA dog", "dog alpha ", "dog beta"),
            ),
            Triple(
                mapOf("words" to "s.txt", "format" to "snowball", "ignoreCase" to "false"),
                mapOf("s.txt" to "foo bar | comment\nbaz\n"),
                listOf("foo bar baz ", "Foo bar", "bar baz"),
            ),
        )
        for ((args, files, texts) in configs) {
            val kFactory = SuggestStopFilterFactory(args).apply { inform { name -> files.getValue(name) } }
            val lFactory = LuceneSuggestStopFilterFactory(HashMap(args)).apply {
                inform(
                    object : ResourceLoader {
                        override fun openResource(resource: String) =
                            ByteArrayInputStream(files.getValue(resource).toByteArray())

                        override fun <T> findClass(cname: String, expectedType: Class<T>): Class<out T> =
                            throw UnsupportedOperationException()
                    },
                )
            }
            assertEquals(lFactory.isIgnoreCase, kFactory.isIgnoreCase())
            val kAnalyzer = kFactory.create(WhitespaceAnalyzer)
            for (text in texts) {
                val expected = tokenizeLucene(lFactory, text)
                val actual = kAnalyzer.tokenize("s", text).map { Triple(it.term, it.position, it.endOffset) }
                assertEquals(expected, actual, "mismatch for args=$args text='$text'")
            }
        }
    }
}
