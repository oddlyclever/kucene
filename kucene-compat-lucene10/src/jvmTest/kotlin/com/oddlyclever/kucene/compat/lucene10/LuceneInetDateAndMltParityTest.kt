package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DateTools
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.InetAddressPoint
import com.oddlyclever.kucene.InetAddressRange
import com.oddlyclever.kucene.MoreLikeThisQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer as LStandardAnalyzer
import org.apache.lucene.document.DateTools as LDateTools
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.InetAddressPoint as LInetAddressPoint
import org.apache.lucene.document.InetAddressRange as LInetAddressRange
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queries.mlt.MoreLikeThisQuery as LMoreLikeThisQuery
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import java.net.InetAddress
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneInetDateAndMltParityTest {
    private fun copyToByteArrayDir(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dir
    }

    @Test
    fun inetAddressPointAndRangeMatchLucene10() {
        val sampleIps = listOf("192.0.2.1", "::ffff:198.51.100.7", "2001:db8::1", "::1", "0.0.0.0")
        for (ip in sampleIps) {
            val lAddr = InetAddress.getByName(ip)
            assertContentEquals(LInetAddressPoint.encode(lAddr), InetAddressPoint.encode(ip), "encode($ip)")
            assertContentEquals(LInetAddressPoint.encode(LInetAddressPoint.nextUp(lAddr)), InetAddressPoint.nextUp(InetAddressPoint.parse(ip)), "nextUp($ip)")
            if (ip != "::" && ip != "0:0:0:0:0:0:0:0") {
                assertContentEquals(LInetAddressPoint.encode(LInetAddressPoint.nextDown(lAddr)), InetAddressPoint.nextDown(InetAddressPoint.parse(ip)), "nextDown($ip)")
            }
        }

        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun add(id: String, ip: String, minIp: String, maxIp: String) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(LInetAddressPoint("ip", InetAddress.getByName(ip)))
                add(LInetAddressRange("cidr", InetAddress.getByName(minIp), InetAddress.getByName(maxIp)))
            }
            w.addDocument(add("d0", "192.0.2.10", "192.0.2.0", "192.0.2.255"))
            w.addDocument(add("d1", "198.51.100.42", "198.51.100.0", "198.51.100.127"))
            w.addDocument(add("d2", "2001:db8::25", "2001:db8::0", "2001:db8::ff"))
            w.addDocument(add("d3", "203.0.113.9", "203.0.113.0", "203.0.113.63"))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)

                fun assertIds(label: String, lq: org.apache.lucene.search.Query, kq: com.oddlyclever.kucene.Query) {
                    val lIds = ls.search(lq, 20).scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! }.toSet()
                    val kIds = ks.search(kq, 20).scoreDocs.map { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value }.toSet()
                    assertEquals(lIds, kIds, label)
                }

                assertIds(
                    "exact",
                    LInetAddressPoint.newExactQuery("ip", InetAddress.getByName("198.51.100.42")),
                    InetAddressPoint.newExactQuery("ip", "198.51.100.42"),
                )
                assertIds(
                    "prefix-v4",
                    LInetAddressPoint.newPrefixQuery("ip", InetAddress.getByName("192.0.2.0"), 24),
                    InetAddressPoint.newPrefixQuery("ip", "192.0.2.0", 24),
                )
                assertIds(
                    "prefix-v6",
                    LInetAddressPoint.newPrefixQuery("ip", InetAddress.getByName("2001:db8::"), 64),
                    InetAddressPoint.newPrefixQuery("ip", "2001:db8::", 64),
                )
                assertIds(
                    "range",
                    LInetAddressPoint.newRangeQuery("ip", InetAddress.getByName("192.0.2.0"), InetAddress.getByName("200.0.0.0")),
                    InetAddressPoint.newRangeQuery("ip", "192.0.2.0", "200.0.0.0"),
                )
                assertIds(
                    "set",
                    LInetAddressPoint.newSetQuery("ip", InetAddress.getByName("192.0.2.10"), InetAddress.getByName("2001:db8::25")),
                    InetAddressPoint.newSetQuery("ip", "192.0.2.10", "2001:db8::25"),
                )
                assertIds(
                    "range-intersects",
                    LInetAddressRange.newIntersectsQuery("cidr", InetAddress.getByName("198.51.100.64"), InetAddress.getByName("203.0.113.10")),
                    InetAddressRange.newIntersectsQuery("cidr", "198.51.100.64", "203.0.113.10"),
                )
                assertIds(
                    "range-within",
                    LInetAddressRange.newWithinQuery("cidr", InetAddress.getByName("198.51.100.0"), InetAddress.getByName("198.51.100.200")),
                    InetAddressRange.newWithinQuery("cidr", "198.51.100.0", "198.51.100.200"),
                )
                assertIds(
                    "range-contains",
                    LInetAddressRange.newContainsQuery("cidr", InetAddress.getByName("2001:db8::10"), InetAddress.getByName("2001:db8::20")),
                    InetAddressRange.newContainsQuery("cidr", "2001:db8::10", "2001:db8::20"),
                )
                assertIds(
                    "range-crosses",
                    LInetAddressRange.newCrossesQuery("cidr", InetAddress.getByName("198.51.100.64"), InetAddress.getByName("198.51.100.250")),
                    InetAddressRange.newCrossesQuery("cidr", "198.51.100.64", "198.51.100.250"),
                )
            }
        }
    }

    @Test
    fun dateToolsMatchesLucene10BitForBit() {
        val timestamps = listOf(-86_400_500L, -500L, 0L, 951_782_400_123L, 1_095_774_611_456L, 1_767_225_599_999L, 4_102_444_799_999L)
        val pairs = listOf(
            LDateTools.Resolution.YEAR to DateTools.Resolution.YEAR,
            LDateTools.Resolution.MONTH to DateTools.Resolution.MONTH,
            LDateTools.Resolution.DAY to DateTools.Resolution.DAY,
            LDateTools.Resolution.HOUR to DateTools.Resolution.HOUR,
            LDateTools.Resolution.MINUTE to DateTools.Resolution.MINUTE,
            LDateTools.Resolution.SECOND to DateTools.Resolution.SECOND,
            LDateTools.Resolution.MILLISECOND to DateTools.Resolution.MILLISECOND,
        )
        for (ts in timestamps) {
            for ((lr, kr) in pairs) {
                val ls = LDateTools.timeToString(ts, lr)
                val ks = DateTools.timeToString(ts, kr)
                assertEquals(ls, ks, "timeToString($ts, $kr)")
                assertEquals(LDateTools.stringToTime(ls), DateTools.stringToTime(ks), "stringToTime($ks)")
                assertEquals(LDateTools.round(ts, lr), DateTools.round(ts, kr), "round($ts, $kr)")
            }
        }
    }

    @Test
    fun moreLikeThisQueryMatchesLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(LStandardAnalyzer())).use { w ->
            fun doc(id: String, body: String) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
            }
            w.addDocument(doc("0", "lucene search engine full text indexing"))
            w.addDocument(doc("1", "search engine relevance ranking lucene"))
            w.addDocument(doc("2", "distributed consensus raft replication"))
            w.addDocument(doc("3", "relational database sql query optimization"))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)
                val lq = LMoreLikeThisQuery("lucene search engine ranking", arrayOf("body"), LStandardAnalyzer(), "body").apply {
                    percentTermsToMatch = 0.5f
                    minTermFrequency = 1
                    minDocFreq = 1
                    maxQueryTerms = 4
                    stopWords = setOf("full")
                }
                val kq = MoreLikeThisQuery(
                    likeText = "lucene search engine ranking",
                    moreLikeFields = listOf("body"),
                    analyzer = StandardAnalyzer,
                    fieldName = "body",
                    percentTermsToMatch = 0.5f,
                    minTermFrequency = 1,
                    maxQueryTerms = 4,
                    stopWords = setOf("full"),
                    minDocFreq = 1,
                )
                assertEquals(lq.toString("body"), kq.toString())

                val lt = ls.search(lq, 10)
                val kt = ks.search(kq, 10)
                assertEquals(lt.totalHits.value().toInt(), kt.totalHits)
                val lMap = lt.scoreDocs.associate { lr.storedFields().document(it.doc).get("id")!! to it.score.toDouble() }
                val kMap = kt.scoreDocs.associate { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value to it.score }
                assertEquals(lMap.keys, kMap.keys)
                for (id in lMap.keys) {
                    assertTrue(abs(lMap.getValue(id) - kMap.getValue(id)) < 1e-5, "score id=$id L=${lMap[id]} K=${kMap[id]}")
                }
            }
        }
    }
}
