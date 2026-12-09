package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.store.Directory as LuceneDirectory
import org.apache.lucene.store.IOContext

/** Copies every file of a Lucene directory into a new Kucene in-memory directory. */
internal fun LuceneDirectory.toKucene(): ByteArrayDirectory {
    val kucene = ByteArrayDirectory()
    for (name in listAll()) {
        if (name == "write.lock") continue
        val bytes = openInput(name, IOContext.READONCE).use { input ->
            ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
        }
        kucene.createOutput(name).use { it.writeBytes(bytes) }
    }
    return kucene
}

/** Copies every file of a Kucene in-memory directory into a Lucene directory, replacing same-named files. */
internal fun ByteArrayDirectory.copyInto(lucene: LuceneDirectory) {
    val existing = lucene.listAll().toSet()
    for (name in listAll()) {
        if (name in existing) lucene.deleteFile(name)
        val bytes = toByteArray(name)
        lucene.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
    }
}

/** Reads `.si` files for the codecs a Lucene 10.6 index uses in these tests. */
internal val lucene10SegmentInfoReader = SegmentInfoReader { dir, codecName, segmentName, segmentId ->
    require(codecName.startsWith("Lucene")) { "Unexpected codec $codecName" }
    Lucene99SegmentInfoFormat.read(dir, segmentName, segmentId)
}
