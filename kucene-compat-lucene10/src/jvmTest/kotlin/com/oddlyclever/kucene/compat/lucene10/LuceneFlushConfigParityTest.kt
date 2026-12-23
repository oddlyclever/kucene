package com.oddlyclever.kucene.compat.lucene10

import kotlin.test.Test
import kotlin.test.assertEquals

/** `setMaxBufferedDocs` / `setRAMBufferSizeMB` accept and refuse the same values as Lucene 10.6's `IndexWriterConfig`. */
class LuceneFlushConfigParityTest {
    private fun outcome(block: () -> Unit): String = try {
        block()
        "ok"
    } catch (e: IllegalArgumentException) {
        "refused: ${e.message}"
    }

    @Test
    fun flushSettingsValidateLikeLucene106() {
        val docs = listOf(-1, 0, 1, 2, 10)
        val rams = listOf(-1.0, 0.0, 0.5, 16.0)
        for (firstDocs in listOf(true, false)) for (d in docs) for (r in rams) {
            val lucene = outcome {
                val c = org.apache.lucene.index.IndexWriterConfig()
                if (firstDocs) c.setMaxBufferedDocs(d).setRAMBufferSizeMB(r) else c.setRAMBufferSizeMB(r).setMaxBufferedDocs(d)
            }
            val kucene = outcome {
                val c = IndexWriterConfig()
                if (firstDocs) c.setMaxBufferedDocs(d).setRAMBufferSizeMB(r) else c.setRAMBufferSizeMB(r).setMaxBufferedDocs(d)
            }
            assertEquals(lucene, kucene, "maxBufferedDocs=$d ramBufferSizeMB=$r docsFirst=$firstDocs")
        }
        val l = org.apache.lucene.index.IndexWriterConfig()
        val k = IndexWriterConfig()
        assertEquals(l.maxBufferedDocs, k.getMaxBufferedDocs())
        assertEquals(l.ramBufferSizeMB, k.getRAMBufferSizeMB())
    }
}
