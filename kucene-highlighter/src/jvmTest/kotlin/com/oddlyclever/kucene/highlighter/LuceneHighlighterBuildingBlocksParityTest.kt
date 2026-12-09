package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.MemoryIndex
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.PostingsEnum
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.PostingsEnum as LucenePostingsEnum
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.MatchNoDocsQuery as LuceneMatchNoDocsQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.highlight.TermVectorLeafReader as LuceneTermVectorLeafReader
import org.apache.lucene.search.uhighlight.CharArrayMatcher as LuceneCharArrayMatcher
import org.apache.lucene.search.uhighlight.DefaultPassageFormatter as LuceneDefaultPassageFormatter
import org.apache.lucene.search.uhighlight.FieldHighlighter as LuceneFieldHighlighter
import org.apache.lucene.search.uhighlight.FieldOffsetStrategy as LuceneFieldOffsetStrategy
import org.apache.lucene.search.uhighlight.LabelledCharArrayMatcher as LuceneLabelledCharArrayMatcher
import org.apache.lucene.search.uhighlight.NoOpOffsetStrategy as LuceneNoOpOffsetStrategy
import org.apache.lucene.search.uhighlight.OffsetsEnum as LuceneOffsetsEnum
import org.apache.lucene.search.uhighlight.OverlaySingleDocTermsLeafReader as LuceneOverlaySingleDocTermsLeafReader
import org.apache.lucene.search.uhighlight.Passage as LucenePassage
import org.apache.lucene.search.uhighlight.PassageScorer as LucenePassageScorer
import org.apache.lucene.search.uhighlight.UHComponents
import org.apache.lucene.search.uhighlight.UnifiedHighlighter as LuceneUnifiedHighlighter
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.automaton.CompiledAutomaton
import java.text.BreakIterator as JavaBreakIterator
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneHighlighterBuildingBlocksParityTest {

    private fun openLuceneSingleDocReader(field: String, content: String): DirectoryReader {
        val dir = ByteBuffersDirectory()
        val ft = FieldType(LuceneTextField.TYPE_STORED).apply {
            setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
        }
        IndexWriter(dir, IndexWriterConfig(LuceneStandardAnalyzer())).use { iw ->
            iw.addDocument(LuceneDocument().apply {
                add(LuceneField(field, content, ft))
            })
        }
        return DirectoryReader.open(dir)
    }

    @Test
    fun termVectorLeafReaderOverlayAndMatchersMatchLucene106() {
        val text = "Alpha beta gamma. Highlight target delta!"

        val kMem = MemoryIndex(storeOffsets = true)
        kMem.addField("body", text, StandardAnalyzer)
        val kMemLeaf = kMem.asReader().leaves().single().reader
        val kTvReader = TermVectorLeafReader("body", kMemLeaf.terms("body")!!)

        openLuceneSingleDocReader("body", text).use { lSingleReader ->
            val lMemLeaf = lSingleReader.leaves().single().reader()
            val lTvReader = LuceneTermVectorLeafReader("body", lMemLeaf.terms("body")!!)

            assertEquals(lTvReader.maxDoc(), kTvReader.maxDoc)
            assertEquals(lTvReader.numDocs(), kTvReader.numDocs)
            assertEquals(
                lTvReader.fieldInfos.fieldInfo("body")!!.indexOptions.name,
                kTvReader.fieldInfos.fieldInfo("body")!!.indexOptions.name,
            )
            assertEquals(
                IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS,
                kTvReader.fieldInfos.fieldInfo("body")!!.indexOptions,
            )

            // Lucene vs Kucene OverlaySingleDocTermsLeafReader on targetDocId = 3
            val dir = ByteBuffersDirectory()
            val ft = FieldType(LuceneTextField.TYPE_STORED).apply {
                setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
            }
            IndexWriter(dir, IndexWriterConfig(LuceneStandardAnalyzer())).use { iw ->
                repeat(5) { idx ->
                    iw.addDocument(LuceneDocument().apply {
                        add(LuceneField("body", "filler doc $idx", ft))
                    })
                }
            }
            DirectoryReader.open(dir).use { dr ->
                val lBaseLeaf = dr.leaves().single().reader()
                val lOverlay = LuceneOverlaySingleDocTermsLeafReader(lBaseLeaf, lTvReader, "body", 3)
                val lTe = lOverlay.terms("body")!!.iterator()
                lTe.seekExact(BytesRef("target"))
                val lPe = lTe.postings(null, LucenePostingsEnum.OFFSETS.toInt())

                val kOverlay = OverlaySingleDocTermsLeafReader(kMemLeaf, kTvReader, "body", 3)
                val kTe = kOverlay.terms("body")!!.iterator()
                kTe.seekExact("target")
                val kPe = kTe.postings(PostingsEnum.OFFSETS)

                assertEquals(lPe.nextDoc(), kPe.nextDoc())
                lPe.nextPosition()
                kPe.nextPosition()
                assertEquals(lPe.startOffset(), kPe.startOffset())
                assertEquals(lPe.endOffset(), kPe.endOffset())
                assertEquals(lPe.nextDoc(), kPe.nextDoc())
            }
        }

        // CharArrayMatcher & LabelledCharArrayMatcher parity
        val probeWords = listOf("alpha", "gamma", "highlight", "missing", "targe", "target", "targets")
        val termList = listOf("alpha", "highlight", "target")
        val lMatcher = LuceneCharArrayMatcher.fromTerms(termList.map { BytesRef(it) })
        val kMatcher = CharArrayMatcher.fromTerms(termList)
        for (w in probeWords) {
            assertEquals(
                lMatcher.match(w.toCharArray(), 0, w.length),
                kMatcher.match(w),
                "CharArrayMatcher mismatch on '$w'",
            )
        }

        val lPrefixBytes = CompiledAutomaton(LucenePrefixQuery(LuceneTerm("body", "tar")).automaton).runAutomaton!!
        val lLabelled = LuceneLabelledCharArrayMatcher.wrap("tar*", lPrefixBytes)
        val kLabelled = LabelledCharArrayMatcher.wrap("tar*") { bytes ->
            bytes.decodeToString().startsWith("tar")
        }
        assertEquals(lLabelled.label, kLabelled.label)
        for (w in probeWords) {
            assertEquals(
                lLabelled.match(w.toCharArray(), 0, w.length),
                kLabelled.match(w),
                "LabelledCharArrayMatcher mismatch on '$w'",
            )
        }
    }

    @Test
    fun offsetsEnumAndFieldHighlighterMatchLucene106ByteForByte() {
        val content = "First neutral sentence. Highlight target and highlight again! Trailing target mention."
        val queryTerms = listOf("highlight", "target")

        // Kucene side
        val kMem = MemoryIndex(storeOffsets = true)
        kMem.addField("body", content, StandardAnalyzer)
        val kLeaf = kMem.asReader().leaves().single().reader
        val kHighlighter = FieldHighlighter(
            field = "body",
            fieldOffsetStrategy = PostingsOffsetStrategy("body", queryTerms),
            breakIterator = SentenceBreakIterator(),
            passageScorer = PassageScorer(),
            maxPassages = 2,
            maxNoHighlightPassages = -1,
            passageFormatter = DefaultPassageFormatter(),
        )
        val kHighlighted = kHighlighter.highlightFieldForDoc(kLeaf, 0, content)

        // Lucene side
        openLuceneSingleDocReader("body", content).use { lReader ->
            val lLeaf = lReader.leaves().single().reader()

            val components = UHComponents(
                "body",
                { it == "body" },
                LuceneMatchNoDocsQuery(),
                queryTerms.map { BytesRef(it) }.toTypedArray(),
                org.apache.lucene.search.uhighlight.PhraseHelper.NONE,
                emptyArray(),
                false,
                emptySet(),
            )
            val lPostingsStrategy = object : LuceneFieldOffsetStrategy(components) {
                override fun getOffsetSource(): LuceneUnifiedHighlighter.OffsetSource =
                    LuceneUnifiedHighlighter.OffsetSource.POSTINGS

                override fun getOffsetsEnum(
                    reader: org.apache.lucene.index.LeafReader,
                    docId: Int,
                    docContent: String,
                ): LuceneOffsetsEnum {
                    val termsIndex = reader.terms(field) ?: return LuceneOffsetsEnum.EMPTY
                    val results = ArrayList<LuceneOffsetsEnum>()
                    createOffsetsEnumsForTerms(components.terms(), termsIndex, docId, results)
                    return when (results.size) {
                        0 -> LuceneOffsetsEnum.EMPTY
                        1 -> results[0]
                        else -> LuceneOffsetsEnum.MultiOffsetsEnum(results)
                    }
                }
            }
            val lHighlighter = LuceneFieldHighlighter(
                "body",
                lPostingsStrategy,
                JavaBreakIterator.getSentenceInstance(Locale.ROOT),
                LucenePassageScorer(),
                2,
                -1,
                LuceneDefaultPassageFormatter(),
                compareBy<LucenePassage> { it.startOffset },
            )
            val lHighlighted = lHighlighter.highlightFieldForDoc(lLeaf, 0, content) as String?
            assertEquals(lHighlighted, kHighlighted)

            // NoOpOffsetStrategy summary fallback parity
            val kNoOp = FieldHighlighter(
                field = "body",
                fieldOffsetStrategy = NoOpOffsetStrategy.INSTANCE,
                breakIterator = SentenceBreakIterator(),
                passageScorer = PassageScorer(),
                maxPassages = 1,
                maxNoHighlightPassages = -1,
                passageFormatter = DefaultPassageFormatter(),
            )
            val lNoOp = LuceneFieldHighlighter(
                "body",
                LuceneNoOpOffsetStrategy.INSTANCE,
                JavaBreakIterator.getSentenceInstance(Locale.ROOT),
                LucenePassageScorer(),
                1,
                -1,
                LuceneDefaultPassageFormatter(),
                compareBy<LucenePassage> { it.startOffset },
            )
            assertEquals(
                lNoOp.highlightFieldForDoc(lLeaf, 0, content) as String?,
                kNoOp.highlightFieldForDoc(kLeaf, 0, content),
            )
        }
    }
}
