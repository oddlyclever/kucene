package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.AttributeFactory
import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.PositionIncrementAttribute
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.Tokenizer
import com.oddlyclever.kucene.TypeAttribute
import com.oddlyclever.kucene.charCount
import com.oddlyclever.kucene.codePointAt
import kotlin.reflect.KClass

/**
 * Pure-Kotlin UAX#29 scanner backing [StandardTokenizer], exposing JFlex-compatible cursor and
 * token-type APIs matching Apache Lucene's `org.apache.lucene.analysis.standard.StandardTokenizerImpl`.
 */
public class StandardTokenizerImpl(
    input: String = "",
) {
    private val scanner = Uax29StandardTokenizer()
    private var text: String = input
    private var cursor: Int = 0
    private var tokenStart: Int = 0
    private var tokenEnd: Int = 0
    private var state: Int = YYINITIAL
    private var bufferSize: Int = StandardTokenizer.DEFAULT_MAX_TOKEN_LENGTH
    private var atEof: Boolean = false

    /** Sets the maximum token buffer size used to split overly long tokens. */
    public fun setBufferSize(numChars: Int) {
        require(numChars > 0) { "bufferSize must be positive, got $numChars" }
        bufferSize = numChars
    }

    /** Resets the scanner to read from [input]. */
    public fun yyreset(input: String) {
        text = input
        cursor = 0
        tokenStart = 0
        tokenEnd = 0
        state = YYINITIAL
        atEof = false
    }

    /** Closes the scanner and marks it at EOF. */
    public fun yyclose() {
        text = ""
        cursor = 0
        tokenStart = 0
        tokenEnd = 0
        atEof = true
    }

    /** Returns `true` iff the scanner has reached end-of-input. */
    public fun yyatEOF(): Boolean = atEof

    /** Returns the current lexical state constant. */
    public fun yystate(): Int = state

    /** Enters lexical state [newState]. */
    public fun yybegin(newState: Int) {
        state = newState
    }

    /** Returns the starting UTF-16 character index of the most recently matched token. */
    public fun yychar(): Int = tokenStart

    /** Returns the UTF-16 length of the most recently matched token. */
    public fun yylength(): Int = tokenEnd - tokenStart

    /** Returns the text of the most recently matched token. */
    public fun yytext(): String = text.substring(tokenStart, tokenEnd)

    /** Returns the character at [pos] within the most recently matched token. */
    public fun yycharat(pos: Int): Char = text[tokenStart + pos]

    /** Copies the current matched token into [t]. */
    public fun getText(t: CharTermAttribute) {
        val len = tokenEnd - tokenStart
        val buf = t.resizeBuffer(len)
        for (i in 0 until len) {
            buf[i] = text[tokenStart + i]
        }
        t.setLength(len)
    }

    /** Pushes [number] characters back into the input stream from the end of the current match. */
    public fun yypushback(number: Int) {
        require(number in 0..yylength()) { "pushback count $number out of range [0, ${yylength()}]" }
        tokenEnd -= number
        cursor = tokenEnd
    }

    /**
     * Advances to the next token and returns its integer type constant (or [YYEOF] on
     * end-of-input).
     */
    public fun getNextToken(): Int {
        val n = text.length
        while (cursor < n) {
            val packed = scanner.scanNextTypedMatch(text, cursor)
            if (packed != 0L) {
                val fullEnd = (packed ushr 32).toInt()
                val tokenType = (packed and 0xFFFF_FFFFL).toInt()
                tokenStart = cursor
                val cappedEnd = if (fullEnd - cursor > bufferSize) cursor + bufferSize else fullEnd
                tokenEnd = cappedEnd
                cursor = cappedEnd
                return tokenType
            }
            val cp = codePointAt(text, cursor)
            cursor += charCount(cp)
        }
        tokenStart = n
        tokenEnd = n
        atEof = true
        return YYEOF
    }

    public companion object {
        /** End-of-file return code. */
        public const val YYEOF: Int = -1

        /** Initial lexical state. */
        public const val YYINITIAL: Int = 0

        /** Alpha-numeric token type (`StandardTokenizer.ALPHANUM`). */
        public const val WORD_TYPE: Int = 0

        /** Numeric token type (`StandardTokenizer.NUM`). */
        public const val NUMERIC_TYPE: Int = 1

        /** Southeast Asian complex-context token type (`StandardTokenizer.SOUTHEAST_ASIAN`). */
        public const val SOUTH_EAST_ASIAN_TYPE: Int = 2

        /** CJK Ideographic token type (`StandardTokenizer.IDEOGRAPHIC`). */
        public const val IDEOGRAPHIC_TYPE: Int = 3

        /** Hiragana token type (`StandardTokenizer.HIRAGANA`). */
        public const val HIRAGANA_TYPE: Int = 4

        /** Katakana token type (`StandardTokenizer.KATAKANA`). */
        public const val KATAKANA_TYPE: Int = 5

        /** Hangul token type (`StandardTokenizer.HANGUL`). */
        public const val HANGUL_TYPE: Int = 6

        /** Emoji token type (`StandardTokenizer.EMOJI`). */
        public const val EMOJI_TYPE: Int = 7
    }
}

/**
 * UAX#29 word-boundary tokenizer implementing Lucene's [Tokenizer] contract and typed token
 * attributes, matching Apache Lucene's `org.apache.lucene.analysis.standard.StandardTokenizer`.
 */
public class StandardTokenizer : Tokenizer, Analyzer {
    private val scanner: StandardTokenizerImpl = StandardTokenizerImpl()
    private var skippedPositions: Int = 0
    private var maxTokenLength: Int = DEFAULT_MAX_TOKEN_LENGTH

    private val termAtt: CharTermAttribute = addAttribute(CharTermAttribute::class)
    private val offsetAtt: OffsetAttribute = addAttribute(OffsetAttribute::class)
    private val posIncrAtt: PositionIncrementAttribute = addAttribute(PositionIncrementAttribute::class)
    private val typeAtt: TypeAttribute = addAttribute(TypeAttribute::class)

    /** Creates a [StandardTokenizer] using default settings. */
    public constructor() : super() {
        scanner.setBufferSize(maxTokenLength)
    }

    /** Creates a [StandardTokenizer] using the supplied [factory]. */
    public constructor(factory: AttributeFactory) : super(factory) {
        scanner.setBufferSize(maxTokenLength)
    }

    /** Creates a [StandardTokenizer] configured with [maxTokenLength] and [factory]. */
    public constructor(
        maxTokenLength: Int = DEFAULT_MAX_TOKEN_LENGTH,
        factory: AttributeFactory = DEFAULT_TOKEN_ATTRIBUTE_FACTORY,
    ) : super(factory) {
        setMaxTokenLength(maxTokenLength)
    }

    /** Sets the maximum allowed token UTF-16 length in `[1, MAX_TOKEN_LENGTH_LIMIT]`. */
    public fun setMaxTokenLength(length: Int) {
        require(length >= 1) { "maxTokenLength must be greater than zero" }
        require(length <= MAX_TOKEN_LENGTH_LIMIT) {
            "maxTokenLength may not exceed $MAX_TOKEN_LENGTH_LIMIT"
        }
        maxTokenLength = length
        scanner.setBufferSize(length)
    }

    /** Returns the current maximum token UTF-16 length. */
    public fun getMaxTokenLength(): Int = maxTokenLength

    override fun incrementToken(): Boolean {
        clearAttributes()
        skippedPositions = 0
        while (true) {
            val tokenType = scanner.getNextToken()
            if (tokenType == StandardTokenizerImpl.YYEOF) {
                return false
            }
            if (scanner.yylength() <= maxTokenLength) {
                posIncrAtt.setPositionIncrement(skippedPositions + 1)
                scanner.getText(termAtt)
                val start = scanner.yychar()
                offsetAtt.setOffset(correctOffset(start), correctOffset(start + termAtt.length))
                typeAtt.setType(TOKEN_TYPES[tokenType])
                return true
            } else {
                skippedPositions++
            }
        }
    }

    override fun end() {
        super.end()
        val finalOffset = correctOffset(scanner.yychar() + scanner.yylength())
        offsetAtt.setOffset(finalOffset, finalOffset)
        posIncrAtt.setPositionIncrement(posIncrAtt.getPositionIncrement() + skippedPositions)
    }

    override fun close() {
        super.close()
        scanner.yyreset(input)
    }

    override fun reset() {
        super.reset()
        scanner.yyreset(input)
        skippedPositions = 0
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        setReader(text)
        return drainToTokens()
    }

    public companion object {
        /** Alpha/numeric token type index (`0`). */
        public const val ALPHANUM: Int = 0

        /** Numeric token type index (`1`). */
        public const val NUM: Int = 1

        /** Southeast Asian token type index (`2`). */
        public const val SOUTHEAST_ASIAN: Int = 2

        /** Ideographic token type index (`3`). */
        public const val IDEOGRAPHIC: Int = 3

        /** Hiragana token type index (`4`). */
        public const val HIRAGANA: Int = 4

        /** Katakana token type index (`5`). */
        public const val KATAKANA: Int = 5

        /** Hangul token type index (`6`). */
        public const val HANGUL: Int = 6

        /** Emoji token type index (`7`). */
        public const val EMOJI: Int = 7

        /** Token type strings indexed by the type constants above. */
        public val TOKEN_TYPES: Array<String> = arrayOf(
            "<ALPHANUM>",
            "<NUM>",
            "<SOUTHEAST_ASIAN>",
            "<IDEOGRAPHIC>",
            "<HIRAGANA>",
            "<KATAKANA>",
            "<HANGUL>",
            "<EMOJI>",
        )

        /** Absolute maximum token length limit (`1048576`). */
        public const val MAX_TOKEN_LENGTH_LIMIT: Int = 1024 * 1024

        /** Default maximum token length (`255`). */
        public const val DEFAULT_MAX_TOKEN_LENGTH: Int = Uax29StandardTokenizer.DEFAULT_MAX_TOKEN_LENGTH
    }
}

/**
 * Factory creating [StandardTokenizer] instances from SPI parameter maps, matching Apache Lucene's
 * `org.apache.lucene.analysis.standard.StandardTokenizerFactory`.
 */
public open class StandardTokenizerFactory(
    args: Map<String, String> = emptyMap(),
) : TokenizerFactory(args) {
    private val maxTokenLength: Int = getInt("maxTokenLength", StandardTokenizer.DEFAULT_MAX_TOKEN_LENGTH)

    init {
        ensureNoUnknownArgs()
    }

    override fun create(): StandardTokenizer = StandardTokenizer(maxTokenLength = maxTokenLength)

    /** Creates a [StandardTokenizer] configured with [factory]. */
    public fun create(factory: AttributeFactory): StandardTokenizer =
        StandardTokenizer(maxTokenLength = maxTokenLength, factory = factory)

    public companion object {
        /** SPI name (`"standard"`). */
        public const val NAME: String = "standard"
    }
}

/**
 * Abstract base analyzer holding an unmodifiable stopword [CharArraySet], matching Apache
 * Lucene's `org.apache.lucene.analysis.StopwordAnalyzerBase`.
 */
public abstract class StopwordAnalyzerBase protected constructor(
    stopwords: CharArraySet = CharArraySet.EMPTY_SET,
) : Analyzer {
    /** Immutable stopword set copied from the constructor argument. */
    protected val stopwords: CharArraySet = CharArraySet.unmodifiableSet(CharArraySet.copy(stopwords))

    /** Returns this analyzer's immutable stopword [CharArraySet]. */
    public fun getStopwordSet(): CharArraySet = stopwords

    public companion object {
        /**
         * Loads a line-delimited stopword set from [text] (optionally ignoring lines starting with
         * [comment]), matching Lucene's `StopwordAnalyzerBase.loadStopwordSet`.
         */
        public fun loadStopwordSet(text: String, comment: String? = null): CharArraySet {
            val words = if (comment == null) {
                WordlistLoader.getWordSet(text)
            } else {
                WordlistLoader.getWordSet(text, comment)
            }
            return CharArraySet(words, ignoreCase = false)
        }
    }
}

/**
 * Pure-Kotlin registry loading [AbstractAnalysisFactory] implementations by case-insensitive SPI
 * name, matching Apache Lucene's `org.apache.lucene.analysis.AnalysisSPILoader`.
 */
public class AnalysisSPILoader<S : AbstractAnalysisFactory>(
    /** Service base class managed by this loader. */
    public val serviceClass: KClass<S>,
    initialRegistrations: Map<String, FactoryRegistration<S>> = emptyMap(),
) {
    /** Descriptor binding an SPI [name], [factoryClass], and factory [constructor]. */
    public class FactoryRegistration<out S : AbstractAnalysisFactory>(
        public val name: String,
        public val factoryClass: KClass<out S>,
        public val constructor: (Map<String, String>) -> S,
    )

    private val services: LinkedHashMap<String, FactoryRegistration<S>> = LinkedHashMap()
    private val namesByClass: LinkedHashMap<KClass<out S>, String> = LinkedHashMap()

    init {
        for ((key, reg) in initialRegistrations) {
            register(key, reg.factoryClass, reg.constructor)
        }
    }

    /** Registers [factoryClass] under [name] (normalized case-insensitively to lowercase). */
    public fun register(
        name: String,
        factoryClass: KClass<out S>,
        constructor: (Map<String, String>) -> S,
    ) {
        val normalized = normalizeName(name)
        services[normalized] = FactoryRegistration(normalized, factoryClass, constructor)
        namesByClass[factoryClass] = name
    }

    /** Atomically replaces all registered services with [registrations]. */
    public fun reload(registrations: Map<String, FactoryRegistration<S>>) {
        services.clear()
        namesByClass.clear()
        for ((key, reg) in registrations) {
            register(key, reg.factoryClass, reg.constructor)
        }
    }

    /** Returns the canonical SPI name registered for [serviceClass]. */
    public fun findSPIName(serviceClass: KClass<out S>): String =
        namesByClass[serviceClass]
            ?: throw IllegalStateException("No SPI NAME registered for ${serviceClass.simpleName}")

    /** Instantiates the factory registered under [name] using [args]. */
    public fun newInstance(name: String, args: Map<String, String> = emptyMap()): S {
        val reg = lookupRegistration(name)
        return reg.constructor(args)
    }

    /** Returns the [KClass] registered under [name]. */
    public fun lookupClass(name: String): KClass<out S> = lookupRegistration(name).factoryClass

    /** Returns an immutable set of registered lowercase SPI names. */
    public fun availableServices(): Set<String> = services.keys.toSet()

    private fun lookupRegistration(name: String): FactoryRegistration<S> {
        val key = name.lowercase()
        return services[key]
            ?: throw IllegalArgumentException(
                "An SPI class of type ${serviceClass.simpleName} with name '$name' does not exist. " +
                    "You need to register the corresponding factory implementation. " +
                    "supported: ${availableServices()}",
            )
    }

    private fun normalizeName(name: String): String {
        val normalized = name.lowercase()
        require(normalized.isNotEmpty()) { "SPI name must not be empty" }
        require(normalized.all { it in 'a'..'z' || it in '0'..'9' }) {
            "Invalid SPI name '$name': must contain only ASCII letters and digits"
        }
        return normalized
    }

    public companion object {
        /** Looks up the canonical SPI name for [factoryClass] inside [knownNames]. */
        public fun lookupSPIName(
            factoryClass: KClass<out AbstractAnalysisFactory>,
            knownNames: Map<KClass<out AbstractAnalysisFactory>, String>,
        ): String = knownNames[factoryClass]
            ?: throw IllegalStateException(
                "No SPI NAME registered for ${factoryClass.simpleName}",
            )

        /** Invokes [constructor] with [args] to instantiate a factory class. */
        public fun <T : AbstractAnalysisFactory> newFactoryClassInstance(
            factoryClass: KClass<T>,
            args: Map<String, String> = emptyMap(),
            constructor: (Map<String, String>) -> T,
        ): T = constructor(args)
    }
}
