package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.DocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory

/**
 * Lucene's `Lucene60FieldInfosFormat` (read-only), the `.fnm` format of every Lucene 8.x codec. It records no
 * vectors, doc-values skip index or parent field, so those read as absent.
 */
public object Lucene60FieldInfosFormat {
    internal const val CODEC_NAME: String = "Lucene60FieldInfos"
    internal const val FORMAT_START: Int = 0
    internal const val FORMAT_SELECTIVE_INDEXING: Int = 2
    private const val STORE_TERMVECTOR = 0x1
    private const val OMIT_NORMS = 0x2
    private const val STORE_PAYLOADS = 0x4
    private const val SOFT_DELETES_FIELD = 0x8

    /**
     * Reads the field infos of [segment], from the generation named by [segmentSuffix] when doc-values updates
     * wrote a newer one.
     *
     * @throws CorruptIndexException if the file is damaged or holds an invalid field number, index options or
     *   doc-values type.
     */
    public fun read(dir: Directory, segment: SegmentInfo, segmentSuffix: String = ""): FieldInfos {
        val fileName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, "fnm")
        EndiannessReverserUtil.openChecksumInput(dir, fileName).use { input ->
            val version = CodecUtil.checkIndexHeader(input, CODEC_NAME, FORMAT_START, FORMAT_SELECTIVE_INDEXING, segment.id, segmentSuffix)
            val size = input.readVInt()
            val fields = ArrayList<FieldInfo>(size)
            repeat(size) {
                val name = input.readString()
                val number = input.readVInt()
                if (number < 0) throw CorruptIndexException("invalid field number for field: $name, fieldNumber=$number")
                val bits = input.readByte().toInt()
                val indexOptions = when (val b = input.readByte().toInt()) {
                    0 -> IndexOptions.None
                    1 -> IndexOptions.Docs
                    2 -> IndexOptions.DocsAndFreqs
                    3 -> IndexOptions.DocsAndFreqsAndPositions
                    4 -> IndexOptions.DocsAndFreqsAndPositionsAndOffsets
                    else -> throw CorruptIndexException("invalid IndexOptions byte: $b")
                }
                val docValuesType = when (val b = input.readByte().toInt()) {
                    0 -> DocValuesType.None
                    1 -> DocValuesType.Numeric
                    2 -> DocValuesType.Binary
                    3 -> DocValuesType.Sorted
                    4 -> DocValuesType.SortedSet
                    5 -> DocValuesType.SortedNumeric
                    else -> throw CorruptIndexException("invalid docvalues byte: $b")
                }
                val dvGen = input.readLong()
                val attributes = input.readMapOfStrings()
                val pointDims = input.readVInt()
                var pointIndexDims = pointDims
                var pointNumBytes = 0
                if (pointDims != 0) {
                    if (version >= FORMAT_SELECTIVE_INDEXING) pointIndexDims = input.readVInt()
                    pointNumBytes = input.readVInt()
                }
                fields += try {
                    FieldInfo(
                        name, number,
                        storeTermVectors = bits and STORE_TERMVECTOR != 0,
                        omitNorms = bits and OMIT_NORMS != 0,
                        storePayloads = bits and STORE_PAYLOADS != 0,
                        indexOptions = indexOptions,
                        docValuesType = docValuesType,
                        docValuesGen = dvGen,
                        attributes = attributes,
                        pointDimensionCount = pointDims,
                        pointIndexDimensionCount = pointIndexDims,
                        pointNumBytes = pointNumBytes,
                        isSoftDeletesField = bits and SOFT_DELETES_FIELD != 0,
                    )
                } catch (e: IllegalStateException) {
                    throw CorruptIndexException("invalid fieldinfo for field: $name, fieldNumber=$number", e)
                } catch (e: IllegalArgumentException) {
                    throw CorruptIndexException("invalid fieldinfo for field: $name, fieldNumber=$number", e)
                }
            }
            CodecUtil.checkFooter(input)
            return FieldInfos(fields)
        }
    }
}
