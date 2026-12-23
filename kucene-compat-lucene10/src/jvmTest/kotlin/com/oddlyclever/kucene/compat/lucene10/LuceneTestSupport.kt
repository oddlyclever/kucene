package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.SegmentInfoReader
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.store.Directory as LuceneDirectory
import org.apache.lucene.store.IOContext

internal fun LuceneDirectory.toKucene(): ByteArrayDirectory {
    val kucene = ByteArrayDirectory()
    for (name in listAll()) {
        if (name == "write.lock") continue
        val bytes = openInput(name, IOContext.READONCE).use { ByteArray(it.length().toInt()).also { b -> it.readBytes(b, 0, b.size) } }
        kucene.createOutput(name).use { it.writeBytes(bytes) }
    }
    return kucene
}

internal fun ByteArrayDirectory.copyInto(lucene: LuceneDirectory) {
    val existing = lucene.listAll().toSet()
    for (name in listAll()) {
        if (name in existing) lucene.deleteFile(name)
        val bytes = toByteArray(name)
        lucene.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
    }
}

internal val siReader = SegmentInfoReader { dir, _, name, id -> Lucene99SegmentInfoFormat.read(dir, name, id) }
