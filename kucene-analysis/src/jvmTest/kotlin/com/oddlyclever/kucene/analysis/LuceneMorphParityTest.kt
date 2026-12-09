package com.oddlyclever.kucene.analysis.morph

import org.apache.lucene.analysis.morph.BinaryDictionary
import org.apache.lucene.analysis.morph.BinaryDictionaryWriter
import org.apache.lucene.analysis.morph.CharacterDefinition as LuceneCharacterDefinition
import org.apache.lucene.analysis.morph.CharacterDefinitionWriter
import org.apache.lucene.analysis.morph.ConnectionCosts as LuceneConnectionCosts
import org.apache.lucene.analysis.morph.ConnectionCostsWriter
import org.apache.lucene.analysis.morph.DictionaryEntryWriter
import org.apache.lucene.analysis.morph.GraphvizFormatter as LuceneGraphvizFormatter
import org.apache.lucene.analysis.morph.MorphData as LuceneMorphData
import org.apache.lucene.analysis.morph.Token as LuceneMorphToken
import org.apache.lucene.analysis.morph.TokenInfoFST
import org.apache.lucene.analysis.morph.TokenType as LuceneTokenType
import org.apache.lucene.analysis.morph.ViterbiNBest as LuceneViterbiNBest
import org.apache.lucene.store.DataOutput
import org.apache.lucene.util.IntsRefBuilder
import org.apache.lucene.util.fst.FST
import org.apache.lucene.util.fst.FSTCompiler
import org.apache.lucene.util.fst.PositiveIntOutputs
import java.io.OutputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneMorphParityTest {
    private class TestMorphData(private val buf: ByteBuffer) : LuceneMorphData {
        override fun getLeftId(morphId: Int): Int = buf.getShort(morphId).toInt()
        override fun getRightId(morphId: Int): Int = buf.getShort(morphId + 2).toInt()
        override fun getWordCost(morphId: Int): Int = buf.getShort(morphId + 4).toInt()
    }

    private class TestBinaryDictionary(dir: Path) : BinaryDictionary<TestMorphData>(
        { Files.newInputStream(dir.resolve(TestBinaryDictionary::class.java.name.replace('.', '/') + TARGETMAP_FILENAME_SUFFIX)) },
        { Files.newInputStream(dir.resolve(TestBinaryDictionary::class.java.name.replace('.', '/') + DICT_FILENAME_SUFFIX)) },
        "TM",
        "DC",
        1,
    ) {
        private val morphData = TestMorphData(buffer)
        override fun getMorphAttributes(): TestMorphData = morphData
    }

    private class TestConnectionCosts(dir: Path) : LuceneConnectionCosts(
        { Files.newInputStream(dir.resolve(TestConnectionCosts::class.java.name.replace('.', '/') + FILENAME_SUFFIX)) },
        "CC",
        1,
    )

    private class TestCharacterDefinition(dir: Path) : LuceneCharacterDefinition(
        { Files.newInputStream(dir.resolve(TestCharacterDefinition::class.java.name.replace('.', '/') + FILENAME_SUFFIX)) },
        "CD",
        1,
        2,
    )

    private class TestTokenInfoFST(fst: FST<Long>) : TokenInfoFST(fst, 0x00FF, 0)

    private class TestEntryWriter : DictionaryEntryWriter(4096) {
        override fun putEntry(entry: Array<String>): Int {
            val leftId = entry[1].toInt().toShort()
            val rightId = entry[2].toInt().toShort()
            val wordCost = entry[3].toInt().toShort()
            val pos = buffer.position()
            buffer.putShort(leftId)
            buffer.putShort(rightId)
            buffer.putShort(wordCost)
            return pos
        }

        override fun writePosDict(bos: OutputStream, out: DataOutput) {
            out.writeVInt(0)
        }
    }

    private class TestDictWriter : BinaryDictionaryWriter<TestBinaryDictionary>(
        TestBinaryDictionary::class.java,
        TestEntryWriter(),
    ) {
        fun record(sourceId: Int, wordId: Int) = addMapping(sourceId, wordId)
        override fun write(baseDir: Path) = write(baseDir, "TM", "PD", "DC", 1)
    }

    private class LuceneRunner(
        fst: TokenInfoFST,
        private val sysDict: TestBinaryDictionary,
        costs: LuceneConnectionCosts,
        private val charDef: TestCharacterDefinition,
        private val unkWordIds: IntArray,
        nBestCost: Int,
        private val dot: LuceneGraphvizFormatter<TestMorphData>? = null,
    ) : LuceneViterbiNBest<LuceneMorphToken, TestMorphData>(
        fst,
        fst.getBytesReader(),
        sysDict,
        null,
        null,
        null,
        costs,
    ) {
        init {
            dictionaryMap[LuceneTokenType.KNOWN] = sysDict
            dictionaryMap[LuceneTokenType.UNKNOWN] = sysDict
            setNBestCost(nBestCost)
        }

        override fun processUnknownWord(anyMatches: Boolean, posData: Position): Int {
            val ch = buffer.get(pos)
            if (ch == -1) return 0
            val c = ch.toChar()
            if (!anyMatches || charDef.isInvoke(c)) {
                val cat = charDef.getCharacterClass(c)
                var unkLen = 1
                if (charDef.isGroup(c)) {
                    var k = pos + 1
                    while (true) {
                        val nxt = buffer.get(k)
                        if (nxt == -1 || unkLen >= MAX_UNKNOWN_WORD_LENGTH || charDef.getCharacterClass(nxt.toChar()) != cat) {
                            break
                        }
                        unkLen++
                        k++
                    }
                }
                val id = unkWordIds[cat.toInt() and 0xFF]
                add(sysDict.morphAttributes, posData, pos, pos + unkLen, id, LuceneTokenType.UNKNOWN, false)
                return unkLen
            }
            return 0
        }

        override fun registerNode(node: Int, fragment: CharArray) {
            val left = lattice.getNodeLeft(node)
            val right = lattice.getNodeRight(node)
            val absLeft = lattice.rootBase + left
            val absRight = lattice.rootBase + right
            pending.add(object : LuceneMorphToken(fragment, left, right - left, absLeft, absRight, lattice.getNodeDicType(node)) {})
        }

        override fun backtrace(endPosData: Position, fromIDX: Int) {
            val endPos = endPosData.pos
            if (dot != null) {
                val fragment = buffer.get(lastBackTracePos, endPos - lastBackTracePos)
                dot.onBacktrace({ t -> dictionaryMap[t] }, positions, lastBackTracePos, endPosData, fromIDX, fragment, end)
            }
            if (endPos == lastBackTracePos) return
            var p = endPos
            var idx = fromIDX
            while (p > lastBackTracePos) {
                val pd = positions.get(p)
                val bp = pd.getBackPos(idx)
                val bw = pd.getBackWordPos(idx)
                val len = p - bw
                if (len > 0) {
                    val slice = buffer.get(bw, len)
                    pending.add(object : LuceneMorphToken(slice, 0, len, bw, p, pd.getBackType(idx)) {})
                }
                idx = pd.getBackIndex(idx)
                p = bp
            }
            lastBackTracePos = endPos
            positions.freeBefore(endPos)
        }

        fun runAll(text: String): List<String> {
            buffer.reset(StringReader(text))
            resetState()
            val out = ArrayList<String>()
            while (pending.isNotEmpty() || !end) {
                if (pending.isEmpty()) forward()
                while (pending.isNotEmpty()) {
                    val t = pending.removeAt(pending.lastIndex)
                    out.add("${t.surfaceFormString}@${t.startOffset}..${t.endOffset}:${t.positionLength}:${t.type}")
                }
            }
            return out
        }
    }

    @Test
    fun viterbiAndNBestMatchLucene106MorphEngineExactly() {
        val dir = Files.createTempDirectory("kucene-morph-parity")
        try {
            val entries = listOf(
                Triple("ab", 1, 1) to 100,
                Triple("abcd", 1, 1) to 450,
                Triple("cd", 2, 2) to 100,
                Triple("ef", 3, 3) to 100,
                Triple("x", 1, 1) to 80,
                Triple("xy", 1, 1) to 100,
                Triple("y", 1, 1) to 80,
            ).sortedBy { it.first.first }

            val dictWriter = TestDictWriter()
            val fstCompiler = FSTCompiler.Builder(FST.INPUT_TYPE.BYTE2, PositiveIntOutputs.getSingleton()).build()
            val scratch = IntsRefBuilder()
            var srcId = 0
            for ((triple, cost) in entries) {
                val (surface, l, r) = triple
                val wid = dictWriter.put(arrayOf(surface, l.toString(), r.toString(), cost.toString()))
                dictWriter.record(srcId, wid)
                scratch.grow(surface.length)
                scratch.setLength(surface.length)
                for (i in surface.indices) {
                    scratch.setIntAt(i, surface[i].code)
                }
                fstCompiler.add(scratch.get(), srcId.toLong())
                srcId++
            }
            // Also store unknown fallback entry at srcId (unrelated surface `\uFFFF` so FST never matches normal text)
            val unk0Id = dictWriter.put(arrayOf("\uFFFF0", "4", "4", "1000"))
            val unk1Id = dictWriter.put(arrayOf("\uFFFF1", "4", "4", "900"))
            dictWriter.write(dir)
            val fst = TestTokenInfoFST(FST.fromFSTReader(fstCompiler.compile(), fstCompiler.getFSTReader())!!)

            val ccWriter = ConnectionCostsWriter(TestConnectionCosts::class.java, 5, 5)
            for (f in 0 until 5) {
                for (b in 0 until 5) {
                    ccWriter.add(f, b, 500)
                }
            }
            ccWriter.add(0, 1, 10)
            ccWriter.add(1, 2, 5)
            ccWriter.add(2, 3, 5)
            ccWriter.add(3, 0, 10)
            ccWriter.add(1, 0, 10)
            ccWriter.add(0, 4, 50)
            ccWriter.add(4, 0, 50)
            ccWriter.add(4, 2, 10)
            ccWriter.add(2, 4, 10)
            ccWriter.add(1, 3, 15)
            ccWriter.write(dir, "CC", 1)

            val cdWriter = CharacterDefinitionWriter(
                TestCharacterDefinition::class.java,
                0.toByte(),
                2,
            ) { name -> if (name == "ALPHA") 1.toByte() else 0.toByte() }
            cdWriter.putInvokeDefinition("DEFAULT", 0, 0, 0)
            cdWriter.putInvokeDefinition("ALPHA", 1, 1, 0)
            for (c in 'a'..'z') cdWriter.putCharacterCategory(c.code, "ALPHA")
            cdWriter.write(dir, "CD", 1)

            val lDict = TestBinaryDictionary(dir)
            val lCosts = TestConnectionCosts(dir)
            val lCharDef = TestCharacterDefinition(dir)

            // Matching Kucene model
            val kSysDict = InMemoryMorphDictionary.Builder().apply {
                for ((triple, cost) in entries) add(triple.first, triple.second, triple.third, cost)
            }.build()
            val kUnkDict = InMemoryMorphDictionary.Builder()
                .add("0", 4, 4, 1000)
                .add("1", 4, 4, 900)
                .build()
            val kCosts = ConnectionCosts.fromMatrix(5, 5, defaultCost = 500) { set ->
                set(0, 1, 10)
                set(1, 2, 5)
                set(2, 3, 5)
                set(3, 0, 10)
                set(1, 0, 10)
                set(0, 4, 50)
                set(4, 0, 50)
                set(4, 2, 10)
                set(2, 4, 10)
                set(1, 3, 15)
            }
            val kCharDef = CharacterDefinition.Builder(2, defaultClass = 0)
                .setClassFlags(0, invoke = false, group = false)
                .setClassFlags(1, invoke = true, group = true)
                .setRange('a', 'z', 1)
                .build()

            for (nBestCost in listOf(0, 300)) {
                val kTok = MorphTokenizer(kSysDict, kCosts, kCharDef, kUnkDict, nBestCost = nBestCost)
                for (text in listOf("abcdef", "abcd", "xyab", "zzzzcd", "abcdefxy")) {
                    val lDot = LuceneGraphvizFormatter<TestMorphData>(lCosts)
                    val lRunner = LuceneRunner(fst, lDict, lCosts, lCharDef, intArrayOf(unk0Id, unk1Id), nBestCost, lDot)
                    val lOut = lRunner.runAll(text)
                    val kOut = kTok.analyze(text).map {
                        "${it.surfaceFormString()}@${it.startOffset}..${it.endOffset}:${it.positionLength}:${it.type}"
                    }
                    assertEquals(lOut, kOut, "Parity mismatch for '$text' (nBestCost=$nBestCost)")
                }
            }

            // Compare Graphviz DOT output verbatim on "abcdef"
            val lDot = LuceneGraphvizFormatter<TestMorphData>(lCosts)
            val lRunnerDot = LuceneRunner(fst, lDict, lCosts, lCharDef, intArrayOf(unk0Id, unk1Id), 0, lDot)
            lRunnerDot.runAll("abcdef")
            val kDot = MorphTokenizer(kSysDict, kCosts, kCharDef, kUnkDict).formatDot("abcdef")
            assertEquals(lDot.finish(), kDot)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
