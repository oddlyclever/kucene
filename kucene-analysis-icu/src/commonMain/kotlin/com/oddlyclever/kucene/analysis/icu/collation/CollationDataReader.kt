package com.oddlyclever.kucene.analysis.icu.collation

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.Normalizer2Data

/** A root collation or a locale tailoring: its data and default settings, like ICU's `CollationTailoring`. */
internal class CollationTailoring(baseSettings: CollationSettings?) {
    lateinit var data: CollationData
    var settings: CollationSettings = baseSettings?.copy() ?: CollationSettings()
    var ownedData: CollationData? = null
    var unsafeBackwardSet: CodePointSet? = null
    var version = 0
    var rules = ""

    fun ensureOwnedData(): CollationData {
        val d = ownedData ?: CollationData(NfcData).also { ownedData = it }
        data = d
        return d
    }

    fun getUCAVersion(): Int = ((version shr 12) and 0xff0) or ((version shr 14) and 3)
}

/** The canonical (NFC) normalization data collation iterates over, from Kucene's Unicode 16 tables. */
internal object NfcData : NfcImpl {
    private val nfc = Normalizer2Data.nfc

    override fun getFCD16(c: Int): Int = nfc.fcd16(c)

    override fun decompose(text: CharSequence, start: Int, limit: Int): String = Normalizer2.NFD.normalize(text.subSequence(start, limit))

    override fun hasLccc(c: Int): Boolean = (nfc.fcd16(c) shr 8) != 0

    /** Every code point whose canonical decomposition starts with a non-zero combining class, like `addLcccChars`. */
    fun addLcccChars(set: CodePointSet) {
        for (c in nfc.codePointsWithCccOrDecomposition()) if (hasLccc(c)) set.add(c)
    }
}

/** Reads ICU's binary collation data (`ucadata.icu` and tailoring binaries), ported from ICU4J 77.1's `CollationDataReader`. */
internal object CollationDataReader {
    private const val IX_INDEXES_LENGTH = 0
    private const val IX_OPTIONS = 1
    private const val IX_JAMO_CE32S_START = 4
    private const val IX_REORDER_CODES_OFFSET = 5
    private const val IX_REORDER_TABLE_OFFSET = 6
    private const val IX_TRIE_OFFSET = 7
    private const val IX_RESERVED8_OFFSET = 8
    private const val IX_CES_OFFSET = 9
    private const val IX_RESERVED10_OFFSET = 10
    private const val IX_CE32S_OFFSET = 11
    private const val IX_ROOT_ELEMENTS_OFFSET = 12
    private const val IX_CONTEXTS_OFFSET = 13
    private const val IX_UNSAFE_BWD_OFFSET = 14
    private const val IX_FAST_LATIN_TABLE_OFFSET = 15
    private const val IX_SCRIPTS_OFFSET = 16
    private const val IX_COMPRESSIBLE_BYTES_OFFSET = 17
    private const val IX_RESERVED18_OFFSET = 18
    private const val IX_TOTAL_SIZE = 19
    private const val DATA_FORMAT = 0x55436f6c
    private const val IX_SEC_TER_BOUNDARIES = 4
    private const val IX_COMMON_SEC_AND_TER_CE = 3

    /**
     * Reads [bytes] into [tailoring], over [base] for a tailoring or with `base == null` for the root.
     *
     * @throws IllegalArgumentException if the data is damaged or does not fit the base.
     */
    fun read(base: CollationTailoring?, bytes: ByteArray, tailoring: CollationTailoring) {
        val inBytes = IcuByteReader(bytes)
        val header = inBytes.readHeader(DATA_FORMAT)
        require(header[0] == 5) { "Unsupported collation data format version ${header[0]}" }
        tailoring.version = (header[4] shl 24) or (header[5] shl 16) or (header[6] shl 8) or header[7]
        if (base != null) require(base.getUCAVersion() == tailoring.getUCAVersion()) { "Tailoring UCA version differs from base data UCA version" }
        val inLength = inBytes.remaining
        require(inLength >= 8) { "not enough bytes" }
        val indexesLength = inBytes.getInt()
        require(indexesLength >= 2 && inLength >= indexesLength * 4) { "not enough indexes" }
        val inIndexes = IntArray(IX_TOTAL_SIZE + 1)
        inIndexes[0] = indexesLength
        for (i in 1 until minOf(indexesLength, inIndexes.size)) inIndexes[i] = inBytes.getInt()
        for (i in indexesLength until inIndexes.size) inIndexes[i] = -1
        if (indexesLength > inIndexes.size) inBytes.skip((indexesLength - inIndexes.size) * 4)
        val totalLength = when {
            indexesLength > IX_TOTAL_SIZE -> inIndexes[IX_TOTAL_SIZE]
            indexesLength > IX_REORDER_CODES_OFFSET -> inIndexes[indexesLength - 1]
            else -> 0
        }
        require(inLength >= totalLength) { "not enough bytes" }
        val baseData = base?.data

        fun part(index: Int): Int = inIndexes[index + 1] - inIndexes[index]

        var length = part(IX_REORDER_CODES_OFFSET)
        val reorderCodes: IntArray
        var reorderCodesLength: Int
        if (length >= 4) {
            require(baseData != null) { "Collation base data must not reorder scripts" }
            reorderCodesLength = length / 4
            reorderCodes = inBytes.getInts(reorderCodesLength, length and 3)
            var reorderRangesLength = 0
            while (reorderRangesLength < reorderCodesLength && (reorderCodes[reorderCodesLength - reorderRangesLength - 1] and 0xffff0000.toInt()) != 0) {
                ++reorderRangesLength
            }
            reorderCodesLength -= reorderRangesLength
        } else {
            reorderCodes = IntArray(0)
            reorderCodesLength = 0
            inBytes.skip(length)
        }

        var reorderTable: ByteArray? = null
        length = part(IX_REORDER_TABLE_OFFSET)
        if (length >= 256) {
            require(reorderCodesLength != 0) { "Reordering table without reordering codes" }
            reorderTable = ByteArray(256) { inBytes.get() }
            length -= 256
        }
        inBytes.skip(length)

        if (baseData != null) {
            require(baseData.numericPrimary == (inIndexes[IX_OPTIONS].toLong() and 0xff000000L)) { "Tailoring numeric primary weight differs from base data" }
        }
        var data: CollationData? = null
        length = part(IX_TRIE_OFFSET)
        if (length >= 8) {
            data = tailoring.ensureOwnedData()
            data.base = baseData
            data.numericPrimary = inIndexes[IX_OPTIONS].toLong() and 0xff000000L
            val trie = Trie2_32.createFromSerialized(inBytes)
            data.trie = trie
            val trieLength = trie.serializedLength
            require(trieLength <= length) { "Not enough bytes for the mappings trie" }
            length -= trieLength
        } else if (baseData != null) {
            tailoring.data = baseData
        } else {
            throw IllegalArgumentException("Missing collation data mappings")
        }
        inBytes.skip(length)

        inBytes.skip(part(IX_RESERVED8_OFFSET))

        length = part(IX_CES_OFFSET)
        if (length >= 8) {
            require(data != null) { "Tailored ces without tailored trie" }
            data.ces = inBytes.getLongs(length / 8, length and 7)
        } else {
            inBytes.skip(length)
        }

        inBytes.skip(part(IX_RESERVED10_OFFSET))

        length = part(IX_CE32S_OFFSET)
        if (length >= 4) {
            require(data != null) { "Tailored ce32s without tailored trie" }
            data.ce32s = inBytes.getInts(length / 4, length and 3)
        } else {
            inBytes.skip(length)
        }

        val jamoCE32sStart = inIndexes[IX_JAMO_CE32S_START]
        if (jamoCE32sStart >= 0) {
            require(data != null && data.ce32s.isNotEmpty()) { "JamoCE32sStart index into non-existent ce32s[]" }
            data.jamoCE32s = data.ce32s.copyOfRange(jamoCE32sStart, jamoCE32sStart + CollationData.JAMO_CE32S_LENGTH)
        } else if (data != null) {
            require(baseData != null) { "Missing Jamo CE32s for Hangul processing" }
            data.jamoCE32s = baseData.jamoCE32s
        }

        length = part(IX_ROOT_ELEMENTS_OFFSET)
        if (length >= 4) {
            val rootElementsLength = length / 4
            require(data != null) { "Root elements but no mappings" }
            require(rootElementsLength > IX_SEC_TER_BOUNDARIES) { "Root elements array too short" }
            data.rootElements = LongArray(rootElementsLength) { inBytes.getInt().toLong() and 0xffffffffL }
            require(data.rootElements!![IX_COMMON_SEC_AND_TER_CE] == Collation.COMMON_SEC_AND_TER_CE.toLong()) {
                "Common sec/ter weights in base data differ from the hardcoded value"
            }
            require((data.rootElements!![IX_SEC_TER_BOUNDARIES] ushr 24) >= CollationKeys.SEC_COMMON_HIGH) { "[fixed last secondary common byte] is too low" }
            length = length and 3
        }
        inBytes.skip(length)

        length = part(IX_CONTEXTS_OFFSET)
        if (length >= 2) {
            require(data != null) { "Tailored contexts without tailored trie" }
            data.contexts = inBytes.getString(length / 2, length and 1)
        } else {
            inBytes.skip(length)
        }

        length = part(IX_UNSAFE_BWD_OFFSET)
        if (length >= 2) {
            require(data != null) { "Unsafe-backward-set but no mappings" }
            val set: CodePointSet
            if (baseData == null) {
                set = CodePointSet()
                set.add(0xdc00, 0xdfff)
                NfcData.addLcccChars(set)
            } else {
                set = baseData.unsafeBackwardSet.copy()
            }
            val unsafeData = inBytes.getChars(length / 2, length and 1)
            length = 0
            for (range in serializedSetRanges(unsafeData)) set.add(range.first, range.last)
            var c = 0x10000
            var lead = 0xd800
            while (lead < 0xdc00) {
                if (!set.containsNone(c, c + 0x3ff)) set.add(lead)
                ++lead
                c += 0x400
            }
            tailoring.unsafeBackwardSet = set
            data.unsafeBackwardSet = set
        } else if (data != null) {
            require(baseData != null) { "Missing unsafe-backward-set" }
            data.unsafeBackwardSet = baseData.unsafeBackwardSet
        }
        inBytes.skip(length)

        length = part(IX_FAST_LATIN_TABLE_OFFSET)
        if (data != null) {
            data.fastLatinTable = null
            data.fastLatinTableHeader = null
            if (((inIndexes[IX_OPTIONS] shr 16) and 0xff) == FAST_LATIN_VERSION) {
                if (length >= 2) {
                    val header0 = inBytes.getChar()
                    val headerLength = header0.code and 0xff
                    val tableHeader = CharArray(headerLength)
                    tableHeader[0] = header0
                    for (i in 1 until headerLength) tableHeader[i] = inBytes.getChar()
                    data.fastLatinTableHeader = tableHeader
                    data.fastLatinTable = inBytes.getChars(length / 2 - headerLength, length and 1)
                    length = 0
                } else if (baseData != null) {
                    data.fastLatinTable = baseData.fastLatinTable
                    data.fastLatinTableHeader = baseData.fastLatinTableHeader
                }
            }
        }
        inBytes.skip(length)

        length = part(IX_SCRIPTS_OFFSET)
        if (length >= 2) {
            require(data != null) { "Script order data but no mappings" }
            val scriptsLength = length / 2
            data.numScripts = inBytes.getChar().code
            val scriptStartsLength = scriptsLength - (1 + data.numScripts + 16)
            require(scriptStartsLength > 2) { "Script order data too short" }
            data.scriptsIndex = inBytes.getChars(data.numScripts + 16, 0)
            data.scriptStarts = inBytes.getChars(scriptStartsLength, 0)
            length -= scriptsLength * 2
            require(
                data.scriptStarts[0].code == 0 && data.scriptStarts[1].code == ((Collation.MERGE_SEPARATOR_BYTE + 1) shl 8) &&
                    data.scriptStarts[scriptStartsLength - 1].code == (Collation.TRAIL_WEIGHT_BYTE shl 8),
            ) { "Script order data not valid" }
        } else if (data != null && baseData != null) {
            data.numScripts = baseData.numScripts
            data.scriptsIndex = baseData.scriptsIndex
            data.scriptStarts = baseData.scriptStarts
        }
        inBytes.skip(length)

        length = part(IX_COMPRESSIBLE_BYTES_OFFSET)
        if (length >= 256) {
            require(data != null) { "Data for compressible primary lead bytes but no mappings" }
            data.compressibleBytes = BooleanArray(256) { inBytes.get().toInt() != 0 }
            length -= 256
        } else if (data != null) {
            require(baseData != null) { "Missing data for compressible primary lead bytes" }
            data.compressibleBytes = baseData.compressibleBytes
        }
        inBytes.skip(length)

        val options = inIndexes[IX_OPTIONS] and 0xffff
        val ts = tailoring.settings
        if (options == ts.options && ts.variableTop != 0L && reorderCodes.copyOf(reorderCodesLength).contentEquals(ts.reorderCodes)) return
        val settings = ts.copy()
        settings.options = options
        settings.variableTop = tailoring.data.getLastPrimaryForGroup(ReorderCodes.FIRST + settings.getMaxVariable())
        require(settings.variableTop != 0L) { "The maxVariable could not be mapped to a variableTop" }
        if (reorderCodesLength != 0) settings.aliasReordering(baseData!!, reorderCodes, reorderCodesLength, reorderTable)
        tailoring.settings = settings
    }

    private const val FAST_LATIN_VERSION = 2

    /** The ranges of a serialized `USerializedSet` (`USerializedSet.getSet`). */
    private fun serializedSetRanges(array: CharArray): List<IntRange> {
        var length = array[0].code
        var bmpLength: Int
        var offset = 1
        if (length and 0x8000 != 0) {
            length = length and 0x7fff
            bmpLength = array[1].code
            offset = 2
        } else {
            bmpLength = length
        }
        val set = IntArray(bmpLength + (length - bmpLength) / 2)
        for (i in 0 until bmpLength) set[i] = array[offset + i].code
        var j = bmpLength
        var i = bmpLength
        while (i < length) {
            set[j++] = (array[offset + i].code shl 16) or array[offset + i + 1].code
            i += 2
        }
        val ranges = ArrayList<IntRange>()
        var k = 0
        while (k < set.size) {
            val start = set[k]
            val end = if (k + 1 < set.size) set[k + 1] - 1 else 0x10ffff
            ranges += start..end
            k += 2
        }
        return ranges
    }
}
