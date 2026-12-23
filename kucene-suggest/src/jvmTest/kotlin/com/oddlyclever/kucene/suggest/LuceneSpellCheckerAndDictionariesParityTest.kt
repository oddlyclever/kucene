package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.DoubleValuesSource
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
import java.io.StringReader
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
import org.apache.lucene.search.DoubleValuesSource as LuceneDoubleValuesSource
import org.apache.lucene.search.spell.JaroWinklerDistance as LuceneJaroWinklerDistance
import org.apache.lucene.search.spell.LuceneDictionary as LuceneSpellLuceneDictionary
import org.apache.lucene.search.spell.PlainTextDictionary as LucenePlainTextDictionary
import org.apache.lucene.search.spell.SpellChecker as LuceneSpellChecker
import org.apache.lucene.search.spell.SuggestMode as LuceneSuggestMode
import org.apache.lucene.search.spell.SuggestWordFrequencyComparator as LuceneSuggestWordFrequencyComparator
import org.apache.lucene.search.suggest.DocumentValueSourceDictionary as LuceneDocumentValueSourceDictionary
import org.apache.lucene.search.suggest.FileDictionary as LuceneFileDictionary
import org.apache.lucene.search.suggest.InputIterator
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneSpellCheckerAndDictionariesParityTest {
    private fun drainIterator(it: InputIterator): List<SuggestEntry> {
        val out = ArrayList<SuggestEntry>()
        while (true) {
            val term = it.next() ?: break
            val payload = if (it.hasPayloads()) {
                it.payload()?.let { b -> b.bytes.copyOfRange(b.offset, b.offset + b.length) }
            } else {
                null
            }
            val ctxs = if (it.hasContexts()) {
                it.contexts()?.mapTo(LinkedHashSet()) { it.utf8ToString() } ?: emptySet()
            } else {
                emptySet()
            }
            out.add(SuggestEntry(term.utf8ToString(), it.weight(), payload, ctxs))
        }
        return out
    }

    @Test
    fun filePlainTextAndLuceneDictionariesMatchLucene106() {
        val fileContentPayloaded = "alpha\t12\tpay1\nbeta\t7.8\ngamma\ndelta\t4\tpay4\n"
        val luceneFileDict = drainIterator(LuceneFileDictionary(StringReader(fileContentPayloaded)).entryIterator)
        val kuceneFileDict = FileDictionary(fileContentPayloaded).toList()
        assertEquals(luceneFileDict, kuceneFileDict)

        val fileContentCustom = "one|9\ntwo|3.5|ignored\nthree\n"
        val luceneFileNoPayload = drainIterator(LuceneFileDictionary(StringReader(fileContentCustom), "\\|").entryIterator)
        val kuceneFileNoPayload = FileDictionary(fileContentCustom, "|").toList()
        assertEquals(luceneFileNoPayload, kuceneFileNoPayload)

        val plainContent = "apple\napricot\nbanana\nberry\n"
        val lucenePlain = drainIterator(LucenePlainTextDictionary(StringReader(plainContent)).entryIterator)
        val kucenePlain = PlainTextDictionary(plainContent).toList()
        assertEquals(lucenePlain, kucenePlain)

        val luceneDir = ByteBuffersDirectory()
        val texts = listOf("kotlin search library", "apache lucene search", "lucene memory index")
        LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { analyzer ->
            IndexWriter(luceneDir, IndexWriterConfig(analyzer).setMaxBufferedDocs(2)).use { w ->
                for (text in texts) {
                    w.addDocument(Document().apply { add(TextField("body", text, Field.Store.NO)) })
                }
                w.commit()
            }
        }
        val kuceneDir = ByteArrayDirectory()
        Lucene10IndexWriter(kuceneDir, Lucene10IndexWriterConfig(maxBufferedDocs = 2)).use { w ->
            for (text in texts) {
                val terms = text.split(' ').mapIndexed { idx, tok -> TokenOccurrence(tok.encodeToByteArray(), idx) }
                w.addDocument(Lucene10Document(listOf(IndexableField.Indexed("body", terms))))
            }
            w.commit()
        }

        DirectoryReader.open(luceneDir).use { lr ->
            Lucene10IndexReader.open(kuceneDir).use { kr ->
                val luceneTerms = drainIterator(LuceneSpellLuceneDictionary(lr, "body").entryIterator)
                val kuceneTerms = LuceneDictionary(kr.asStoreReader(), "body").toList()
                assertEquals(luceneTerms, kuceneTerms)
            }
        }
    }

    @Test
    fun documentValueSourceDictionaryMatchesLucene106() {
        val docs = listOf(
            Triple("doc-0", "kotlin search", 42L),
            Triple("doc-1", "apache lucene", 15L),
            Triple("doc-2", "deleted doc", 99L),
            Triple("doc-3", "memory index", 0L),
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
                        if (i != 3) add(NumericDocValuesField("weight", weight))
                        payloads[i]?.let { add(StoredField("payload", it.encodeToByteArray())) }
                        for (c in contexts[i]) add(StoredField("contexts", c))
                    }
                    w.addDocument(d)
                }
                w.deleteDocuments(LuceneTerm("id", "doc-2"))
                w.commit()
            }
        }

        val kuceneDir = ByteArrayDirectory()
        Lucene10IndexWriter(kuceneDir, Lucene10IndexWriterConfig(maxBufferedDocs = 2)).use { w ->
            for (i in docs.indices) {
                val (id, text, weight) = docs[i]
                val fields = mutableListOf<IndexableField>(
                    IndexableField.Indexed.keyword("id", id),
                    IndexableField.Stored("id", StoredValue.Text(id)),
                    IndexableField.Stored("suggest", StoredValue.Text(text)),
                )
                if (i != 3) fields.add(IndexableField.DocValue.numeric("weight", weight))
                payloads[i]?.let { fields.add(IndexableField.Stored("payload", StoredValue.Bytes(it.encodeToByteArray()))) }
                for (c in contexts[i]) fields.add(IndexableField.Stored("contexts", StoredValue.Text(c)))
                w.addDocument(Lucene10Document(fields))
            }
            w.commit()
            w.deleteDocuments(Term("id", "doc-2"))
            w.commit()
        }

        DirectoryReader.open(luceneDir).use { lr ->
            Lucene10IndexReader.open(kuceneDir).use { kr ->
                val luceneEntries = drainIterator(
                    LuceneDocumentValueSourceDictionary(
                        lr,
                        "suggest",
                        LuceneDoubleValuesSource.fromLongField("weight").toLongValuesSource(),
                        "payload",
                        "contexts",
                    ).entryIterator,
                )
                val kuceneEntries = DocumentValueSourceDictionary(
                    reader = kr.asStoreReader(),
                    field = "suggest",
                    weightsValueSource = DoubleValuesSource.fromLongField("weight"),
                    payloadField = "payload",
                    contextsField = "contexts",
                ).toList()

                assertEquals(luceneEntries.size, kuceneEntries.size)
                for (i in luceneEntries.indices) {
                    assertEquals(luceneEntries[i].term, kuceneEntries[i].term)
                    assertEquals(luceneEntries[i].weight, kuceneEntries[i].weight)
                    assertContentEquals(luceneEntries[i].payload, kuceneEntries[i].payload)
                    assertEquals(luceneEntries[i].contexts, kuceneEntries[i].contexts)
                }
            }
        }
    }

    @Test
    fun spellCheckerMatchesLucene106() {
        val dictWords = listOf(
            "ab",
            "two",
            "three",
            "four",
            "five",
            "apple",
            "apply",
            "banana",
            "search",
            "searching",
            "special",
            "specific",
            "spelling",
            "kotlin",
            "lucene",
        )
        val userBodyDocs = listOf(
            "special",
            "special",
            "special",
            "specific",
            "spelling",
            "search",
            "search",
            "apple",
        )

        val luceneSpellDir = ByteBuffersDirectory()
        val luceneUserDir = ByteBuffersDirectory()
        LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { analyzer ->
            IndexWriter(luceneUserDir, IndexWriterConfig(analyzer)).use { w ->
                for (word in userBodyDocs) {
                    w.addDocument(Document().apply { add(TextField("body", word, Field.Store.NO)) })
                }
                w.commit()
            }
        }

        val kuceneUserDir = ByteArrayDirectory()
        Lucene10IndexWriter(kuceneUserDir, Lucene10IndexWriterConfig()).use { w ->
            for (word in userBodyDocs) {
                w.addDocument(
                    Lucene10Document(
                        listOf(IndexableField.Indexed("body", listOf(TokenOccurrence(word.encodeToByteArray(), 0)))),
                    ),
                )
            }
            w.commit()
        }

        LuceneSpellChecker(luceneSpellDir).use { luceneSc ->
            SpellChecker().use { kuceneSc ->
                val dictText = dictWords.joinToString("\n")
                luceneSc.indexDictionary(
                    LucenePlainTextDictionary(StringReader(dictText)),
                    IndexWriterConfig(LuceneStandardAnalyzer(CharArraySet.EMPTY_SET)),
                    false,
                )
                kuceneSc.indexDictionary(PlainTextDictionary(dictWords))

                for (probe in listOf("ab", "two", "spelling", "banana", "missing")) {
                    assertEquals(luceneSc.exist(probe), kuceneSc.exist(probe), "exist($probe)")
                }

                for (query in listOf("speling", "serch", "aple", "banan", "twoo", "kotln")) {
                    assertEquals(
                        luceneSc.suggestSimilar(query, 5).toList(),
                        kuceneSc.suggestSimilar(query, 5),
                        "suggestSimilar($query)",
                    )
                }

                DirectoryReader.open(luceneUserDir).use { lr ->
                    Lucene10IndexReader.open(kuceneUserDir).use { kr ->
                        val kReader = kr.asStoreReader()
                        assertEquals(
                            luceneSc.suggestSimilar("search", 5, lr, "body", LuceneSuggestMode.SUGGEST_WHEN_NOT_IN_INDEX).toList(),
                            kuceneSc.suggestSimilar("search", 5, kReader, "body", SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX),
                        )
                        assertEquals(
                            luceneSc.suggestSimilar("specific", 5, lr, "body", LuceneSuggestMode.SUGGEST_MORE_POPULAR).toList(),
                            kuceneSc.suggestSimilar("specific", 5, kReader, "body", SuggestMode.SUGGEST_MORE_POPULAR),
                        )
                        assertEquals(
                            luceneSc.suggestSimilar("speling", 5, lr, "body", LuceneSuggestMode.SUGGEST_MORE_POPULAR).toList(),
                            kuceneSc.suggestSimilar("speling", 5, kReader, "body", SuggestMode.SUGGEST_MORE_POPULAR),
                        )
                        assertEquals(
                            luceneSc.suggestSimilar("speling", 5, lr, "body", LuceneSuggestMode.SUGGEST_ALWAYS).toList(),
                            kuceneSc.suggestSimilar("speling", 5, kReader, "body", SuggestMode.SUGGEST_ALWAYS),
                        )

                        luceneSc.stringDistance = LuceneJaroWinklerDistance()
                        kuceneSc.stringDistance = JaroWinklerDistance()
                        luceneSc.comparator = LuceneSuggestWordFrequencyComparator()
                        kuceneSc.comparator = SuggestWordFrequencyComparator
                        assertEquals(
                            luceneSc.suggestSimilar("speling", 5, lr, "body", LuceneSuggestMode.SUGGEST_MORE_POPULAR).toList(),
                            kuceneSc.suggestSimilar("speling", 5, kReader, "body", SuggestMode.SUGGEST_MORE_POPULAR),
                        )
                    }
                }

                luceneSc.clearIndex()
                kuceneSc.clearIndex()
                assertEquals(luceneSc.exist("spelling"), kuceneSc.exist("spelling"))
                assertEquals(luceneSc.suggestSimilar("speling", 5).toList(), kuceneSc.suggestSimilar("speling", 5))
            }
        }
    }
}
