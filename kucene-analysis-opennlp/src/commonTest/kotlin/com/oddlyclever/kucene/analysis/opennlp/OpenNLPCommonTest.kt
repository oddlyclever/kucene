package com.oddlyclever.kucene.analysis.opennlp

import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.SentenceAttribute
import com.oddlyclever.kucene.TypeAttribute
import com.oddlyclever.kucene.analysis.opennlp.model.ChunkerModel
import com.oddlyclever.kucene.analysis.opennlp.model.DictionaryLemmatizer
import com.oddlyclever.kucene.analysis.opennlp.model.LemmatizerME
import com.oddlyclever.kucene.analysis.opennlp.model.POSModel
import com.oddlyclever.kucene.analysis.opennlp.model.SentenceModel
import com.oddlyclever.kucene.analysis.opennlp.model.Span
import com.oddlyclever.kucene.analysis.opennlp.model.TokenNameFinderModel
import com.oddlyclever.kucene.analysis.opennlp.model.TokenizerModel
import com.oddlyclever.kucene.analysis.opennlp.tools.NLPNERTaggerOp
import com.oddlyclever.kucene.analysis.opennlp.tools.NLPSentenceDetectorOp
import com.oddlyclever.kucene.analysis.opennlp.tools.NLPTokenizerOp
import com.oddlyclever.kucene.analysis.opennlp.tools.OpenNLPOpsFactory
import com.oddlyclever.kucene.store.ClasspathResourceLoader
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OpenNLPCommonTest {
    @Test
    fun syntheticZipModelsExecuteEndToEndOnAllTargets() {
        val sentZip = buildZip(
            mapOf(
                "manifest.properties" to """
                    Manifest-Version=1.0
                    Language=en
                    eosCharacters=.!?
                    useTokenEnd=true
                    factory=opennlp.tools.sentdetect.SentenceDetectorFactory
                """.trimIndent().encodeToByteArray(),
                "sent.model" to encodeGisModel(
                    outcomes = arrayOf("s", "n"),
                    patterns = listOf("1 0"),
                    predicates = arrayOf("eos=."),
                    weights = doubleArrayOf(5.0),
                ),
            ),
        )
        val tokZip = buildZip(
            mapOf(
                "manifest.properties" to """
                    Manifest-Version=1.0
                    Language=en
                    useAlphaNumericOptimization=false
                    factory=opennlp.tools.tokenize.TokenizerFactory
                """.trimIndent().encodeToByteArray(),
                "token.model" to encodeGisModel(
                    outcomes = arrayOf("F", "T"),
                    patterns = listOf("1 1"),
                    predicates = arrayOf("f1=."),
                    weights = doubleArrayOf(6.0),
                ),
            ),
        )
        val posZip = buildZip(
            mapOf(
                "manifest.properties" to """
                    Manifest-Version=1.0
                    Language=en
                    BeamSize=2
                    factory=opennlp.tools.postag.POSTaggerFactory
                """.trimIndent().encodeToByteArray(),
                "generator.featuregen" to """
                    <featureGenerators cache="true" name="posTagger">
                      <generator class="opennlp.tools.util.featuregen.TokenFeatureGeneratorFactory"/>
                    </featureGenerators>
                """.trimIndent().encodeToByteArray(),
                "pos.model" to encodeGisModel(
                    outcomes = arrayOf("NN", "."),
                    patterns = listOf("1 0 1"),
                    predicates = arrayOf("w=."),
                    weights = doubleArrayOf(-5.0, 5.0),
                ),
            ),
        )
        val chunkZip = buildZip(
            mapOf(
                "manifest.properties" to """
                    Manifest-Version=1.0
                    Language=en
                    BeamSize=2
                    factory=opennlp.tools.chunker.ChunkerFactory
                """.trimIndent().encodeToByteArray(),
                "chunker.model" to encodeGisModel(
                    outcomes = arrayOf("B-NP", "O"),
                    patterns = listOf("1 0 1"),
                    predicates = arrayOf("t0=."),
                    weights = doubleArrayOf(-5.0, 5.0),
                ),
            ),
        )
        val nerZip = buildZip(
            mapOf(
                "manifest.properties" to """
                    Manifest-Version=1.0
                    Language=en
                    BeamSize=2
                    sequenceCodecImplName=opennlp.tools.namefind.BioCodec
                    factory=opennlp.tools.namefind.TokenNameFinderFactory
                """.trimIndent().encodeToByteArray(),
                "generator.featuregen" to """
                    <featureGenerators cache="true" name="nameFinder">
                      <generator class="opennlp.tools.util.featuregen.TokenFeatureGeneratorFactory"/>
                      <generator class="opennlp.tools.util.featuregen.PreviousMapFeatureGeneratorFactory"/>
                    </featureGenerators>
                """.trimIndent().encodeToByteArray(),
                "nameFinder.model" to encodePerceptronModel(
                    outcomes = arrayOf("other", "person-start"),
                    patterns = listOf("1 0 1"),
                    predicates = arrayOf("w=ada"),
                    weights = doubleArrayOf(-3.0, 3.0),
                ),
            ),
        )
        val lemmas = "dogs\tNN\tdog\nruns\tNN\trun\n".encodeToByteArray()

        OpenNLPOpsFactory.clearModels()
        val loader = ClasspathResourceLoader(
            resources = mapOf(
                "s.bin" to sentZip,
                "t.bin" to tokZip,
                "p.bin" to posZip,
                "c.bin" to chunkZip,
                "n.bin" to nerZip,
                "l.dict" to lemmas,
            ),
        )

        val analyzer = OpenNLPAnalyzer.builder(loader)
            .withTokenizer("s.bin", "t.bin")
            .withPOSTagger("p.bin")
            .withLemmatizer(dictionary = "l.dict")
            .withTypeAsPayload()
            .build()

        val stream = analyzer.tokenStream("body", "Ada runs. Dogs.")
        val termAtt = stream.addAttribute(CharTermAttribute::class)
        val typeAtt = stream.addAttribute(TypeAttribute::class)
        val sentAtt = stream.addAttribute(SentenceAttribute::class)
        val gotTerms = ArrayList<String>()
        val gotTypes = ArrayList<String>()
        val gotSents = ArrayList<Int>()
        stream.reset()
        while (stream.incrementToken()) {
            gotTerms.add(termAtt.toString())
            gotTypes.add(typeAtt.type())
            gotSents.add(sentAtt.getSentenceIndex())
        }
        stream.end()
        stream.close()

        assertEquals(listOf("Ada", "run", ".", "dog", "."), gotTerms)
        assertEquals(listOf("NN", "NN", ".", "NN", "."), gotTypes)
        assertEquals(listOf(0, 0, 0, 1, 1), gotSents)

        // Verify Chunker & Perceptron NER
        val chunker = ChunkerModel(chunkZip)
        assertEquals("opennlp.tools.chunker.ChunkerFactory", chunker.manifest["factory"])
        val nerOp = NLPNERTaggerOp(TokenNameFinderModel(nerZip))
        val spans = nerOp.getNames(arrayOf("Ada", "wrote", "code"))
        assertEquals(1, spans.size)
        assertEquals(Span(0, 1, "person", spans[0].prob), spans[0])
        nerOp.reset()

        // Verify Shortest Edit Script decoding & BreakIterator contract
        assertEquals("be", LemmatizerME.decodeShortestEditScript("were", "R3wbD2eD1r"))
        assertEquals("lay", LemmatizerME.decodeShortestEditScript("laid", "R1iyD0d"))
        assertEquals("run", LemmatizerME.decodeShortestEditScript("runs", "D0s"))

        val bi = OpenNLPSentenceBreakIterator(NLPSentenceDetectorOp(SentenceModel(sentZip)))
        bi.setText("First. Second.")
        assertEquals(0, bi.first())
        assertEquals(7, bi.next())
        assertEquals(14, bi.next())
        assertEquals(OpenNLPSentenceBreakIterator.DONE, bi.next())

        // Verify RFC 1951 DEFLATE-compressed .bin ZIP archive across JVM, Native, JS, and WasmJS
        val deflatedSentZip = byteArrayOf(
            80, 75, 3, 4, 20, 0, 0, 0, 8, 0, 0xD3.toByte(), 81, 0x90.toByte(), 93, 0xD0.toByte(),
            0xB8.toByte(), 68, 0xD4.toByte(), 108, 0, 0, 0, 125, 0, 0, 0, 19, 0, 0, 0, 109, 97, 110,
            105, 102, 101, 115, 116, 46, 112, 114, 111, 112, 101, 114, 116, 105, 101, 115, 37,
            0x8B.toByte(), 59, 14, 0xC2.toByte(), 64, 12, 5, 123, 0xDF.toByte(), 0x82.toByte(), 3, 96,
            0xC1.toByte(), 1, 44, 10, 62, 21, 84, 32, 0xFA.toByte(), 0xD5.toByte(), 0xE6.toByte(), 37,
            68, 68, 118, 100, 123, 11, 110, 0xCF.toByte(), 10, 0xBA.toByte(), 55, 0x9A.toByte(), 121,
            0xB7.toByte(), 0xA2.toByte(), 0xF3.toByte(), 0x88.toByte(), 0xC8.toByte(), 0xED.toByte(), 19,
            30, 0xB3.toByte(), 0xA9.toByte(), 0xEC.toByte(), 121, 71, 0xD7.toByte(), 0xA2.toByte(), 83,
            43, 19, 4, 74, 0xB0.toByte(), 56, 0xBE.toByte(), 0x8A.toByte(), 0x97.toByte(), 0x9A.toByte(),
            61, 16, 0xDE.toByte(), 28, 0xA8.toByte(), 5, 30, 0xF6.toByte(), 0x86.toByte(), 0x9E.toByte(),
            117, 0x90.toByte(), 0xF4.toByte(), 6, 26, 0xBB.toByte(), 52, 0xFF.toByte(), 0x88.toByte(),
            0xAD.toByte(), 80, 93, 86, 78, 0xB3.toByte(), 37, 56, 0xA0.toByte(), 57, 32, 81,
            0x93.toByte(), 0xEF.toByte(), 125, 66, 43, 78, 63, 52, 0xBF.toByte(), 0xFC.toByte(), 15,
            0xF4.toByte(), 5, 80, 75, 3, 4, 20, 0, 0, 0, 8, 0, 0xD3.toByte(), 81, 0x90.toByte(), 93,
            70, 123, 0xD7.toByte(), 0xDD.toByte(), 41, 0, 0, 0, 55, 0, 0, 0, 10, 0, 0, 0, 115, 101,
            110, 116, 46, 109, 111, 100, 101, 108, 99, 96, 118, 0xF7.toByte(), 12, 102, 96, 96, 96,
            0xB4.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 3, 76, 12, 0x8C.toByte(), 0xC5.toByte(),
            12, 0x8C.toByte(), 121, 32, 81, 6, 102, 67, 5, 3, 48, 0x83.toByte(), 53, 53,
            0xBF.toByte(), 0xD8.toByte(), 86, 0xCF.toByte(), 65, 4, 0xA2.toByte(), 4, 0, 80, 75, 1,
            2, 20, 3, 20, 0, 0, 0, 8, 0, 0xD3.toByte(), 81, 0x90.toByte(), 93, 0xD0.toByte(),
            0xB8.toByte(), 68, 0xD4.toByte(), 108, 0, 0, 0, 125, 0, 0, 0, 19, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0x80.toByte(), 1, 0, 0, 0, 0, 109, 97, 110, 105, 102, 101, 115, 116, 46, 112,
            114, 111, 112, 101, 114, 116, 105, 101, 115, 80, 75, 1, 2, 20, 3, 20, 0, 0, 0, 8, 0,
            0xD3.toByte(), 81, 0x90.toByte(), 93, 70, 123, 0xD7.toByte(), 0xDD.toByte(), 41, 0, 0, 0,
            55, 0, 0, 0, 10, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x80.toByte(), 1, 0x9D.toByte(), 0,
            0, 0, 115, 101, 110, 116, 46, 109, 111, 100, 101, 108, 80, 75, 5, 6, 0, 0, 0, 0, 2, 0, 2,
            0, 121, 0, 0, 0, 0xEE.toByte(), 0, 0, 0, 0, 0,
        )
        val deflatedDetector = NLPSentenceDetectorOp(SentenceModel(deflatedSentZip))
        val detected = deflatedDetector.splitSentences("One. Two.")
        assertEquals(2, detected.size)
        assertEquals(Span(0, 4), detected[0])
        assertEquals(Span(5, 9), detected[1])
    }

    @Test
    fun failFastOnUnsupportedCustomFactories() {
        val badModel = buildZip(
            mapOf(
                "manifest.properties" to "factory=com.example.CustomFactory\n".encodeToByteArray(),
                "sent.model" to encodeGisModel(arrayOf("s", "n"), emptyList(), emptyArray(), doubleArrayOf()),
            ),
        )
        assertFailsWith<IllegalArgumentException> { SentenceModel(badModel) }
        assertTrue(NLPTokenizerOp().getTerms("hello").single() == Span(0, 5))
        assertContentEquals(
            arrayOf("O"),
            DictionaryLemmatizer("a\tNN\tb\n".encodeToByteArray()).lemmatize(arrayOf("z"), arrayOf("NN")),
        )
    }

    private fun encodeGisModel(
        outcomes: Array<String>,
        patterns: List<String>,
        predicates: Array<String>,
        weights: DoubleArray,
    ): ByteArray {
        val out = ByteSink()
        out.writeUTF("GIS")
        out.writeInt(1)
        out.writeDouble(1.0)
        encodeCommonBody(out, outcomes, patterns, predicates, weights)
        return out.toByteArray()
    }

    private fun encodePerceptronModel(
        outcomes: Array<String>,
        patterns: List<String>,
        predicates: Array<String>,
        weights: DoubleArray,
    ): ByteArray {
        val out = ByteSink()
        out.writeUTF("Perceptron")
        encodeCommonBody(out, outcomes, patterns, predicates, weights)
        return out.toByteArray()
    }

    private fun encodeCommonBody(
        out: ByteSink,
        outcomes: Array<String>,
        patterns: List<String>,
        predicates: Array<String>,
        weights: DoubleArray,
    ) {
        out.writeInt(outcomes.size)
        outcomes.forEach(out::writeUTF)
        out.writeInt(patterns.size)
        patterns.forEach(out::writeUTF)
        out.writeInt(predicates.size)
        predicates.forEach(out::writeUTF)
        weights.forEach(out::writeDouble)
    }

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val localData = ByteSink()
        val centralDir = ByteSink()
        var count = 0
        for ((name, content) in entries) {
            val nameBytes = name.encodeToByteArray()
            val localOffset = localData.size
            // Local header
            localData.writeIntLE(0x04034B50)
            localData.writeShortLE(20)
            localData.writeShortLE(0)
            localData.writeShortLE(0) // STORED
            localData.writeShortLE(0)
            localData.writeShortLE(0)
            localData.writeIntLE(0)
            localData.writeIntLE(content.size)
            localData.writeIntLE(content.size)
            localData.writeShortLE(nameBytes.size)
            localData.writeShortLE(0)
            localData.writeBytes(nameBytes)
            localData.writeBytes(content)

            // Central directory header
            centralDir.writeIntLE(0x02014B50)
            centralDir.writeShortLE(20)
            centralDir.writeShortLE(20)
            centralDir.writeShortLE(0)
            centralDir.writeShortLE(0)
            centralDir.writeShortLE(0)
            centralDir.writeShortLE(0)
            centralDir.writeIntLE(0)
            centralDir.writeIntLE(content.size)
            centralDir.writeIntLE(content.size)
            centralDir.writeShortLE(nameBytes.size)
            centralDir.writeShortLE(0)
            centralDir.writeShortLE(0)
            centralDir.writeShortLE(0)
            centralDir.writeShortLE(0)
            centralDir.writeIntLE(0)
            centralDir.writeIntLE(localOffset)
            centralDir.writeBytes(nameBytes)
            count++
        }
        val cdOffset = localData.size
        val cdBytes = centralDir.toByteArray()
        localData.writeBytes(cdBytes)
        // EOCD
        localData.writeIntLE(0x06054B50)
        localData.writeShortLE(0)
        localData.writeShortLE(0)
        localData.writeShortLE(count)
        localData.writeShortLE(count)
        localData.writeIntLE(cdBytes.size)
        localData.writeIntLE(cdOffset)
        localData.writeShortLE(0)
        return localData.toByteArray()
    }

    private class ByteSink {
        private var buf = ByteArray(256)
        var size = 0
            private set

        private fun ensure(extra: Int) {
            if (size + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + extra))
        }

        fun writeByte(v: Int) {
            ensure(1)
            buf[size++] = v.toByte()
        }

        fun writeBytes(src: ByteArray) {
            ensure(src.size)
            src.copyInto(buf, size)
            size += src.size
        }

        fun writeShortLE(v: Int) {
            writeByte(v and 0xFF)
            writeByte((v ushr 8) and 0xFF)
        }

        fun writeIntLE(v: Int) {
            writeByte(v and 0xFF)
            writeByte((v ushr 8) and 0xFF)
            writeByte((v ushr 16) and 0xFF)
            writeByte((v ushr 24) and 0xFF)
        }

        fun writeInt(v: Int) {
            writeByte((v ushr 24) and 0xFF)
            writeByte((v ushr 16) and 0xFF)
            writeByte((v ushr 8) and 0xFF)
            writeByte(v and 0xFF)
        }

        fun writeDouble(d: Double) {
            val bits = d.toRawBits()
            for (shift in 56 downTo 0 step 8) {
                writeByte(((bits ushr shift) and 0xFFL).toInt())
            }
        }

        fun writeUTF(s: String) {
            val utf = s.encodeToByteArray()
            writeByte((utf.size ushr 8) and 0xFF)
            writeByte(utf.size and 0xFF)
            writeBytes(utf)
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}
