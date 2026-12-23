package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.TermVectorsReader
import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory

/**
 * Lucene's `Lucene50TermVectorsFormat` (read-only), the term vectors of every Lucene 8.x codec: LZ4-compressed
 * chunks in `.tvd`, indexed by a packed `.tvx` (8.0 to 8.5) or a `.tvx`/`.tvm` pair (8.6 and later).
 */
public object Lucene50TermVectorsFormat {
    private const val FORMAT_NAME = "Lucene50TermVectorsData"
    private const val INDEX_CODEC_NAME = "Lucene85TermVectorsIndex"
    private const val VERSION_START = 1
    private const val VERSION_OFFHEAP_INDEX = 2
    private const val VERSION_META = 3
    private const val VERSION_NUM_CHUNKS = 4

    /**
     * Opens the term vectors of [segment].
     *
     * @throws CorruptIndexException if the files are damaged or the index and data versions disagree.
     */
    public fun open(dir: Directory, segment: SegmentInfo, fieldInfos: FieldInfos): TermVectorsReader {
        val vectors = EndiannessReverserUtil.openInput(dir, IndexFileNames.segmentFileName(segment.name, "", "tvd"))
        var meta: ChecksumIndexInput? = null
        try {
            val version = CodecUtil.checkIndexHeader(vectors, FORMAT_NAME, VERSION_START, VERSION_NUM_CHUNKS, segment.id, "")
            if (version >= VERSION_OFFHEAP_INDEX) {
                meta = EndiannessReverserUtil.openChecksumInput(dir, IndexFileNames.segmentFileName(segment.name, "", "tvm"))
                CodecUtil.checkIndexHeader(meta, "${INDEX_CODEC_NAME}Meta", 0, version, segment.id, "")
            }
            val headerSource: DataInput = if (version >= VERSION_META) meta!! else vectors
            headerSource.readVInt() // packed ints version
            headerSource.readVInt() // chunk size
            CodecUtil.retrieveChecksum(vectors)
            val chunks: Pair<LongArray, LongArray>
            if (version < VERSION_OFFHEAP_INDEX) {
                chunks = EndiannessReverserUtil.openChecksumInput(dir, IndexFileNames.segmentFileName(segment.name, "", "tvx")).use { idx ->
                    val version2 = CodecUtil.checkIndexHeader(idx, "Lucene50TermVectorsIndex", VERSION_START, VERSION_NUM_CHUNKS, segment.id, "")
                    if (version != version2) {
                        throw CorruptIndexException("Version mismatch between stored fields index and data: $version != $version2")
                    }
                    val legacy = Lucene8xStoredFieldsFormat.LegacyFieldsIndex.read(idx, segment.maxDoc)
                    val maxPointer = idx.readVLong()
                    CodecUtil.checkFooter(idx)
                    legacy.chunkArrays(maxPointer)
                }
            } else {
                val index = Lucene8xStoredFieldsFormat.FieldsIndex.read(dir, segment, meta!!, "tvx", INDEX_CODEC_NAME)
                try {
                    chunks = index.chunkArrays()
                } finally {
                    index.input.close()
                }
            }
            if (version >= VERSION_NUM_CHUNKS) meta!!.readVLong()
            if (version >= VERSION_META) {
                meta!!.readVLong()
                meta.readVLong()
            }
            meta?.let { CodecUtil.checkFooter(it); it.close() }
            meta = null
            return TermVectorsReader.lucene8(vectors, fieldInfos, chunks.first, chunks.second, segment.maxDoc, deflate = false)
        } catch (e: Throwable) {
            meta?.close()
            vectors.close()
            throw e
        }
    }
}
