package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.store.ByteBuffersDataOutput
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.DataOutput as LuceneDataOutput
import org.apache.lucene.store.IOContext
import org.apache.lucene.store.IndexOutput as LuceneIndexOutput
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LuceneTrieCompatibilityTest {
    // TrieBuilder is package-private in Lucene, so it is driven by reflection.
    private val builderClass = Class.forName("org.apache.lucene.codecs.lucene103.blocktree.TrieBuilder")
    private val outputClass = Class.forName("org.apache.lucene.codecs.lucene103.blocktree.TrieBuilder\$Output")

    private fun luceneOutput(o: TrieOutput): Any =
        outputClass.getDeclaredConstructor(Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, BytesRef::class.java)
            .apply { isAccessible = true }
            .newInstance(o.fp, o.hasTerms, o.floorData?.let { BytesRef(it) })

    private fun luceneTrieBytes(empty: TrieOutput?, entries: List<Pair<ByteArray, TrieOutput>>): Pair<ByteArray, ByteArray> {
        val of = builderClass.getDeclaredMethod("bytesRefToTrie", BytesRef::class.java, outputClass).apply { isAccessible = true }
        val append = builderClass.getDeclaredMethod("append", builderClass).apply { isAccessible = true }
        val save = builderClass.getDeclaredMethod("save", LuceneDataOutput::class.java, LuceneIndexOutput::class.java).apply { isAccessible = true }
        val all = listOfNotNull(empty?.let { ByteArray(0) to it }) + entries
        val trie = of.invoke(null, BytesRef(all[0].first), luceneOutput(all[0].second))
        for (e in all.drop(1)) append.invoke(trie, of.invoke(null, BytesRef(e.first), luceneOutput(e.second)))
        val meta = ByteBuffersDataOutput()
        ByteBuffersDirectory().use { dir ->
            dir.createOutput("tip", IOContext.DEFAULT).use { save.invoke(trie, meta, it) }
            val index = dir.openInput("tip", IOContext.DEFAULT).use { ByteArray(it.length().toInt()).also { b -> it.readBytes(b, 0, b.size) } }
            return meta.toArrayCopy() to index
        }
    }

    private fun randomEntries(random: Random, count: Int, alphabet: Int): List<Pair<ByteArray, TrieOutput>> {
        val keys = sortedSetOf(Comparator<List<Int>> { a, b ->
            for (i in 0 until minOf(a.size, b.size)) if (a[i] != b[i]) return@Comparator a[i] - b[i]
            a.size - b.size
        })
        while (keys.size < count) keys.add(List(1 + random.nextInt(6)) { random.nextInt(alphabet).let { if (alphabet < 256) it + 'a'.code else it } })
        return keys.map { k ->
            val floor = if (random.nextInt(4) == 0) ByteArray(1 + random.nextInt(5)) { random.nextInt().toByte() } else null
            k.map { it.toByte() }.toByteArray() to TrieOutput(random.nextLong(1L shl (8 * (1 + random.nextInt(5)))), random.nextBoolean(), floor)
        }
    }

    @Test
    fun trieBytesAreIdenticalToLuceneAndLookupsWork() {
        val random = Random(5)
        for ((count, alphabet) in listOf(1 to 26, 5 to 3, 200 to 26, 2000 to 256, 500 to 40)) {
            for (withEmpty in listOf(false, true)) {
                val entries = randomEntries(random, count, alphabet)
                val empty = if (withEmpty) TrieOutput(12345, true, null) else null
                val (lMeta, lIndex) = luceneTrieBytes(empty, entries)

                val dir = ByteArrayDirectory()
                val meta = ByteArrayDataOutput()
                dir.createOutput("tip").use { TrieWriter.save(empty, entries, meta, it) }
                assertContentEquals(lIndex, dir.toByteArray("tip"), "index bytes, count=$count alphabet=$alphabet empty=$withEmpty")
                assertContentEquals(lMeta, meta.toByteArray(), "meta bytes")

                val metaIn = com.oddlyclever.kucene.store.ByteArrayDataInput(lMeta)
                val start = metaIn.readVLong()
                val root = metaIn.readVLong()
                val end = metaIn.readVLong()
                dir.openInput("tip").use { input ->
                    val reader = TrieReader(input.slice("trie", start, end - start), root)
                    for ((key, out) in entries) {
                        val node = reader.find(key)!!
                        assertEquals(out.fp, node.outputFp, "fp of ${key.toList()}")
                        assertEquals(out.hasTerms, node.hasTerms)
                        assertEquals(out.floorData != null, node.floorDataFp != -1L)
                    }
                    assertEquals(empty?.fp ?: -1L, reader.root.outputFp)
                    assertNull(reader.find(byteArrayOf(0, 0, 0, 0, 0, 0, 0)))
                }
            }
        }
    }
}
