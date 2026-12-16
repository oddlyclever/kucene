package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.BkdReader
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.PointValues
import com.oddlyclever.kucene.compat.lucene.PointsSource
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput

/**
 * Read-only support for Apache Lucene's `Lucene60PointsFormat` (`.dii` index + `.dim` BKD data),
 * used by Lucene 6.0 through Lucene 8.5.
 */
public object Lucene60PointsFormat {
    /** Filename extension for the BKD leaf blocks and tree index. */
    public const val DATA_EXTENSION: String = "dim"

    /** Filename extension for the per-field file pointers. */
    public const val INDEX_EXTENSION: String = "dii"

    internal const val DATA_CODEC_NAME: String = "Lucene60PointsFormatData"
    internal const val META_CODEC_NAME: String = "Lucene60PointsFormatMeta"

    internal const val DATA_VERSION_START: Int = 0
    internal const val DATA_VERSION_CURRENT: Int = DATA_VERSION_START
    internal const val INDEX_VERSION_START: Int = 0
    internal const val INDEX_VERSION_CURRENT: Int = INDEX_VERSION_START

    /**
     * Opens `.dii` and `.dim` for [segment], validates headers and footers, and returns a [Lucene60PointsReader].
     */
    public fun open(
        dir: Directory,
        segment: SegmentInfo,
        fieldInfos: FieldInfos,
        segmentSuffix: String = "",
    ): Lucene60PointsReader {
        val indexName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, INDEX_EXTENSION)
        val fieldToFileOffset = LinkedHashMap<Int, Long>()
        EndiannessReverserUtil.openChecksumInput(dir, indexName).use { indexIn ->
            CodecUtil.checkIndexHeader(
                indexIn,
                META_CODEC_NAME,
                INDEX_VERSION_START,
                INDEX_VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )
            val count = indexIn.readVInt()
            repeat(count) {
                val fieldNumber = indexIn.readVInt()
                val fp = indexIn.readVLong()
                fieldToFileOffset[fieldNumber] = fp
            }
            CodecUtil.checkFooter(indexIn)
        }

        val dataName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, DATA_EXTENSION)
        val dataIn = EndiannessReverserUtil.openInput(dir, dataName)
        return try {
            CodecUtil.checkIndexHeader(
                dataIn,
                DATA_CODEC_NAME,
                DATA_VERSION_START,
                DATA_VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )
            CodecUtil.retrieveChecksum(dataIn)

            val byNumber = LinkedHashMap<Int, PointValues>()
            val byName = LinkedHashMap<String, PointValues>()
            for ((fieldNumber, fp) in fieldToFileOffset) {
                dataIn.seek(fp)
                val reader = BkdReader(dataIn, dataIn, dataIn)
                byNumber[fieldNumber] = reader
                fieldInfos.byNumber(fieldNumber)?.let { byName[it.name] = reader }
            }
            Lucene60PointsReader(byName, byNumber, dataIn)
        } catch (t: Throwable) {
            try {
                dataIn.close()
            } catch (suppressed: Throwable) {
                t.addSuppressed(suppressed)
            }
            throw t
        }
    }
}

/**
 * Open BKD point readers for one segment opened by [Lucene60PointsFormat.open].
 */
public class Lucene60PointsReader internal constructor(
    private val readersByName: Map<String, PointValues>,
    private val readersByNumber: Map<Int, PointValues>,
    private val dataIn: IndexInput,
) : PointsSource {
    override operator fun get(fieldName: String): PointValues? = readersByName[fieldName]

    override fun getValues(field: String): PointValues? = readersByName[field]

    override fun byNumber(fieldNumber: Int): PointValues? = readersByNumber[fieldNumber]

    override fun checkIntegrity() {
        CodecUtil.checksumEntireFile(dataIn)
    }

    override fun close() {
        dataIn.close()
    }
}

/**
 * Read-only support for Apache Lucene's `Lucene86PointsFormat` (`.kdm` meta + `.kdi` index + `.kdd` data),
 * used by Lucene 8.6 through Lucene 8.11.
 */
public object Lucene86PointsFormat {
    /** File extension for BKD leaf data blocks. */
    public const val DATA_EXTENSION: String = "kdd"

    /** File extension for packed BKD inner-node index trees. */
    public const val INDEX_EXTENSION: String = "kdi"

    /** File extension for points metadata. */
    public const val META_EXTENSION: String = "kdm"

    internal const val DATA_CODEC_NAME: String = "Lucene86PointsFormatData"
    internal const val INDEX_CODEC_NAME: String = "Lucene86PointsFormatIndex"
    internal const val META_CODEC_NAME: String = "Lucene86PointsFormatMeta"

    internal const val VERSION_START: Int = 0
    internal const val VERSION_CURRENT: Int = VERSION_START

    /**
     * Opens `.kdm`, `.kdi`, and `.kdd` for [segment], validates headers and footers, and returns a
     * [Lucene86PointsReader].
     */
    public fun open(
        dir: Directory,
        segment: SegmentInfo,
        fieldInfos: FieldInfos,
        segmentSuffix: String = "",
    ): Lucene86PointsReader {
        val metaName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)
        val indexName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, INDEX_EXTENSION)
        val dataName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, DATA_EXTENSION)

        val indexIn = EndiannessReverserUtil.openInput(dir, indexName)
        var dataIn: IndexInput? = null
        try {
            CodecUtil.checkIndexHeader(
                indexIn,
                INDEX_CODEC_NAME,
                VERSION_START,
                VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )

            dataIn = EndiannessReverserUtil.openInput(dir, dataName)
            CodecUtil.checkIndexHeader(
                dataIn,
                DATA_CODEC_NAME,
                VERSION_START,
                VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )

            val byNumber = LinkedHashMap<Int, PointValues>()
            val byName = LinkedHashMap<String, PointValues>()
            val indexLength: Long
            val dataLength: Long

            EndiannessReverserUtil.openChecksumInput(dir, metaName).use { metaIn ->
                CodecUtil.checkIndexHeader(
                    metaIn,
                    META_CODEC_NAME,
                    VERSION_START,
                    VERSION_CURRENT,
                    segment.id,
                    segmentSuffix,
                )
                while (true) {
                    val fieldNumber = metaIn.readInt()
                    if (fieldNumber == -1) break
                    if (fieldNumber < 0) {
                        throw CorruptIndexException("Illegal field number in points meta: $fieldNumber")
                    }
                    val reader = BkdReader(metaIn, indexIn, dataIn)
                    byNumber[fieldNumber] = reader
                    fieldInfos.byNumber(fieldNumber)?.let { byName[it.name] = reader }
                }
                indexLength = metaIn.readLong()
                dataLength = metaIn.readLong()
                CodecUtil.checkFooter(metaIn)
            }

            if (indexLength != indexIn.length) {
                throw CorruptIndexException("Points index length mismatch: expected=$indexLength actual=${indexIn.length}")
            }
            if (dataLength != dataIn.length) {
                throw CorruptIndexException("Points data length mismatch: expected=$dataLength actual=${dataIn.length}")
            }
            CodecUtil.retrieveChecksum(indexIn)
            CodecUtil.retrieveChecksum(dataIn)
            return Lucene86PointsReader(byName, byNumber, indexIn, dataIn)
        } catch (t: Throwable) {
            try {
                dataIn?.close()
            } catch (suppressed: Throwable) {
                t.addSuppressed(suppressed)
            }
            try {
                indexIn.close()
            } catch (suppressed: Throwable) {
                t.addSuppressed(suppressed)
            }
            throw t
        }
    }
}

/**
 * Open BKD point readers for one segment opened by [Lucene86PointsFormat.open].
 */
public class Lucene86PointsReader internal constructor(
    private val readersByName: Map<String, PointValues>,
    private val readersByNumber: Map<Int, PointValues>,
    private val indexIn: IndexInput,
    private val dataIn: IndexInput,
) : PointsSource {
    override operator fun get(fieldName: String): PointValues? = readersByName[fieldName]

    override fun getValues(field: String): PointValues? = readersByName[field]

    override fun byNumber(fieldNumber: Int): PointValues? = readersByNumber[fieldNumber]

    override fun checkIntegrity() {
        CodecUtil.checksumEntireFile(indexIn)
        CodecUtil.checksumEntireFile(dataIn)
    }

    override fun close() {
        var firstError: Throwable? = null
        try {
            indexIn.close()
        } catch (t: Throwable) {
            firstError = t
        }
        try {
            dataIn.close()
        } catch (t: Throwable) {
            if (firstError == null) firstError = t else firstError.addSuppressed(t)
        }
        if (firstError != null) throw firstError
    }
}
