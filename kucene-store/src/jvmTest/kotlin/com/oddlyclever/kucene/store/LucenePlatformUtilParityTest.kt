package com.oddlyclever.kucene.store

import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.apache.lucene.util.CloseableThreadLocal as LuceneCloseableThreadLocal
import org.apache.lucene.util.Constants as LuceneConstants
import org.apache.lucene.util.NamedThreadFactory as LuceneNamedThreadFactory
import org.apache.lucene.util.SameThreadExecutorService as LuceneSameThreadExecutorService
import org.apache.lucene.util.WeakIdentityMap as LuceneWeakIdentityMap

class LucenePlatformUtilParityTest {
    private class ParityKey(val id: Int) {
        override fun equals(other: Any?): Boolean = other is ParityKey && other.id == id
        override fun hashCode(): Int = id
    }

    @Test
    fun weakIdentityMapMatchesLuceneSemantics() {
        val pairs = listOf(
            LuceneWeakIdentityMap.newHashMap<ParityKey?, String>() to WeakIdentityMap.newHashMap<ParityKey?, String>(),
            LuceneWeakIdentityMap.newConcurrentHashMap<ParityKey?, String>() to WeakIdentityMap.newConcurrentHashMap<ParityKey?, String>(),
        )
        for ((luceneMap, kuceneMap) in pairs) {
            val k1 = ParityKey(7)
            val k2 = ParityKey(7)
            assertEquals(luceneMap.isEmpty, kuceneMap.isEmpty())

            assertEquals(luceneMap.put(k1, "a"), kuceneMap.put(k1, "a"))
            assertEquals(luceneMap.put(k2, "b"), kuceneMap.put(k2, "b"))
            assertEquals(luceneMap.put(null, "nil"), kuceneMap.put(null, "nil"))

            assertEquals(luceneMap.size(), kuceneMap.size())
            assertEquals(luceneMap.containsKey(k1), kuceneMap.containsKey(k1))
            assertEquals(luceneMap.containsKey(k2), kuceneMap.containsKey(k2))
            assertEquals(luceneMap.containsKey(null), kuceneMap.containsKey(null))
            assertEquals(luceneMap.get(k1), kuceneMap.get(k1))
            assertEquals(luceneMap.get(k2), kuceneMap.get(k2))
            assertEquals(luceneMap.get(null), kuceneMap.get(null))

            assertEquals(luceneMap.put(k1, "a2"), kuceneMap.put(k1, "a2"))
            assertEquals(luceneMap.get(k1), kuceneMap.get(k1))
            assertEquals(luceneMap.size(), kuceneMap.size())

            assertEquals(luceneMap.remove(k2), kuceneMap.remove(k2))
            assertEquals(luceneMap.remove(null), kuceneMap.remove(null))
            assertEquals(luceneMap.containsKey(k2), kuceneMap.containsKey(k2))
            assertEquals(luceneMap.containsKey(null), kuceneMap.containsKey(null))
            assertEquals(luceneMap.size(), kuceneMap.size())

            luceneMap.clear()
            kuceneMap.clear()
            assertEquals(luceneMap.isEmpty, kuceneMap.isEmpty())
            assertEquals(luceneMap.size(), kuceneMap.size())
        }
    }

    @Test
    fun closeableThreadLocalMatchesLuceneLifecycle() {
        var luceneInit = 0
        var kuceneInit = 0
        val luceneTl = object : LuceneCloseableThreadLocal<String>() {
            override fun initialValue(): String {
                luceneInit++
                return "init-$luceneInit"
            }
        }
        val kuceneTl = object : CloseableThreadLocal<String>() {
            override fun initialValue(): String {
                kuceneInit++
                return "init-$kuceneInit"
            }
        }

        assertEquals(luceneTl.get(), kuceneTl.get())
        assertEquals(luceneTl.get(), kuceneTl.get())
        assertEquals(luceneInit, kuceneInit)

        luceneTl.set("v1")
        kuceneTl.set("v1")
        assertEquals(luceneTl.get(), kuceneTl.get())

        luceneTl.set(null)
        kuceneTl.set(null)
        assertNull(luceneTl.get())
        assertNull(kuceneTl.get())

        luceneTl.close()
        kuceneTl.close()
        assertFailsWith<RuntimeException> { luceneTl.get() }
        assertFailsWith<AlreadyClosedException> { kuceneTl.get() }
        assertFailsWith<RuntimeException> { luceneTl.set("v2") }
        assertFailsWith<AlreadyClosedException> { kuceneTl.set("v2") }
    }

    @Test
    fun sameThreadExecutorConstantsAndNamedThreadFactoryMatchLucene() {
        val luceneExec = LuceneSameThreadExecutorService()
        val kuceneExec = SameThreadExecutorService()

        var luceneThread = ""
        val caller = Thread.currentThread().name
        luceneExec.execute { luceneThread = Thread.currentThread().name }
        var ran = false
        kuceneExec.execute {
            ran = true
        }
        assertEquals(caller, luceneThread)
        assertTrue(ran)
        assertEquals(luceneExec.isShutdown, kuceneExec.isShutdown())
        assertEquals(luceneExec.isTerminated, kuceneExec.isTerminated())
        assertEquals(luceneExec.awaitTermination(0L, TimeUnit.MILLISECONDS), kuceneExec.awaitTermination(0L))

        assertEquals(luceneExec.shutdownNow().size, kuceneExec.shutdownNow().size)
        assertEquals(luceneExec.isShutdown, kuceneExec.isShutdown())
        assertEquals(luceneExec.isTerminated, kuceneExec.isTerminated())
        assertEquals(luceneExec.awaitTermination(0L, TimeUnit.MILLISECONDS), kuceneExec.awaitTermination(0L))
        assertFailsWith<RuntimeException> { luceneExec.execute { } }
        assertFailsWith<IllegalStateException> { kuceneExec.execute { } }

        assertEquals(LuceneConstants.DEFAULT_READADVICE.name, Constants.DEFAULT_READADVICE.name)

        val luceneFactory = LuceneNamedThreadFactory("parity")
        val kuceneFactory = NamedThreadFactory("parity")
        val lt1 = luceneFactory.newThread { }.name
        val lt2 = luceneFactory.newThread { }.name
        val (kt1, task1) = kuceneFactory.newThread { }
        val (kt2, task2) = kuceneFactory.newThread { }
        task1()
        task2()
        assertTrue(lt1.startsWith("parity-") && lt1.endsWith("-1"))
        assertTrue(lt2.startsWith("parity-") && lt2.endsWith("-2"))
        assertTrue(kt1.startsWith("parity-") && kt1.endsWith("-1"))
        assertTrue(kt2.startsWith("parity-") && kt2.endsWith("-2"))
        assertFalse(kt1 == kt2)
    }
}
