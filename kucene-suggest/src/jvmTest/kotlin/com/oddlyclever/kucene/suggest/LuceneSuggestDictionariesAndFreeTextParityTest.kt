package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene10.IndexableField
import com.oddlyclever.kucene.compat.lucene10.Lucene10Document
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexReader
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexWriter
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexWriterConfig
import com.oddlyclever.kucene.compat.lucene10.Term
import com.oddlyclever.kucene.compat.lucene10.TokenOccurrence
import com.oddlyclever.kucene.compat.lucene10.asStoreReader
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.NoMergePolicy
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.spell.HighFrequencyDictionary as LuceneHighFrequencyDictionary
import org.apache.lucene.search.suggest.DocumentDictionary as LuceneDocumentDictionary
import org.apache.lucene.search.suggest.InputIterator
import org.apache.lucene.search.suggest.analyzing.BlendedInfixSuggester as LuceneBlendedInfixSuggester
import org.apache.lucene.search.suggest.analyzing.FreeTextSuggester as LuceneFreeTextSuggester
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.MMapDirectory
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneSuggestDictionariesAndFreeTextParityTest {
    private fun drainIterator(it: InputIterator): List<SuggestEntry> {
        val out = ArrayList<SuggestEntry>()
        while (true) {
            val term = it.next() ?: break
            val payload = if (it.hasPayloads()) it.payload()?.let { b -> b.bytes.copyOfRange(b.offset, b.offset + b.length) } else null
            val ctxs = if (it.hasContexts()) it.contexts()?.mapTo(LinkedHashSet()) { it.utf8ToString() } ?: emptySet() else emptySet()
            out.add(SuggestEntry(term.utf8ToString(), it.weight(), payload, ctxs))
        }
        return out
    }

    @Test
    fun documentDictionaryAndHighFrequencyDictionaryMatchLucene106() {
        val docs = listOf(
            Triple("doc-0", "kotlin search library", 42L),
            Triple("doc-1", "apache lucene search", 15L),
            Triple("doc-2", "fast deleted item", 99L),
            Triple("doc-3", "lucene memory index search", 7L),
        )
        val payloads = listOf("pay0", null, "pay2", "pay3")
        val contexts = listOf(listOf("mobile", "core"), listOf("jvm"), listOf("tmp"), listOf("core"))

        val luceneDir = ByteBuffersDirectory()
        LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { analyzer ->
            IndexWriter(
                luceneDir,
                IndexWriterConfig(analyzer).setMaxBufferedDocs(2).setMergePolicy(NoMergePolicy.INSTANCE),
            ).use { w ->
                for (i in docs.indices) {
                    val (id, text, weight) = docs[i]
                    val d = Document().apply {
                        add(StringField("id", id, Field.Store.YES))
                        add(StoredField("suggest", text))
                        add(TextField("body", text, Field.Store.NO))
                        add(NumericDocValuesField("weight", weight))
                        payloads[i]?.let { add(StoredField("payload", BytesRef(it))) }
                        contexts[i].forEach { add(StoredField("ctx", it)) }
                    }
                    w.addDocument(d)
                }
                w.commit()
                w.deleteDocuments(LuceneTerm("id", "doc-2"))
                w.commit()
            }
        }

        val kuceneDir = ByteArrayDirectory()
        Lucene10IndexWriter(kuceneDir, Lucene10IndexWriterConfig(maxBufferedDocs = 2, mergePolicy = com.oddlyclever.kucene.compat.lucene10.NoMergePolicy.INSTANCE)).use { w ->
            for (i in docs.indices) {
                val (id, text, weight) = docs[i]
                val toks = StandardAnalyzer.tokenize("body", text).map {
                    TokenOccurrence(it.term.encodeToByteArray(), it.position, it.startOffset, it.endOffset)
                }
                val fields = mutableListOf(
                    IndexableField.Indexed.keyword("id", id),
                    IndexableField.Stored("id", StoredValue.Text(id)),
                    IndexableField.Stored("suggest", StoredValue.Text(text)),
                    IndexableField.Indexed("body", toks),
                    IndexableField.DocValue.numeric("weight", weight),
                )
                payloads[i]?.let { fields.add(IndexableField.Stored("payload", StoredValue.Bytes(it.encodeToByteArray()))) }
                contexts[i].forEach { fields.add(IndexableField.Stored("ctx", StoredValue.Text(it))) }
                w.addDocument(Lucene10Document(fields))
            }
            w.commit()
            w.deleteDocuments(Term("id", "doc-2"))
            w.commit()
        }

        DirectoryReader.open(luceneDir).use { lReader ->
            Lucene10IndexReader.open(kuceneDir).asStoreReader().use { kReader ->
                val lDocEntries = drainIterator(LuceneDocumentDictionary(lReader, "suggest", "weight", "payload", "ctx").entryIterator)
                val kDocEntries = DocumentDictionary(kReader, "suggest", "weight", "payload", "ctx").toList()
                assertEquals(lDocEntries.map { it.term to it.weight }.sortedBy { it.first }, kDocEntries.map { it.term to it.weight }.sortedBy { it.first })
                val lByTerm = lDocEntries.associateBy { it.term }
                for (kEntry in kDocEntries) {
                    val lEntry = lByTerm.getValue(kEntry.term)
                    assertEquals(lEntry.contexts, kEntry.contexts)
                    assertContentEquals(lEntry.payload, kEntry.payload)
                }

                for (thresh in listOf(0.0f, 0.35f, 0.67f, 1.0f)) {
                    val lHf = drainIterator(LuceneHighFrequencyDictionary(lReader, "body", thresh).entryIterator)
                        .map { it.term to it.weight }
                        .sortedBy { it.first }
                    val kHf = HighFrequencyDictionary(kReader, "body", thresh).toList()
                        .map { it.term to it.weight }
                    assertEquals(lHf, kHf, "HighFrequencyDictionary mismatch for thresh=$thresh")
                }
            }
        }
    }

    @Test
    fun blendedInfixSuggesterMatchesLucene106() {
        val entries = listOf(
            SuggestEntry("top match position late", 10L, "p1".encodeToByteArray()),
            SuggestEntry("second position match here", 10L, "p2".encodeToByteArray()),
            SuggestEntry("match right at start", 10L, "p3".encodeToByteArray()),
            SuggestEntry("very far filler padding match end", 15L, "p4".encodeToByteArray()),
            SuggestEntry("small weight early match", 4L, "p5".encodeToByteArray()),
        )

        fun newIterator(): InputIterator = object : InputIterator {
            private var idx = -1
            override fun next(): BytesRef? = if (++idx < entries.size) BytesRef(entries[idx].term) else null
            override fun weight(): Long = entries[idx].weight
            override fun payload(): BytesRef? = entries[idx].payload?.let { BytesRef(it) }
            override fun hasPayloads(): Boolean = true
            override fun contexts(): MutableSet<BytesRef>? = null
            override fun hasContexts(): Boolean = false
        }

        val blenderPairs = listOf(
            BlenderType.POSITION_LINEAR to LuceneBlendedInfixSuggester.BlenderType.POSITION_LINEAR,
            BlenderType.POSITION_RECIPROCAL to LuceneBlendedInfixSuggester.BlenderType.POSITION_RECIPROCAL,
            BlenderType.POSITION_EXPONENTIAL_RECIPROCAL to LuceneBlendedInfixSuggester.BlenderType.POSITION_EXPONENTIAL_RECIPROCAL,
        )

        val tempRoot = Files.createTempDirectory("blended-parity")
        try {
            LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { lAnalyzer ->
                for ((kBlender, lBlender) in blenderPairs) {
                    val kSug = BlendedInfixSuggester(
                        indexAnalyzer = StandardAnalyzer,
                        queryAnalyzer = StandardAnalyzer,
                        blenderType = kBlender,
                    ).apply { build(entries) }

                    val subDir = Files.createTempDirectory(tempRoot, kBlender.name)
                    MMapDirectory(subDir).use { dir ->
                        val lSug = LuceneBlendedInfixSuggester(
                            dir,
                            lAnalyzer,
                            lAnalyzer,
                            LuceneBlendedInfixSuggester.DEFAULT_MIN_PREFIX_CHARS,
                            lBlender,
                            LuceneBlendedInfixSuggester.DEFAULT_NUM_FACTOR,
                            2.0,
                            true,
                            true,
                            true,
                        )
                        lSug.use {
                            it.build(newIterator())
                            for (q in listOf("match", "mat")) {
                                val lRes = it.lookup(q, 5, true, true).map { r ->
                                    Triple(r.key.toString(), r.value, r.highlightKey?.toString())
                                }
                                val kRes = kSug.lookup(q, 5, doHighlight = true).map { r ->
                                    Triple(r.key, r.weight, r.highlightKey)
                                }
                                assertEquals(lRes, kRes, "BlendedInfixSuggester($kBlender) mismatch for query=<$q>")
                            }
                        }
                    }
                }
            }
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun freeTextSuggesterMatchesLucene106() {
        val sentences = listOf(
            "foo bar baz foo bar qux",
            "foo bar baz quick brown fox",
            "wizard of oz wizard of earthsea",
            "hello world hello search",
        )
        val entries = sentences.map { SuggestEntry(it, 1L) }

        val sepByte = ' '.code.toByte()
        LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { lAnalyzer ->
            for (grams in listOf(2, 3)) {
                val kFree = FreeTextSuggester(StandardAnalyzer, StandardAnalyzer, grams, sepByte).apply {
                    build(entries)
                }
                val lFree = LuceneFreeTextSuggester(lAnalyzer, lAnalyzer, grams, sepByte)
                val lIt = object : InputIterator {
                    private var idx = -1
                    override fun next(): BytesRef? = if (++idx < entries.size) BytesRef(entries[idx].term) else null
                    override fun weight(): Long = 1L
                    override fun payload(): BytesRef? = null
                    override fun hasPayloads(): Boolean = false
                    override fun contexts(): MutableSet<BytesRef>? = null
                    override fun hasContexts(): Boolean = false
                }
                lFree.build(lIt)

                val queries = listOf("foo ", "foo b", "foo bar ", "wizard of ", "unknown foo ")
                for (q in queries) {
                    val lRes = lFree.lookup(q, 5).map { it.key.toString() to it.value }
                    val kRes = kFree.lookup(q, 5).map { it.key to it.weight }
                    assertEquals(lRes, kRes, "FreeTextSuggester(grams=$grams) mismatch for query=<$q>")
                }
            }
        }
    }
}
