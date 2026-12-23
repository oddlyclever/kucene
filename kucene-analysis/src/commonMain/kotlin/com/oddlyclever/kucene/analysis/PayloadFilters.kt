package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Enriches a [Token] with Lucene token-stream attributes beyond term text and position:
 * [type] (`TypeAttribute`), [flags] (`FlagsAttribute`), [keyword] (`KeywordAttribute`),
 * [payload] (`PayloadAttribute`), and [termFrequency] (`TermFrequencyAttribute`).
 */
public class AttributedToken(
    public val token: Token,
    public val type: String = DEFAULT_TYPE,
    public val flags: Int = 0,
    public val keyword: Boolean = false,
    public val payload: ByteArray? = null,
    public val termFrequency: Int = 1,
    public val boost: Float = 1f,
) {
    init {
        require(termFrequency >= 1) { "termFrequency must be >= 1, got $termFrequency" }
    }

    /** Returns a copy of this [AttributedToken] with any overridden fields. */
    public fun copy(
        token: Token = this.token,
        type: String = this.type,
        flags: Int = this.flags,
        keyword: Boolean = this.keyword,
        payload: ByteArray? = this.payload,
        termFrequency: Int = this.termFrequency,
        boost: Float = this.boost,
    ): AttributedToken = AttributedToken(
        token = token,
        type = type,
        flags = flags,
        keyword = keyword,
        payload = payload,
        termFrequency = termFrequency,
        boost = boost,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AttributedToken) return false
        return token == other.token &&
            type == other.type &&
            flags == other.flags &&
            keyword == other.keyword &&
            termFrequency == other.termFrequency &&
            boost == other.boost &&
            ((payload == null && other.payload == null) ||
                (payload != null && other.payload != null && payload.contentEquals(other.payload)))
    }

    override fun hashCode(): Int {
        var result = token.hashCode()
        result = 31 * result + type.hashCode()
        result = 31 * result + flags
        result = 31 * result + keyword.hashCode()
        result = 31 * result + (payload?.contentHashCode() ?: 0)
        result = 31 * result + termFrequency
        result = 31 * result + boost.hashCode()
        return result
    }

    override fun toString(): String =
        "AttributedToken(token=$token, type=$type, flags=$flags, keyword=$keyword, tf=$termFrequency, boost=$boost)"

    public companion object {
        /** Default token type matching Apache Lucene's `TypeAttribute.DEFAULT_TYPE`. */
        public const val DEFAULT_TYPE: String = "word"
    }
}

/** Wraps a [Token] in an [AttributedToken] with the specified [type]. */
public fun Token.toAttributed(type: String = AttributedToken.DEFAULT_TYPE): AttributedToken =
    AttributedToken(token = this, type = type)

/** Wraps a [TypedToken] in an [AttributedToken], preserving its lexical [TypedToken.type]. */
public fun TypedToken.toAttributed(): AttributedToken =
    AttributedToken(token = token, type = type)

/**
 * Post-processes a stream of [AttributedToken]s.
 */
public fun interface AttributedTokenFilter {
    /** Transforms [tokens] and returns the resulting attributed token list. */
    public fun filter(tokens: List<AttributedToken>): List<AttributedToken>
}

/**
 * Adapts a plain [TokenFilter] to run over [AttributedToken] streams.
 *
 * When [respectKeyword] is `true`, tokens whose [AttributedToken.keyword] flag is `true` bypass
 * this filter unchanged (preserving relative positions), matching how Lucene stemmers honor
 * `KeywordAttribute`.
 */
public fun TokenFilter.asAttributed(respectKeyword: Boolean = false): AttributedTokenFilter =
    AttributedTokenFilter { tokens ->
        if (tokens.isEmpty()) return@AttributedTokenFilter emptyList()
        val delegate = this
        val out = ArrayList<AttributedToken>(tokens.size)
        var posShift = 0
        var i = 0
        while (i < tokens.size) {
            val current = tokens[i]
            if (respectKeyword && current.keyword) {
                val shiftedTok = if (posShift == 0) {
                    current.token
                } else {
                    current.token.copy(position = current.token.position + posShift)
                }
                out.add(current.copy(token = shiftedTok))
                i++
                continue
            }

            var j = i + 1
            while (j < tokens.size && !(respectKeyword && tokens[j].keyword)) {
                j++
            }
            val slice = tokens.subList(i, j)
            val basePos = slice[0].token.position
            val origSpan = slice.last().token.position - basePos
            val rebased = slice.map { it.token.copy(position = it.token.position - basePos) }
            val filtered = delegate.filter(rebased)
            if (filtered.isNotEmpty()) {
                var maxFilteredPos = 0
                if (filtered.size == slice.size) {
                    for (k in filtered.indices) {
                        val ft = filtered[k]
                        if (ft.position > maxFilteredPos) maxFilteredPos = ft.position
                        out.add(slice[k].copy(token = ft.copy(position = ft.position + basePos + posShift)))
                    }
                } else {
                    val byRelPos = HashMap<Int, AttributedToken>(slice.size)
                    for (attr in slice) {
                        val relPos = attr.token.position - basePos
                        if (!byRelPos.containsKey(relPos)) {
                            byRelPos[relPos] = attr
                        }
                    }
                    for (ft in filtered) {
                        if (ft.position > maxFilteredPos) maxFilteredPos = ft.position
                        val template = byRelPos[ft.position]
                        val shifted = ft.copy(position = ft.position + basePos + posShift)
                        out.add(template?.copy(token = shifted) ?: AttributedToken(token = shifted))
                    }
                }
                if (maxFilteredPos > origSpan) {
                    posShift += (maxFilteredPos - origSpan)
                }
            }
            i = j
        }
        out
    }

/**
 * Big-endian binary payload encoding/decoding utilities matching Apache Lucene's `PayloadHelper`.
 */
public object PayloadHelper {
    /** Encodes [payload] as 4 big-endian IEEE-754 bytes. */
    public fun encodeFloat(payload: Float): ByteArray = encodeFloat(payload, ByteArray(4), 0)

    /** Encodes [payload] into [data] starting at [offset], returning [data]. */
    public fun encodeFloat(payload: Float, data: ByteArray, offset: Int): ByteArray =
        encodeInt(payload.toRawBits(), data, offset)

    /** Encodes [payload] as 4 big-endian bytes. */
    public fun encodeInt(payload: Int): ByteArray = encodeInt(payload, ByteArray(4), 0)

    /** Encodes [payload] into [data] starting at [offset], returning [data]. */
    public fun encodeInt(payload: Int, data: ByteArray, offset: Int): ByteArray {
        data[offset] = (payload ushr 24).toByte()
        data[offset + 1] = (payload ushr 16).toByte()
        data[offset + 2] = (payload ushr 8).toByte()
        data[offset + 3] = payload.toByte()
        return data
    }

    /** Decodes 4 big-endian bytes from [bytes] starting at [offset] as an IEEE-754 [Float]. */
    public fun decodeFloat(bytes: ByteArray, offset: Int = 0): Float =
        Float.fromBits(decodeInt(bytes, offset))

    /** Decodes 4 big-endian bytes from [bytes] starting at [offset] as an [Int]. */
    public fun decodeInt(bytes: ByteArray, offset: Int = 0): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
}

/**
 * Encodes textual payload substrings into binary payloads, matching Apache Lucene's
 * `PayloadEncoder`.
 */
public fun interface PayloadEncoder {
    /** Encodes [text] into payload bytes. */
    public fun encode(text: String): ByteArray
}

/** Encodes numeric strings as 4-byte big-endian floats, matching Lucene's `FloatEncoder`. */
public object FloatEncoder : AbstractEncoder() {
    override fun encode(text: String): ByteArray = PayloadHelper.encodeFloat(text.toFloat())
}

/** Encodes integer strings as 4-byte big-endian ints, matching Lucene's `IntegerEncoder`. */
public object IntegerEncoder : AbstractEncoder() {
    override fun encode(text: String): ByteArray = PayloadHelper.encodeInt(text.toInt())
}

/** Encodes payload text as UTF-8 bytes without conversion, matching Lucene's `IdentityEncoder`. */
public object IdentityEncoder : AbstractEncoder() {
    override fun encode(text: String): ByteArray = text.encodeToByteArray()
}

/**
 * Splits tokens containing [delimiter] into the term prefix before [delimiter] and an encoded
 * payload after [delimiter], matching Apache Lucene's `DelimitedPayloadTokenFilter`.
 */
public class DelimitedPayloadTokenFilter(
    public val delimiter: Char = DEFAULT_DELIMITER,
    public val encoder: PayloadEncoder = IdentityEncoder,
) : AttributedTokenFilter {
    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> = tokens.map { attr ->
        val term = attr.token.term
        val delimIdx = term.indexOf(delimiter)
        if (delimIdx < 0) {
            if (attr.payload == null) attr else attr.copy(payload = null)
        } else {
            val cleanTerm = term.substring(0, delimIdx)
            val encoded = encoder.encode(term.substring(delimIdx + 1))
            attr.copy(
                token = attr.token.copy(term = cleanTerm),
                payload = encoded,
            )
        }
    }

    public companion object {
        /** Default payload delimiter (`'|'`). */
        public const val DEFAULT_DELIMITER: Char = '|'
    }
}

/**
 * Assigns a fixed encoded float [payload] to every token whose [AttributedToken.type] matches
 * [typeMatch], matching Apache Lucene's `NumericPayloadTokenFilter`.
 */
public class NumericPayloadTokenFilter(
    public val payload: Float,
    public val typeMatch: String,
) : AttributedTokenFilter {
    private val encoded: ByteArray = PayloadHelper.encodeFloat(payload)

    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> = tokens.map { attr ->
        if (attr.type == typeMatch) attr.copy(payload = encoded.copyOf()) else attr
    }
}

/**
 * Encodes each token's `(startOffset, endOffset)` pair into an 8-byte big-endian payload, matching
 * Apache Lucene's `TokenOffsetPayloadTokenFilter`.
 */
public object TokenOffsetPayloadTokenFilter : AttributedTokenFilter {
    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> = tokens.map { attr ->
        val data = ByteArray(8)
        PayloadHelper.encodeInt(attr.token.startOffset, data, 0)
        PayloadHelper.encodeInt(attr.token.endOffset, data, 4)
        attr.copy(payload = data)
    }
}

/**
 * Encodes each non-empty [AttributedToken.type] as UTF-8 payload bytes, matching Apache Lucene's
 * `TypeAsPayloadTokenFilter`.
 */
public object TypeAsPayloadTokenFilter : AttributedTokenFilter {
    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> = tokens.map { attr ->
        if (attr.type.isNotEmpty()) attr.copy(payload = attr.type.encodeToByteArray()) else attr
    }
}
