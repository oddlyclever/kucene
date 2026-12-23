package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SortMissingValue
import com.oddlyclever.kucene.compat.lucene.SortType
import com.oddlyclever.kucene.compat.lucene.SortedNumericSelector
import com.oddlyclever.kucene.compat.lucene.SortedSetSelector
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory

/**
 * Lucene's `Lucene70SegmentInfoFormat` (read-only), the `.si` format of the `Lucene80` and `Lucene84` codecs.
 * Its index sort is written with numeric type codes rather than sort-field provider names.
 */
public object Lucene70SegmentInfoFormat {
    internal const val CODEC_NAME: String = "Lucene70SegmentInfo"

    /**
     * Reads the `.si` file of [segmentName], checking its header id against [segmentId] and its footer checksum.
     *
     * @throws CorruptIndexException if the file is damaged or holds an unknown sort type, selector or flag.
     */
    public fun read(dir: Directory, segmentName: String, segmentId: ByteArray): SegmentInfo =
        readSegmentInfo(dir, segmentName, segmentId, CODEC_NAME, ::readLegacySortField)

    private fun readLegacySortField(input: DataInput): IndexSortField {
        val field = input.readString()
        var setSelector: SortedSetSelector? = null
        var numericSelector: SortedNumericSelector? = null
        val type = when (val id = input.readVInt()) {
            0 -> SortType.String
            1 -> SortType.Long
            2 -> SortType.Int
            3 -> SortType.Double
            4 -> SortType.Float
            5 -> {
                setSelector = when (val b = input.readByte().toInt()) {
                    0 -> SortedSetSelector.Min
                    1 -> SortedSetSelector.Max
                    2 -> SortedSetSelector.MiddleMin
                    3 -> SortedSetSelector.MiddleMax
                    else -> throw CorruptIndexException("invalid index SortedSetSelector ID: $b")
                }
                SortType.String
            }
            6 -> {
                val t = when (val b = input.readByte().toInt()) {
                    0 -> SortType.Long
                    1 -> SortType.Int
                    2 -> SortType.Double
                    3 -> SortType.Float
                    else -> throw CorruptIndexException("invalid index SortedNumericSortField type ID: $b")
                }
                numericSelector = when (val b = input.readByte().toInt()) {
                    0 -> SortedNumericSelector.Min
                    1 -> SortedNumericSelector.Max
                    else -> throw CorruptIndexException("invalid index SortedNumericSelector ID: $b")
                }
                t
            }
            else -> throw CorruptIndexException("invalid index sort field type ID: $id")
        }
        val reverse = when (val b = input.readByte().toInt()) {
            0 -> true
            1 -> false
            else -> throw CorruptIndexException("invalid index sort reverse: $b")
        }
        val flag = input.readByte().toInt()
        val missing: SortMissingValue? = if (flag == 0) {
            null
        } else {
            when (type) {
                SortType.String -> when (flag) {
                    1 -> SortMissingValue.StringLast
                    2 -> SortMissingValue.StringFirst
                    else -> throw CorruptIndexException("invalid missing value flag: $flag")
                }
                else -> {
                    if (flag != 1) throw CorruptIndexException("invalid missing value flag: $flag")
                    when (type) {
                        SortType.Long -> SortMissingValue.LongValue(input.readLong())
                        SortType.Int -> SortMissingValue.IntValue(input.readInt())
                        SortType.Double -> SortMissingValue.DoubleValue(Double.fromBits(input.readLong()))
                        SortType.Float -> SortMissingValue.FloatValue(Float.fromBits(input.readInt()))
                        else -> throw IllegalStateException("unhandled sortType=$type")
                    }
                }
            }
        }
        return when {
            setSelector != null -> IndexSortField.SortedSet(field, reverse, setSelector, missing)
            numericSelector != null -> IndexSortField.SortedNumeric(field, type, reverse, numericSelector, missing)
            else -> IndexSortField.Basic(field, type, reverse, missing)
        }
    }
}

/**
 * Lucene's `Lucene86SegmentInfoFormat` (read-only), the `.si` format of the `Lucene86` and `Lucene87` codecs,
 * which writes each index sort field under its sort-field provider's name.
 */
public object Lucene86SegmentInfoFormat {
    internal const val CODEC_NAME: String = "Lucene86SegmentInfo"

    /**
     * Reads the `.si` file of [segmentName], checking its header id against [segmentId] and its footer checksum.
     *
     * @throws CorruptIndexException if the file is damaged or its index sort names an unknown provider.
     */
    public fun read(dir: Directory, segmentName: String, segmentId: ByteArray): SegmentInfo =
        readSegmentInfo(dir, segmentName, segmentId, CODEC_NAME) { IndexSortField.read(it) }
}

private fun readSegmentInfo(
    dir: Directory,
    segmentName: String,
    segmentId: ByteArray,
    codecName: String,
    readSortField: (DataInput) -> IndexSortField,
): SegmentInfo {
    val fileName = IndexFileNames.segmentFileName(segmentName, "", "si")
    EndiannessReverserUtil.openChecksumInput(dir, fileName).use { input ->
        CodecUtil.checkIndexHeader(input, codecName, 0, 0, segmentId, "")
        val version = LuceneVersion(input.readInt(), input.readInt(), input.readInt())
        val minVersion = when (val marker = input.readByte().toInt()) {
            0 -> null
            1 -> LuceneVersion(input.readInt(), input.readInt(), input.readInt())
            else -> throw CorruptIndexException("Illegal boolean value $marker in $fileName")
        }
        val docCount = input.readInt()
        if (docCount < 0) throw CorruptIndexException("invalid docCount: $docCount in $fileName")
        val isCompoundFile = input.readByte().toInt() == 1
        val diagnostics = input.readMapOfStrings()
        val files = input.readSetOfStrings()
        val attributes = input.readMapOfStrings()
        val numSortFields = input.readVInt()
        if (numSortFields < 0) throw CorruptIndexException("invalid index sort field count: $numSortFields in $fileName")
        val indexSort = if (numSortFields > 0) List(numSortFields) { readSortField(input) } else null
        CodecUtil.checkFooter(input)
        return SegmentInfo(
            segmentName, segmentId.copyOf(), version, minVersion, docCount, isCompoundFile, false, diagnostics, files, attributes,
            indexSort = indexSort,
        )
    }
}
