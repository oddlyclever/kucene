package com.oddlyclever.kucene.analysis.morph

/** Alias for [MorphDictionary] matching `org.apache.lucene.analysis.morph.Dictionary`. */
public typealias Dictionary<T> = MorphDictionary<T>

/** Alias for [MorphTokenType] matching `org.apache.lucene.analysis.morph.TokenType`. */
public typealias TokenType = MorphTokenType

/**
 * Pure-Kotlin base class for binary morphological dictionaries, matching Apache Lucene's
 * `org.apache.lucene.analysis.morph.BinaryDictionary`.
 */
public abstract class BinaryDictionary<T : MorphData>(
    protected val buffer: ByteArray,
    protected val targetMapOffsets: IntArray,
    protected val targetMap: IntArray,
) : MorphDictionary<T> {
    /**
     * Looks up the slice of word IDs mapped from FST/lexicon [sourceId] in [targetMap].
     */
    public fun lookupWordIds(sourceId: Int): IntArray {
        if (sourceId < 0 || sourceId + 1 >= targetMapOffsets.size) return IntArray(0)
        val start = targetMapOffsets[sourceId]
        val end = targetMapOffsets[sourceId + 1]
        if (start < 0 || end <= start || end > targetMap.size) return IntArray(0)
        return targetMap.copyOfRange(start, end)
    }

    public companion object {
        /** Filename suffix for serialized binary dictionary entries. */
        public const val DICT_FILENAME_SUFFIX: String = "\$buffer.dat"

        /** Filename suffix for serialized word-ID target maps. */
        public const val TARGETMAP_FILENAME_SUFFIX: String = "\$targetMap.dat"

        /** Filename suffix for serialized part-of-speech tables. */
        public const val POSDICT_FILENAME_SUFFIX: String = "\$posDict.dat"
    }
}

/**
 * Sequential byte-buffer writer for encoding morphological dictionary entries and POS metadata in
 * pure Kotlin, matching Apache Lucene's `org.apache.lucene.analysis.morph.DictionaryEntryWriter`.
 */
public abstract class DictionaryEntryWriter(
    initialCapacity: Int = 1024,
) {
    /** Backing encoded entry byte array. */
    protected var buffer: ByteArray = ByteArray(maxOf(initialCapacity, 16))

    /** Current write cursor position within [buffer]. */
    protected var position: Int = 0

    /** Collected distinct POS strings indexed by dictionary entries. */
    protected val posDict: MutableList<String> = ArrayList()

    /** Returns the current byte offset within [buffer]. */
    public fun currentPosition(): Int = position

    /** Grows [buffer] if fewer than [additional] free bytes remain. */
    protected fun ensureCapacity(additional: Int) {
        val needed = position + additional
        if (needed <= buffer.size) return
        var newSize = buffer.size * 2
        while (newSize < needed) {
            newSize *= 2
        }
        buffer = buffer.copyOf(newSize)
    }

    /** Writes a single signed byte at [position]. */
    protected fun writeByte(value: Byte) {
        ensureCapacity(1)
        buffer[position++] = value
    }

    /** Writes a big-endian 16-bit integer at [position]. */
    protected fun writeShort(value: Short) {
        ensureCapacity(2)
        val v = value.toInt()
        buffer[position++] = (v ushr 8).toByte()
        buffer[position++] = v.toByte()
    }

    /** Writes a big-endian 32-bit integer at [position]. */
    protected fun writeInt(value: Int) {
        ensureCapacity(4)
        buffer[position++] = (value ushr 24).toByte()
        buffer[position++] = (value ushr 16).toByte()
        buffer[position++] = (value ushr 8).toByte()
        buffer[position++] = value.toByte()
    }

    /** Writes all bytes of [bytes] at [position]. */
    protected fun writeBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        ensureCapacity(bytes.size)
        bytes.copyInto(buffer, destinationOffset = position)
        position += bytes.size
    }

    /** Encodes a parsed CSV [entry] row into [buffer] and returns the entry byte length. */
    protected abstract fun putEntry(entry: Array<String>): Int

    /** Internal bridge allowing [BinaryDictionaryWriter] to encode [entry]. */
    internal fun encodeEntry(entry: Array<String>): Int = putEntry(entry)

    /** Returns a copy of the written entry bytes up to [currentPosition]. */
    public fun toByteArray(): ByteArray = buffer.copyOf(position)

    /** Returns an immutable snapshot of [posDict]. */
    public fun posDictionarySnapshot(): List<String> = posDict.toList()
}

/**
 * Writer assembling binary morphological dictionary bytes alongside source-ID-to-word-ID mappings,
 * matching Apache Lucene's `org.apache.lucene.analysis.morph.BinaryDictionaryWriter`.
 */
public abstract class BinaryDictionaryWriter<T : BinaryDictionary<out MorphData>>(
    private val baseName: String,
    protected val entryWriter: DictionaryEntryWriter,
) {
    private val mappings = HashMap<Int, MutableList<Int>>()

    /** Encodes [entry] via [entryWriter] and returns its offset before writing. */
    public fun put(entry: Array<String>): Int {
        val offset = entryWriter.currentPosition()
        entryWriter.encodeEntry(entry)
        return offset
    }

    /** Associates dictionary entry [wordId] with FST/surface [sourceId]. */
    protected fun addMapping(sourceId: Int, wordId: Int) {
        mappings.getOrPut(sourceId) { ArrayList() }.add(wordId)
    }

    /** Returns the configured base resource/file name prefix. */
    public fun getBaseFileName(): String = baseName

    /**
     * Compiles recorded source-ID mappings into `(targetMapOffsets, targetMap)` arrays suitable for
     * constructing a [BinaryDictionary].
     */
    public fun buildTargetMap(): Pair<IntArray, IntArray> {
        if (mappings.isEmpty()) return intArrayOf(0) to IntArray(0)
        val maxSourceId = mappings.keys.maxOrNull() ?: 0
        val offsets = IntArray(maxSourceId + 2)
        val flat = ArrayList<Int>()
        for (sourceId in 0..maxSourceId) {
            offsets[sourceId] = flat.size
            val words = mappings[sourceId]
            if (words != null) {
                flat.addAll(words)
            }
        }
        offsets[maxSourceId + 1] = flat.size
        return offsets to flat.toIntArray()
    }

    /** Returns the compiled binary dictionary entry byte array. */
    public fun toDictionaryBytes(): ByteArray = entryWriter.toByteArray()
}

/**
 * Builder/writer producing pure-KMP [CharacterDefinition] tables from per-code-point categories and
 * invoke/group rules, matching Apache Lucene's `org.apache.lucene.analysis.morph.CharacterDefinitionWriter`.
 */
public class CharacterDefinitionWriter(
    private val defaultClassId: Byte,
    private val classCount: Int,
    private val lookupCharacterClass: (String) -> Byte,
) {
    private val builder = CharacterDefinition.Builder(classCount = classCount, defaultClass = defaultClassId)

    /** Assigns the character class named [characterClassName] to BMP [codePoint]. */
    public fun putCharacterCategory(codePoint: Int, characterClassName: String) {
        if (codePoint in 0..0xFFFF) {
            builder.setCategory(codePoint.toChar(), lookupCharacterClass(characterClassName))
        }
    }

    /** Configures `invoke`, `group`, and `length` settings for [characterClassName]. */
    public fun putInvokeDefinition(characterClassName: String, invoke: Int, group: Int, length: Int) {
        require(length >= 0) { "length must be non-negative, got $length" }
        val classId = lookupCharacterClass(characterClassName)
        builder.setClassFlags(classId, invoke != 0, group != 0)
    }

    /** Builds the resulting [CharacterDefinition]. */
    public fun build(): CharacterDefinition = builder.build()
}

/**
 * Builder/writer producing pure-KMP [ConnectionCosts] bigram transition matrices, matching Apache
 * Lucene's `org.apache.lucene.analysis.morph.ConnectionCostsWriter`.
 */
public class ConnectionCostsWriter(
    private val forwardSize: Int,
    private val backwardSize: Int,
) {
    private val costs = ShortArray(forwardSize * backwardSize)

    /** Records transition [cost] for `(forwardId, backwardId)`. */
    public fun add(forwardId: Int, backwardId: Int, cost: Int) {
        require(forwardId in 0 until forwardSize) { "forwardId $forwardId out of 0 until $forwardSize" }
        require(backwardId in 0 until backwardSize) { "backwardId $backwardId out of 0 until $backwardSize" }
        costs[backwardId * forwardSize + forwardId] = cost.toShort()
    }

    /** Builds the resulting [ConnectionCosts] table. */
    public fun build(): ConnectionCosts = ConnectionCosts.fromMatrix(forwardSize, backwardSize) { set ->
        for (b in 0 until backwardSize) {
            for (f in 0 until forwardSize) {
                val c = costs[b * forwardSize + f]
                if (c.toInt() != 0) {
                    set(f, b, c)
                }
            }
        }
    }
}
