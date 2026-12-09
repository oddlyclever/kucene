package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.ArrayUtil
import kotlin.reflect.KClass

/**
 * Attribute that can serialize its term representation to UTF-8 / binary bytes, matching Apache
 * Lucene's `org.apache.lucene.analysis.tokenattributes.TermToBytesRefAttribute`.
 */
public interface TermToBytesRefAttribute : Attribute {
    /** Returns the encoded byte representation of the current term, or `null` if unset. */
    public fun getBytesRef(): ByteArray?
}

/**
 * Attribute holding a raw binary term payload, matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.BytesTermAttribute`.
 */
public interface BytesTermAttribute : TermToBytesRefAttribute {
    /** Updates the stored binary term bytes to [bytes]. */
    public fun setBytesRef(bytes: ByteArray?)
}

/**
 * Default implementation of [BytesTermAttribute] and [TermToBytesRefAttribute], matching Apache
 * Lucene's `org.apache.lucene.analysis.tokenattributes.BytesTermAttributeImpl`.
 */
public open class BytesTermAttributeImpl :
    AttributeImpl(),
    BytesTermAttribute,
    TermToBytesRefAttribute {
    private var bytes: ByteArray? = null

    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(
        BytesTermAttribute::class,
        TermToBytesRefAttribute::class,
    )

    override fun getBytesRef(): ByteArray? = bytes

    override fun setBytesRef(bytes: ByteArray?) {
        this.bytes = bytes
    }

    override fun clear() {
        bytes = null
    }

    override fun copyTo(target: AttributeImpl) {
        (target as BytesTermAttribute).setBytesRef(bytes?.copyOf())
    }

    override fun clone(): AttributeImpl = BytesTermAttributeImpl().also {
        it.bytes = bytes?.copyOf()
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(TermToBytesRefAttribute::class, "bytes", bytes)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BytesTermAttributeImpl) return false
        val a = bytes
        val b = other.bytes
        return if (a == null || b == null) a === b else a.contentEquals(b)
    }

    override fun hashCode(): Int = bytes?.contentHashCode() ?: 0
}

/**
 * Mutable character-buffer attribute holding the current token's text, matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.CharTermAttribute`.
 */
public interface CharTermAttribute : Attribute, CharSequence, Appendable {
    /** Copies [length] characters from [buffer] starting at [offset] into this term buffer. */
    public fun copyBuffer(buffer: CharArray, offset: Int, length: Int)

    /** Returns the backing character buffer; valid characters occupy `0 until length`. */
    public fun buffer(): CharArray

    /** Ensures the backing buffer has capacity at least [newSize] and returns it. */
    public fun resizeBuffer(newSize: Int): CharArray

    /** Sets the active character count in [buffer] to [length]. */
    public fun setLength(length: Int): CharTermAttribute

    /** Resets [length] to `0` and returns `this`. */
    public fun setEmpty(): CharTermAttribute

    override fun append(value: Char): CharTermAttribute

    override fun append(value: CharSequence?): CharTermAttribute

    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): CharTermAttribute

    /** Appends [s] (or `"null"` when [s] is `null`) and returns `this`. */
    public fun append(s: String?): CharTermAttribute

    /** Appends [sb] (or `"null"` when [sb] is `null`) and returns `this`. */
    public fun append(sb: StringBuilder?): CharTermAttribute

    /** Appends [termAtt] (or `"null"` when [termAtt] is `null`) and returns `this`. */
    public fun append(termAtt: CharTermAttribute?): CharTermAttribute
}

/**
 * Default implementation of [CharTermAttribute] and [TermToBytesRefAttribute], matching Apache
 * Lucene's `org.apache.lucene.analysis.tokenattributes.CharTermAttributeImpl`.
 */
public open class CharTermAttributeImpl :
    AttributeImpl(),
    CharTermAttribute,
    TermToBytesRefAttribute {
    private var termBuffer: CharArray = CharArray(MIN_BUFFER_SIZE)
    private var termLength: Int = 0

    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(
        CharTermAttribute::class,
        TermToBytesRefAttribute::class,
    )

    override val length: Int
        get() = termLength

    override fun get(index: Int): Char {
        if (index < 0 || index >= termLength) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $termLength")
        }
        return termBuffer[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        if (startIndex < 0 || endIndex < startIndex || endIndex > termLength) {
            throw IndexOutOfBoundsException("[$startIndex, $endIndex) out of bounds for length $termLength")
        }
        return termBuffer.concatToString(startIndex, endIndex)
    }

    override fun copyBuffer(buffer: CharArray, offset: Int, length: Int) {
        growTermBuffer(length)
        buffer.copyInto(termBuffer, destinationOffset = 0, startIndex = offset, endIndex = offset + length)
        termLength = length
    }

    override fun buffer(): CharArray = termBuffer

    override fun resizeBuffer(newSize: Int): CharArray {
        if (termBuffer.size < newSize) {
            val resized = CharArray(ArrayUtil.oversize(newSize, Char.SIZE_BYTES))
            termBuffer.copyInto(resized, destinationOffset = 0, startIndex = 0, endIndex = termBuffer.size)
            termBuffer = resized
        }
        return termBuffer
    }

    private fun growTermBuffer(newSize: Int) {
        if (termBuffer.size < newSize) {
            termBuffer = CharArray(ArrayUtil.oversize(newSize, Char.SIZE_BYTES))
        }
    }

    override fun setLength(length: Int): CharTermAttribute {
        if (length < 0 || length > termBuffer.size) {
            throw IllegalArgumentException(
                "length $length exceeds or falls below buffer capacity ${termBuffer.size}",
            )
        }
        termLength = length
        return this
    }

    override fun setEmpty(): CharTermAttribute {
        termLength = 0
        return this
    }

    override fun getBytesRef(): ByteArray = toString().encodeToByteArray()

    override fun append(value: Char): CharTermAttribute {
        resizeBuffer(termLength + 1)[termLength++] = value
        return this
    }

    override fun append(value: CharSequence?): CharTermAttribute {
        if (value == null) return appendNull()
        return append(value, 0, value.length)
    }

    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): CharTermAttribute {
        val csq = value ?: "null"
        if (startIndex < 0 || startIndex > endIndex || endIndex > csq.length) {
            throw IndexOutOfBoundsException("[$startIndex, $endIndex) out of bounds for length ${csq.length}")
        }
        val len = endIndex - startIndex
        if (len == 0) return this
        val buf = resizeBuffer(termLength + len)
        var dst = termLength
        for (i in startIndex until endIndex) {
            buf[dst++] = csq[i]
        }
        termLength += len
        return this
    }

    override fun append(s: String?): CharTermAttribute {
        if (s == null) return appendNull()
        val len = s.length
        if (len == 0) return this
        val buf = resizeBuffer(termLength + len)
        for (i in 0 until len) {
            buf[termLength + i] = s[i]
        }
        termLength += len
        return this
    }

    override fun append(sb: StringBuilder?): CharTermAttribute {
        if (sb == null) return appendNull()
        val len = sb.length
        if (len == 0) return this
        val buf = resizeBuffer(termLength + len)
        for (i in 0 until len) {
            buf[termLength + i] = sb[i]
        }
        termLength += len
        return this
    }

    override fun append(termAtt: CharTermAttribute?): CharTermAttribute {
        if (termAtt == null) return appendNull()
        val len = termAtt.length
        if (len == 0) return this
        val buf = resizeBuffer(termLength + len)
        termAtt.buffer().copyInto(buf, destinationOffset = termLength, startIndex = 0, endIndex = len)
        termLength += len
        return this
    }

    private fun appendNull(): CharTermAttribute {
        val buf = resizeBuffer(termLength + 4)
        buf[termLength++] = 'n'
        buf[termLength++] = 'u'
        buf[termLength++] = 'l'
        buf[termLength++] = 'l'
        return this
    }

    override fun clear() {
        termLength = 0
    }

    override fun clone(): CharTermAttributeImpl {
        val copy = CharTermAttributeImpl()
        copy.termBuffer = termBuffer.copyOf()
        copy.termLength = termLength
        return copy
    }

    override fun copyTo(target: AttributeImpl) {
        (target as CharTermAttribute).copyBuffer(termBuffer, 0, termLength)
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(CharTermAttribute::class, "term", toString())
        reflector.reflect(TermToBytesRefAttribute::class, "bytes", getBytesRef())
    }

    override fun toString(): String = termBuffer.concatToString(0, termLength)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CharTermAttributeImpl) return false
        if (termLength != other.termLength) return false
        for (i in 0 until termLength) {
            if (termBuffer[i] != other.termBuffer[i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var code = termLength
        code = code * 31 + charArrayHash(termBuffer, termLength)
        return code
    }

    private companion object {
        private const val MIN_BUFFER_SIZE: Int = 10

        private fun charArrayHash(chars: CharArray, length: Int): Int {
            var code = 0
            for (i in 0 until length) {
                code = code * 31 + chars[i].code
            }
            return code
        }
    }
}

/**
 * Integer bit-flags attribute per token, matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.FlagsAttribute`.
 */
public interface FlagsAttribute : Attribute {
    /** Returns the integer flags for the current token. */
    public fun getFlags(): Int

    /** Sets the integer flags for the current token. */
    public fun setFlags(flags: Int)
}

/**
 * Default implementation of [FlagsAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.FlagsAttributeImpl`.
 */
public open class FlagsAttributeImpl : AttributeImpl(), FlagsAttribute {
    private var flags: Int = 0

    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(FlagsAttribute::class)

    override fun getFlags(): Int = flags

    override fun setFlags(flags: Int) {
        this.flags = flags
    }

    override fun clear() {
        flags = 0
    }

    override fun clone(): AttributeImpl = FlagsAttributeImpl().also { it.flags = flags }

    override fun copyTo(target: AttributeImpl) {
        (target as FlagsAttribute).setFlags(flags)
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(FlagsAttribute::class, "flags", flags)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is FlagsAttributeImpl && flags == other.flags)

    override fun hashCode(): Int = flags
}

/**
 * Boolean marker preventing downstream stemmers from altering keyword tokens, matching Apache
 * Lucene's `org.apache.lucene.analysis.tokenattributes.KeywordAttribute`.
 */
public interface KeywordAttribute : Attribute {
    /** Returns `true` if the current token is marked as a keyword. */
    public fun isKeyword(): Boolean

    /** Marks or unmarks the current token as a keyword. */
    public fun setKeyword(isKeyword: Boolean)
}

/**
 * Default implementation of [KeywordAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.KeywordAttributeImpl`.
 */
public class KeywordAttributeImpl : AttributeImpl(), KeywordAttribute {
    private var keyword: Boolean = false

    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(KeywordAttribute::class)

    override fun isKeyword(): Boolean = keyword

    override fun setKeyword(isKeyword: Boolean) {
        keyword = isKeyword
    }

    override fun clear() {
        keyword = false
    }

    override fun clone(): AttributeImpl = KeywordAttributeImpl().also { it.keyword = keyword }

    override fun copyTo(target: AttributeImpl) {
        (target as KeywordAttribute).setKeyword(keyword)
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(KeywordAttribute::class, "keyword", keyword)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is KeywordAttributeImpl && keyword == other.keyword)

    override fun hashCode(): Int = if (keyword) 31 else 37
}

/**
 * Character start and end offsets for a token in the original input, matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.OffsetAttribute`.
 */
public interface OffsetAttribute : Attribute {
    /** Returns the starting character offset of this token. */
    public fun startOffset(): Int

    /** Sets the starting and ending character offsets of this token. */
    public fun setOffset(startOffset: Int, endOffset: Int)

    /** Returns the exclusive ending character offset of this token. */
    public fun endOffset(): Int
}

/**
 * Default implementation of [OffsetAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.OffsetAttributeImpl`.
 */
public open class OffsetAttributeImpl : AttributeImpl(), OffsetAttribute {
    private var startOffset: Int = 0
    private var endOffset: Int = 0

    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(OffsetAttribute::class)

    override fun startOffset(): Int = startOffset

    override fun endOffset(): Int = endOffset

    override fun setOffset(startOffset: Int, endOffset: Int) {
        require(startOffset >= 0 && endOffset >= startOffset) {
            "startOffset must be non-negative, and endOffset must be >= startOffset; got startOffset=$startOffset,endOffset=$endOffset"
        }
        this.startOffset = startOffset
        this.endOffset = endOffset
    }

    override fun clear() {
        startOffset = 0
        endOffset = 0
    }

    override fun clone(): AttributeImpl = OffsetAttributeImpl().also {
        it.startOffset = startOffset
        it.endOffset = endOffset
    }

    override fun copyTo(target: AttributeImpl) {
        (target as OffsetAttribute).setOffset(startOffset, endOffset)
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(OffsetAttribute::class, "startOffset", startOffset)
        reflector.reflect(OffsetAttribute::class, "endOffset", endOffset)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is OffsetAttributeImpl &&
                startOffset == other.startOffset &&
                endOffset == other.endOffset
            )

    override fun hashCode(): Int = 31 * startOffset + endOffset
}

/**
 * Arbitrary byte payload attached to a token, matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.PayloadAttribute`.
 */
public interface PayloadAttribute : Attribute {
    /** Returns this token's payload bytes, or `null` if none is attached. */
    public fun getPayload(): ByteArray?

    /** Sets this token's payload bytes. */
    public fun setPayload(payload: ByteArray?)
}

/**
 * Default implementation of [PayloadAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.PayloadAttributeImpl`.
 */
public open class PayloadAttributeImpl(
    private var payload: ByteArray? = null,
) : AttributeImpl(), PayloadAttribute {
    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(PayloadAttribute::class)

    override fun getPayload(): ByteArray? = payload

    override fun setPayload(payload: ByteArray?) {
        this.payload = payload
    }

    override fun clear() {
        payload = null
    }

    override fun clone(): PayloadAttributeImpl = PayloadAttributeImpl(payload?.copyOf())

    override fun copyTo(target: AttributeImpl) {
        (target as PayloadAttribute).setPayload(payload?.copyOf())
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(PayloadAttribute::class, "payload", payload)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PayloadAttributeImpl) return false
        val a = payload
        val b = other.payload
        return if (a == null || b == null) a === b else a.contentEquals(b)
    }

    override fun hashCode(): Int = payload?.contentHashCode() ?: 0
}

/**
 * Relative position increment from the previous token, matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute`.
 */
public interface PositionIncrementAttribute : Attribute {
    /** Sets the non-negative position increment relative to the preceding token. */
    public fun setPositionIncrement(positionIncrement: Int)

    /** Returns the position increment relative to the preceding token (defaults to `1`). */
    public fun getPositionIncrement(): Int
}

/**
 * Default implementation of [PositionIncrementAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.PositionIncrementAttributeImpl`.
 */
public open class PositionIncrementAttributeImpl : AttributeImpl(), PositionIncrementAttribute {
    private var positionIncrement: Int = 1

    override fun attributeInterfaces(): List<KClass<out Attribute>> =
        listOf(PositionIncrementAttribute::class)

    override fun setPositionIncrement(positionIncrement: Int) {
        require(positionIncrement >= 0) {
            "Position increment must be zero or greater (got $positionIncrement)"
        }
        this.positionIncrement = positionIncrement
    }

    override fun getPositionIncrement(): Int = positionIncrement

    override fun clear() {
        positionIncrement = 1
    }

    override fun end() {
        positionIncrement = 0
    }

    override fun clone(): AttributeImpl =
        PositionIncrementAttributeImpl().also { it.positionIncrement = positionIncrement }

    override fun copyTo(target: AttributeImpl) {
        (target as PositionIncrementAttribute).setPositionIncrement(positionIncrement)
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(PositionIncrementAttribute::class, "positionIncrement", positionIncrement)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is PositionIncrementAttributeImpl &&
                positionIncrement == other.positionIncrement
            )

    override fun hashCode(): Int = positionIncrement
}

/**
 * Number of positions spanned by the current graph token, matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute`.
 */
public interface PositionLengthAttribute : Attribute {
    /** Sets the positive number of positions spanned by this token. */
    public fun setPositionLength(positionLength: Int)

    /** Returns the number of positions spanned by this token (defaults to `1`). */
    public fun getPositionLength(): Int
}

/**
 * Default implementation of [PositionLengthAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.PositionLengthAttributeImpl`.
 */
public open class PositionLengthAttributeImpl : AttributeImpl(), PositionLengthAttribute {
    private var positionLength: Int = 1

    override fun attributeInterfaces(): List<KClass<out Attribute>> =
        listOf(PositionLengthAttribute::class)

    override fun setPositionLength(positionLength: Int) {
        require(positionLength >= 1) {
            "Position length must be 1 or greater: got $positionLength"
        }
        this.positionLength = positionLength
    }

    override fun getPositionLength(): Int = positionLength

    override fun clear() {
        positionLength = 1
    }

    override fun clone(): AttributeImpl =
        PositionLengthAttributeImpl().also { it.positionLength = positionLength }

    override fun copyTo(target: AttributeImpl) {
        (target as PositionLengthAttribute).setPositionLength(positionLength)
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(PositionLengthAttribute::class, "positionLength", positionLength)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is PositionLengthAttributeImpl &&
                positionLength == other.positionLength
            )

    override fun hashCode(): Int = positionLength
}

/**
 * Records the zero-based sentence index of the current token, matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.SentenceAttribute`.
 */
public interface SentenceAttribute : Attribute {
    /** Returns the current sentence index. */
    public fun getSentenceIndex(): Int

    /** Sets the current sentence index. */
    public fun setSentenceIndex(sentenceIndex: Int)
}

/**
 * Default implementation of [SentenceAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.SentenceAttributeImpl`.
 */
public open class SentenceAttributeImpl : AttributeImpl(), SentenceAttribute {
    private var index: Int = 0

    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(SentenceAttribute::class)

    override fun getSentenceIndex(): Int = index

    override fun setSentenceIndex(sentenceIndex: Int) {
        index = sentenceIndex
    }

    override fun clear() {
        index = 0
    }

    override fun clone(): AttributeImpl = SentenceAttributeImpl().also { it.index = index }

    override fun copyTo(target: AttributeImpl) {
        (target as SentenceAttribute).setSentenceIndex(index)
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(SentenceAttribute::class, "sentences", index)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is SentenceAttributeImpl && index == other.index)

    override fun hashCode(): Int = index
}

/**
 * Custom per-token term frequency contributed during indexing, matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.TermFrequencyAttribute`.
 */
public interface TermFrequencyAttribute : Attribute {
    /** Sets the positive term frequency contributed by this token. */
    public fun setTermFrequency(termFrequency: Int)

    /** Returns the term frequency contributed by this token (defaults to `1`). */
    public fun getTermFrequency(): Int
}

/**
 * Default implementation of [TermFrequencyAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.TermFrequencyAttributeImpl`.
 */
public open class TermFrequencyAttributeImpl : AttributeImpl(), TermFrequencyAttribute {
    private var termFrequency: Int = 1

    override fun attributeInterfaces(): List<KClass<out Attribute>> =
        listOf(TermFrequencyAttribute::class)

    override fun setTermFrequency(termFrequency: Int) {
        require(termFrequency >= 1) { "Term frequency must be 1 or greater; got $termFrequency" }
        this.termFrequency = termFrequency
    }

    override fun getTermFrequency(): Int = termFrequency

    override fun clear() {
        termFrequency = 1
    }

    override fun end() {
        termFrequency = 1
    }

    override fun clone(): AttributeImpl =
        TermFrequencyAttributeImpl().also { it.termFrequency = termFrequency }

    override fun copyTo(target: AttributeImpl) {
        (target as TermFrequencyAttribute).setTermFrequency(termFrequency)
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(TermFrequencyAttribute::class, "termFrequency", termFrequency)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is TermFrequencyAttributeImpl &&
                termFrequency == other.termFrequency
            )

    override fun hashCode(): Int = termFrequency
}

/**
 * Lexical type string assigned to a token (defaulting to [DEFAULT_TYPE]), matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.TypeAttribute`.
 */
public interface TypeAttribute : Attribute {
    /** Returns the token's lexical type. */
    public fun type(): String

    /** Sets the token's lexical type. */
    public fun setType(type: String)

    public companion object {
        /** Default lexical type (`"word"`). */
        public const val DEFAULT_TYPE: String = "word"
    }
}

/**
 * Default implementation of [TypeAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.tokenattributes.TypeAttributeImpl`.
 */
public open class TypeAttributeImpl(
    private var type: String = TypeAttribute.DEFAULT_TYPE,
) : AttributeImpl(), TypeAttribute {
    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(TypeAttribute::class)

    override fun type(): String = type

    override fun setType(type: String) {
        this.type = type
    }

    override fun clear() {
        type = TypeAttribute.DEFAULT_TYPE
    }

    override fun clone(): AttributeImpl = TypeAttributeImpl(type)

    override fun copyTo(target: AttributeImpl) {
        (target as TypeAttribute).setType(type)
    }

    override fun reflectWith(reflector: AttributeReflector) {
        reflector.reflect(TypeAttribute::class, "type", type)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is TypeAttributeImpl && type == other.type)

    override fun hashCode(): Int = type.hashCode()
}

/**
 * Combined implementation of Lucene's core token attributes ([CharTermAttribute],
 * [TermToBytesRefAttribute], [TypeAttribute], [PositionIncrementAttribute],
 * [PositionLengthAttribute], [OffsetAttribute], and [TermFrequencyAttribute]), matching Apache
 * Lucene's `org.apache.lucene.analysis.tokenattributes.PackedTokenAttributeImpl`.
 */
public open class PackedTokenAttributeImpl :
    CharTermAttributeImpl(),
    TypeAttribute,
    PositionIncrementAttribute,
    PositionLengthAttribute,
    OffsetAttribute,
    TermFrequencyAttribute {
    private var startOffset: Int = 0
    private var endOffset: Int = 0
    private var type: String = TypeAttribute.DEFAULT_TYPE
    private var positionIncrement: Int = 1
    private var positionLength: Int = 1
    private var termFrequency: Int = 1

    override fun attributeInterfaces(): List<KClass<out Attribute>> = listOf(
        CharTermAttribute::class,
        TermToBytesRefAttribute::class,
        TypeAttribute::class,
        PositionIncrementAttribute::class,
        PositionLengthAttribute::class,
        OffsetAttribute::class,
        TermFrequencyAttribute::class,
    )

    override fun setPositionIncrement(positionIncrement: Int) {
        require(positionIncrement >= 0) { "Increment must be zero or greater: $positionIncrement" }
        this.positionIncrement = positionIncrement
    }

    override fun getPositionIncrement(): Int = positionIncrement

    override fun setPositionLength(positionLength: Int) {
        require(positionLength >= 1) {
            "Position length must be 1 or greater: got $positionLength"
        }
        this.positionLength = positionLength
    }

    override fun getPositionLength(): Int = positionLength

    final override fun startOffset(): Int = startOffset

    final override fun endOffset(): Int = endOffset

    override fun setOffset(startOffset: Int, endOffset: Int) {
        require(startOffset >= 0 && endOffset >= startOffset) {
            "startOffset must be non-negative, and endOffset must be >= startOffset; got startOffset=$startOffset,endOffset=$endOffset"
        }
        this.startOffset = startOffset
        this.endOffset = endOffset
    }

    final override fun type(): String = type

    final override fun setType(type: String) {
        this.type = type
    }

    final override fun setTermFrequency(termFrequency: Int) {
        require(termFrequency >= 1) { "Term frequency must be 1 or greater; got $termFrequency" }
        this.termFrequency = termFrequency
    }

    final override fun getTermFrequency(): Int = termFrequency

    override fun clear() {
        super.clear()
        positionIncrement = 1
        positionLength = 1
        termFrequency = 1
        startOffset = 0
        endOffset = 0
        type = TypeAttribute.DEFAULT_TYPE
    }

    override fun end() {
        super.end()
        positionIncrement = 0
    }

    override fun clone(): PackedTokenAttributeImpl {
        val copy = PackedTokenAttributeImpl()
        copy.copyBuffer(buffer(), 0, length)
        copy.startOffset = startOffset
        copy.endOffset = endOffset
        copy.type = type
        copy.positionIncrement = positionIncrement
        copy.positionLength = positionLength
        copy.termFrequency = termFrequency
        return copy
    }

    override fun copyTo(target: AttributeImpl) {
        if (target is PackedTokenAttributeImpl) {
            target.copyBuffer(buffer(), 0, length)
            target.positionIncrement = positionIncrement
            target.positionLength = positionLength
            target.startOffset = startOffset
            target.endOffset = endOffset
            target.type = type
            target.termFrequency = termFrequency
        } else {
            super.copyTo(target)
            (target as? TypeAttribute)?.setType(type)
            (target as? PositionIncrementAttribute)?.setPositionIncrement(positionIncrement)
            (target as? PositionLengthAttribute)?.setPositionLength(positionLength)
            (target as? OffsetAttribute)?.setOffset(startOffset, endOffset)
            (target as? TermFrequencyAttribute)?.setTermFrequency(termFrequency)
        }
    }

    override fun reflectWith(reflector: AttributeReflector) {
        super.reflectWith(reflector)
        reflector.reflect(OffsetAttribute::class, "startOffset", startOffset)
        reflector.reflect(OffsetAttribute::class, "endOffset", endOffset)
        reflector.reflect(PositionIncrementAttribute::class, "positionIncrement", positionIncrement)
        reflector.reflect(PositionLengthAttribute::class, "positionLength", positionLength)
        reflector.reflect(TypeAttribute::class, "type", type)
        reflector.reflect(TermFrequencyAttribute::class, "termFrequency", termFrequency)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PackedTokenAttributeImpl) return false
        return super.equals(other) &&
            endOffset == other.endOffset &&
            positionIncrement == other.positionIncrement &&
            positionLength == other.positionLength &&
            startOffset == other.startOffset &&
            termFrequency == other.termFrequency &&
            type == other.type
    }

    override fun hashCode(): Int {
        var code = super.hashCode()
        code = 31 * code + startOffset
        code = 31 * code + endOffset
        code = 31 * code + positionIncrement
        code = 31 * code + positionLength
        code = 31 * code + type.hashCode()
        code = 31 * code + termFrequency
        return code
    }
}
