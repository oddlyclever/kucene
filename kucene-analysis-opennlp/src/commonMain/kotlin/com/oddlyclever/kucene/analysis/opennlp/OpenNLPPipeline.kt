package com.oddlyclever.kucene.analysis.opennlp

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.AttributeFactory
import com.oddlyclever.kucene.AttributeSource
import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.KeywordAttribute
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.PayloadAttribute
import com.oddlyclever.kucene.PositionIncrementAttribute
import com.oddlyclever.kucene.SentenceAttribute
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.TokenStream
import com.oddlyclever.kucene.Tokenizer
import com.oddlyclever.kucene.TypeAttribute
import com.oddlyclever.kucene.analysis.TokenFilter
import com.oddlyclever.kucene.analysis.TokenFilterFactory
import com.oddlyclever.kucene.analysis.TokenizerFactory
import com.oddlyclever.kucene.analysis.opennlp.model.Span
import com.oddlyclever.kucene.analysis.opennlp.tools.NLPChunkerOp
import com.oddlyclever.kucene.analysis.opennlp.tools.NLPLemmatizerOp
import com.oddlyclever.kucene.analysis.opennlp.tools.NLPPOSTaggerOp
import com.oddlyclever.kucene.analysis.opennlp.tools.NLPSentenceDetectorOp
import com.oddlyclever.kucene.analysis.opennlp.tools.NLPTokenizerOp
import com.oddlyclever.kucene.analysis.opennlp.tools.OpenNLPOpsFactory
import com.oddlyclever.kucene.store.ResourceLoader
import com.oddlyclever.kucene.store.ResourceLoaderAware
import kotlin.jvm.JvmOverloads

/**
 * Buffers tokens belonging to the same sentence (grouped by [SentenceAttribute]) and caches their
 * [AttributeSource] snapshots, matching Apache Lucene's `SentenceAttributeExtractor`.
 */
public class SentenceAttributeExtractor(
    private val input: TokenStream,
    private val sentenceAtt: SentenceAttribute,
) {
    private val sentenceTokenAttrs = ArrayList<AttributeSource>()
    private var prevAttributeSource: AttributeSource? = null
    private var currSentence: Int = 0
    private var hasNextToken: Boolean = true

    /** Consumes tokens until the current sentence completes (or EOF) and returns buffered attributes. */
    public fun extractSentenceAttributes(): List<AttributeSource> {
        sentenceTokenAttrs.clear()
        var hasNext: Boolean
        do {
            hasNextToken = input.incrementToken()
            val currSentenceTmp = sentenceAtt.getSentenceIndex()
            hasNext = currSentence == currSentenceTmp && hasNextToken
            currSentence = currSentenceTmp
            val prev = prevAttributeSource
            if (prev != null) {
                sentenceTokenAttrs.add(prev)
            }
            prevAttributeSource = input.cloneAttributes()
        } while (hasNext)
        return sentenceTokenAttrs
    }

    /** Returns the cached attributes for the most recently extracted sentence. */
    public fun getSentenceAttributes(): List<AttributeSource> = sentenceTokenAttrs

    /** Returns `true` when the upstream [TokenStream] has no remaining tokens. */
    public fun allSentencesProcessed(): Boolean = !hasNextToken

    /** Resets buffered sentence iteration state before consuming a new stream. */
    public fun reset() {
        hasNextToken = true
        sentenceTokenAttrs.clear()
        currSentence = 0
        prevAttributeSource = null
    }
}

/**
 * Pull [Tokenizer] splitting text into sentences via [NLPSentenceDetectorOp] and tokens via
 * [NLPTokenizerOp], populating [CharTermAttribute], [OffsetAttribute], [PositionIncrementAttribute],
 * and [SentenceAttribute], matching `org.apache.lucene.analysis.opennlp.OpenNLPTokenizer`.
 */
public class OpenNLPTokenizer @JvmOverloads constructor(
    factory: AttributeFactory = TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY,
    private val sentenceOp: NLPSentenceDetectorOp,
    private val tokenizerOp: NLPTokenizerOp,
) : Tokenizer(factory) {
    private val termAtt: CharTermAttribute = addAttribute(CharTermAttribute::class)
    private val offsetAtt: OffsetAttribute = addAttribute(OffsetAttribute::class)
    private val posIncAtt: PositionIncrementAttribute = addAttribute(PositionIncrementAttribute::class)
    private val sentenceAtt: SentenceAttribute = addAttribute(SentenceAttribute::class)

    private var sentences: Array<Span> = emptyArray()
    private var sentenceIndex: Int = 0
    private var terms: Array<Span> = emptyArray()
    private var termIndex: Int = 0
    private var sentencesLoaded: Boolean = false

    override fun incrementToken(): Boolean {
        clearAttributes()
        if (!sentencesLoaded) {
            sentencesLoaded = true
            sentences = if (input.isEmpty()) emptyArray() else sentenceOp.splitSentences(input)
            sentenceIndex = 0
            terms = emptyArray()
            termIndex = 0
        }
        while (true) {
            if (termIndex < terms.size) {
                val sentenceStart = sentences[sentenceIndex].start
                val termSpan = terms[termIndex++]
                val startOff = correctOffset(sentenceStart + termSpan.start)
                val endOff = correctOffset(sentenceStart + termSpan.end)
                val chars = input.substring(sentenceStart + termSpan.start, sentenceStart + termSpan.end)
                termAtt.setEmpty().append(chars)
                offsetAtt.setOffset(startOff, endOff)
                posIncAtt.setPositionIncrement(1)
                sentenceAtt.setSentenceIndex(sentenceIndex)
                return true
            }
            if (terms.isNotEmpty() || sentenceIndex > 0) {
                sentenceIndex++
            }
            if (sentenceIndex >= sentences.size) {
                return false
            }
            val sentenceText = sentences[sentenceIndex].getCoveredText(input).toString()
            terms = tokenizerOp.getTerms(sentenceText)
            termIndex = 0
            // Skip sentences containing no tokens
            if (terms.isEmpty()) {
                sentenceIndex++
            }
        }
    }

    override fun reset() {
        super.reset()
        sentences = emptyArray()
        sentenceIndex = 0
        terms = emptyArray()
        termIndex = 0
        sentencesLoaded = false
    }

    override fun end() {
        super.end()
        val finalOffset = correctOffset(input.length)
        offsetAtt.setOffset(finalOffset, finalOffset)
    }

    /** Exposes this tokenizer as a Kucene list-based [Analyzer]. */
    public fun asAnalyzer(): Analyzer = Analyzer { _, text ->
        setReader(text)
        drainToTokens()
    }
}

/**
 * Pull [TokenStream] filter assigning Penn Treebank POS tags to [TypeAttribute] per sentence using
 * [NLPPOSTaggerOp], matching `org.apache.lucene.analysis.opennlp.OpenNLPPOSFilter`.
 */
public class OpenNLPPOSFilter(
    private val input: TokenStream,
    private val posTaggerOp: NLPPOSTaggerOp,
) : TokenStream(input) {
    private val termAtt: CharTermAttribute = addAttribute(CharTermAttribute::class)
    private val typeAtt: TypeAttribute = addAttribute(TypeAttribute::class)
    private val sentenceAtt: SentenceAttribute = addAttribute(SentenceAttribute::class)
    private val extractor = SentenceAttributeExtractor(input, sentenceAtt)

    private var tokenNum: Int = 0

    override fun incrementToken(): Boolean {
        val sentenceTokenAttrs = extractor.getSentenceAttributes()
        if (tokenNum >= sentenceTokenAttrs.size) {
            val noSentencesLeft = extractor.allSentencesProcessed() || nextSentence().isEmpty()
            if (noSentencesLeft) {
                return false
            }
        }
        clearAttributes()
        extractor.getSentenceAttributes()[tokenNum++].copyTo(this)
        return true
    }

    private fun nextSentence(): List<AttributeSource> {
        tokenNum = 0
        val attrs = extractor.extractSentenceAttributes()
        if (attrs.isNotEmpty()) {
            val words = Array(attrs.size) { i ->
                attrs[i].getAttribute<CharTermAttribute>()?.toString() ?: ""
            }
            val tags = posTaggerOp.getPOSTags(words)
            for (i in tags.indices) {
                attrs[i].getAttribute<TypeAttribute>()?.setType(tags[i])
            }
        }
        return attrs
    }

    override fun reset() {
        super.reset()
        input.reset()
        extractor.reset()
        tokenNum = 0
    }

    override fun end() {
        super.end()
        input.end()
    }

    override fun close() {
        input.close()
    }
}

/**
 * Pull [TokenStream] filter assigning chunk tags (`B-NP`, `I-NP`, `B-VP`, `O`) to [TypeAttribute]
 * from upstream POS tags via [NLPChunkerOp], matching `OpenNLPChunkerFilter`.
 */
public class OpenNLPChunkerFilter(
    private val input: TokenStream,
    private val chunkerOp: NLPChunkerOp?,
) : TokenStream(input) {
    private val typeAtt: TypeAttribute = addAttribute(TypeAttribute::class)
    private val sentenceAtt: SentenceAttribute = addAttribute(SentenceAttribute::class)
    private val extractor = SentenceAttributeExtractor(input, sentenceAtt)

    private var tokenNum: Int = 0

    override fun incrementToken(): Boolean {
        val sentenceTokenAttrs = extractor.getSentenceAttributes()
        if (tokenNum >= sentenceTokenAttrs.size) {
            val noSentencesLeft = extractor.allSentencesProcessed() || nextSentence().isEmpty()
            if (noSentencesLeft) {
                return false
            }
        }
        clearAttributes()
        extractor.getSentenceAttributes()[tokenNum++].copyTo(this)
        return true
    }

    private fun nextSentence(): List<AttributeSource> {
        tokenNum = 0
        val attrs = extractor.extractSentenceAttributes()
        if (attrs.isNotEmpty() && chunkerOp != null) {
            val words = Array(attrs.size) { i ->
                attrs[i].getAttribute<CharTermAttribute>()?.toString() ?: ""
            }
            val posTags = Array(attrs.size) { i ->
                attrs[i].getAttribute<TypeAttribute>()?.type() ?: TypeAttribute.DEFAULT_TYPE
            }
            val chunks = chunkerOp.getChunks(words, posTags, null)
            for (i in chunks.indices) {
                attrs[i].getAttribute<TypeAttribute>()?.setType(chunks[i])
            }
        }
        return attrs
    }

    override fun reset() {
        super.reset()
        input.reset()
        extractor.reset()
        tokenNum = 0
    }

    override fun end() {
        super.end()
        input.end()
    }

    override fun close() {
        input.close()
    }
}

/**
 * Pull [TokenStream] filter replacing non-keyword token terms with lemmas from [NLPLemmatizerOp]
 * while preserving upstream POS tags in [TypeAttribute] and honoring [KeywordAttribute], matching
 * `org.apache.lucene.analysis.opennlp.OpenNLPLemmatizerFilter`.
 */
public class OpenNLPLemmatizerFilter(
    private val input: TokenStream,
    private val lemmatizerOp: NLPLemmatizerOp,
) : TokenStream(input) {
    private val termAtt: CharTermAttribute = addAttribute(CharTermAttribute::class)
    private val typeAtt: TypeAttribute = addAttribute(TypeAttribute::class)
    private val keywordAtt: KeywordAttribute = addAttribute(KeywordAttribute::class)
    private val sentenceAtt: SentenceAttribute = addAttribute(SentenceAttribute::class)
    private val extractor = SentenceAttributeExtractor(input, sentenceAtt)

    private var sentenceTokenAttrsIter: Iterator<AttributeSource>? = null
    private var lemmas: Array<String> = emptyArray()
    private var lemmaNum: Int = 0

    override fun incrementToken(): Boolean {
        var iter = sentenceTokenAttrsIter
        if (iter == null || !iter.hasNext()) {
            if (extractor.allSentencesProcessed() || nextSentence().isEmpty()) {
                return false
            }
            iter = sentenceTokenAttrsIter!!
        }
        clearAttributes()
        iter.next().copyTo(this)
        if (!keywordAtt.isKeyword()) {
            termAtt.setEmpty().append(lemmas[lemmaNum++])
        }
        return true
    }

    private fun nextSentence(): List<AttributeSource> {
        lemmaNum = 0
        val attrs = extractor.extractSentenceAttributes()
        val terms = ArrayList<String>(attrs.size)
        val types = ArrayList<String>(attrs.size)
        for (attr in attrs) {
            val isKw = attr.getAttribute<KeywordAttribute>()?.isKeyword() ?: false
            if (!isKw) {
                terms.add(attr.getAttribute<CharTermAttribute>()?.toString() ?: "")
                types.add(attr.getAttribute<TypeAttribute>()?.type() ?: TypeAttribute.DEFAULT_TYPE)
            }
        }
        lemmas = if (terms.isEmpty()) emptyArray() else lemmatizerOp.lemmatize(terms.toTypedArray(), types.toTypedArray())
        sentenceTokenAttrsIter = attrs.iterator()
        return attrs
    }

    override fun reset() {
        super.reset()
        input.reset()
        extractor.reset()
        sentenceTokenAttrsIter = null
        lemmas = emptyArray()
        lemmaNum = 0
    }

    override fun end() {
        super.end()
        input.end()
    }

    override fun close() {
        input.close()
    }
}

/**
 * Pull [TokenStream] filter duplicating non-empty non-keyword tokens with [KeywordAttribute] set on
 * the original token, matching Lucene's `KeywordRepeatFilter` for OpenNLP lemmatization pipelines.
 */
public class KeywordRepeatTokenStreamFilter(
    private val input: TokenStream,
) : TokenStream(input) {
    private val keywordAtt: KeywordAttribute = addAttribute(KeywordAttribute::class)
    private val posIncAtt: PositionIncrementAttribute = addAttribute(PositionIncrementAttribute::class)
    private var state: State? = null

    override fun incrementToken(): Boolean {
        val saved = state
        if (saved != null) {
            restoreState(saved)
            posIncAtt.setPositionIncrement(0)
            keywordAtt.setKeyword(false)
            state = null
            return true
        }
        if (input.incrementToken()) {
            state = captureState()
            keywordAtt.setKeyword(true)
            return true
        }
        return false
    }

    override fun reset() {
        super.reset()
        input.reset()
        state = null
    }

    override fun end() {
        super.end()
        input.end()
    }

    override fun close() {
        input.close()
    }
}

/**
 * Pull [TokenStream] filter dropping duplicate terms stacked at `positionIncrement == 0`, matching
 * Lucene's `RemoveDuplicatesTokenFilter`.
 */
public class RemoveDuplicatesTokenStreamFilter(
    private val input: TokenStream,
) : TokenStream(input) {
    private val termAtt: CharTermAttribute = addAttribute(CharTermAttribute::class)
    private val posIncAtt: PositionIncrementAttribute = addAttribute(PositionIncrementAttribute::class)
    private val seen = HashSet<String>()

    override fun incrementToken(): Boolean {
        while (input.incrementToken()) {
            if (posIncAtt.getPositionIncrement() > 0) {
                seen.clear()
            }
            val term = termAtt.toString()
            if (seen.add(term)) {
                return true
            }
        }
        return false
    }

    override fun reset() {
        super.reset()
        input.reset()
        seen.clear()
    }

    override fun end() {
        super.end()
        input.end()
    }

    override fun close() {
        input.close()
    }
}

/**
 * Pull [TokenStream] filter encoding [TypeAttribute] as UTF-8 bytes into [PayloadAttribute],
 * matching Lucene's `TypeAsPayloadTokenFilter`.
 */
public class TypeAsPayloadTokenStreamFilter(
    private val input: TokenStream,
) : TokenStream(input) {
    private val typeAtt: TypeAttribute = addAttribute(TypeAttribute::class)
    private val payloadAtt: PayloadAttribute = addAttribute(PayloadAttribute::class)

    override fun incrementToken(): Boolean {
        if (!input.incrementToken()) return false
        val t = typeAtt.type()
        payloadAtt.setPayload(if (t.isNotEmpty()) t.encodeToByteArray() else null)
        return true
    }

    override fun reset() {
        super.reset()
        input.reset()
    }

    override fun end() {
        super.end()
        input.end()
    }

    override fun close() {
        input.close()
    }
}

/**
 * Factory for [OpenNLPTokenizer] (`NAME = "openNlp"`), implementing [ResourceLoaderAware] and
 * matching `org.apache.lucene.analysis.opennlp.OpenNLPTokenizerFactory`.
 */
public class OpenNLPTokenizerFactory @JvmOverloads constructor(
    args: Map<String, String> = emptyMap(),
) : TokenizerFactory(args), ResourceLoaderAware {
    /** Configured sentence model resource name (`"sentenceModel"`). */
    public val sentenceModelFile: String = require(SENTENCE_MODEL)

    /** Configured tokenizer model resource name (`"tokenizerModel"`). */
    public val tokenizerModelFile: String = require(TOKENIZER_MODEL)

    init {
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        OpenNLPOpsFactory.getSentenceModel(sentenceModelFile, loader)
        OpenNLPOpsFactory.getTokenizerModel(tokenizerModelFile, loader)
    }

    /** Creates an [OpenNLPTokenizer] configured with [factory]. */
    public fun create(factory: AttributeFactory): OpenNLPTokenizer =
        OpenNLPTokenizer(
            factory = factory,
            sentenceOp = OpenNLPOpsFactory.getSentenceDetector(sentenceModelFile),
            tokenizerOp = OpenNLPOpsFactory.getTokenizer(tokenizerModelFile),
        )

    override fun create(): Analyzer = create(TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY).asAnalyzer()

    public companion object {
        /** SPI factory name matching Lucene's `OpenNLPTokenizerFactory.NAME`. */
        public const val NAME: String = "openNlp"

        /** Configuration parameter naming the sentence detection model resource. */
        public const val SENTENCE_MODEL: String = "sentenceModel"

        /** Configuration parameter naming the statistical tokenizer model resource. */
        public const val TOKENIZER_MODEL: String = "tokenizerModel"
    }
}

/**
 * Factory for [OpenNLPPOSFilter] (`NAME = "openNlppos"`), implementing [ResourceLoaderAware] and
 * matching `org.apache.lucene.analysis.opennlp.OpenNLPPOSFilterFactory`.
 */
public class OpenNLPPOSFilterFactory @JvmOverloads constructor(
    args: Map<String, String> = emptyMap(),
) : TokenFilterFactory(args), ResourceLoaderAware {
    /** Configured POS tagger model resource name (`"posTaggerModel"`). */
    public val posTaggerModelFile: String = require(POS_TAGGER_MODEL)

    init {
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        OpenNLPOpsFactory.getPOSTaggerModel(posTaggerModelFile, loader)
    }

    /** Creates an [OpenNLPPOSFilter] wrapping pull token stream [input]. */
    public fun create(input: TokenStream): OpenNLPPOSFilter =
        OpenNLPPOSFilter(input, OpenNLPOpsFactory.getPOSTagger(posTaggerModelFile))

    override fun create(): TokenFilter = TokenFilter { tokens ->
        val tagger = OpenNLPOpsFactory.getPOSTagger(posTaggerModelFile)
        if (tokens.isEmpty()) return@TokenFilter emptyList()
        tagger.getPOSTags(Array(tokens.size) { i -> tokens[i].term })
        tokens
    }

    public companion object {
        /** SPI factory name matching Lucene's `OpenNLPPOSFilterFactory.NAME`. */
        public const val NAME: String = "openNlppos"

        /** Configuration parameter naming the POS tagger model resource. */
        public const val POS_TAGGER_MODEL: String = "posTaggerModel"
    }
}

/**
 * Factory for [OpenNLPChunkerFilter] (`NAME = "openNlpChunker"`), implementing [ResourceLoaderAware]
 * and matching `org.apache.lucene.analysis.opennlp.OpenNLPChunkerFilterFactory`.
 */
public class OpenNLPChunkerFilterFactory @JvmOverloads constructor(
    args: Map<String, String> = emptyMap(),
) : TokenFilterFactory(args), ResourceLoaderAware {
    /** Optional chunker model resource name (`"chunkerModel"`). */
    public val chunkerModelFile: String? = get(CHUNKER_MODEL)

    init {
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        if (chunkerModelFile != null) {
            OpenNLPOpsFactory.getChunkerModel(chunkerModelFile, loader)
        }
    }

    /** Creates an [OpenNLPChunkerFilter] wrapping pull token stream [input]. */
    public fun create(input: TokenStream): OpenNLPChunkerFilter =
        OpenNLPChunkerFilter(input, chunkerModelFile?.let { OpenNLPOpsFactory.getChunker(it) })

    override fun create(): TokenFilter = TokenFilter { tokens -> tokens }

    public companion object {
        /** SPI factory name matching Lucene's `OpenNLPChunkerFilterFactory.NAME`. */
        public const val NAME: String = "openNlpChunker"

        /** Configuration parameter naming the chunker model resource. */
        public const val CHUNKER_MODEL: String = "chunkerModel"
    }
}

/**
 * Factory for [OpenNLPLemmatizerFilter] (`NAME = "openNlpLemmatizer"`), implementing
 * [ResourceLoaderAware] and matching `OpenNLPLemmatizerFilterFactory`.
 */
public class OpenNLPLemmatizerFilterFactory @JvmOverloads constructor(
    args: Map<String, String> = emptyMap(),
) : TokenFilterFactory(args), ResourceLoaderAware {
    /** Optional lemma dictionary resource name (`"dictionary"`). */
    public val dictionaryFile: String? = get(DICTIONARY)

    /** Optional statistical lemmatizer model resource name (`"lemmatizerModel"`). */
    public val lemmatizerModelFile: String? = get(LEMMATIZER_MODEL)

    init {
        if (dictionaryFile == null && lemmatizerModelFile == null) {
            throw IllegalArgumentException(
                "Configuration Error: missing parameter: at least one of '$DICTIONARY' and '$LEMMATIZER_MODEL' must be provided.",
            )
        }
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        if (dictionaryFile != null) {
            OpenNLPOpsFactory.getLemmatizerDictionary(dictionaryFile, loader)
        }
        if (lemmatizerModelFile != null) {
            OpenNLPOpsFactory.getLemmatizerModel(lemmatizerModelFile, loader)
        }
    }

    /** Creates an [OpenNLPLemmatizerFilter] wrapping pull token stream [input]. */
    public fun create(input: TokenStream): OpenNLPLemmatizerFilter =
        OpenNLPLemmatizerFilter(input, OpenNLPOpsFactory.getLemmatizer(dictionaryFile, lemmatizerModelFile))

    override fun create(): TokenFilter = TokenFilter { tokens ->
        val op = OpenNLPOpsFactory.getLemmatizer(dictionaryFile, lemmatizerModelFile)
        if (tokens.isEmpty()) return@TokenFilter emptyList()
        val words = Array(tokens.size) { i -> tokens[i].term }
        val tags = Array(tokens.size) { "NN" }
        val lemmas = op.lemmatize(words, tags)
        tokens.mapIndexed { i, tok -> tok.copy(term = lemmas[i]) }
    }

    public companion object {
        /** SPI factory name matching Lucene's `OpenNLPLemmatizerFilterFactory.NAME`. */
        public const val NAME: String = "openNlpLemmatizer"

        /** Configuration parameter naming the tab-separated lemma dictionary resource. */
        public const val DICTIONARY: String = "dictionary"

        /** Configuration parameter naming the statistical lemmatizer model resource. */
        public const val LEMMATIZER_MODEL: String = "lemmatizerModel"
    }
}

/**
 * Convenience [Analyzer] assembling a complete pure-Kotlin OpenNLP tokenization, POS tagging,
 * chunking, lemmatization, and payload/keyword pipeline.
 */
public class OpenNLPAnalyzer private constructor(
    private val tokenizerFactory: OpenNLPTokenizerFactory,
    private val posFactory: OpenNLPPOSFilterFactory? = null,
    private val repeatKeywordBeforePos: Boolean = false,
    private val repeatKeywordAfterPos: Boolean = false,
    private val chunkerFactory: OpenNLPChunkerFilterFactory? = null,
    private val lemmatizerFactory: OpenNLPLemmatizerFilterFactory? = null,
    private val removeDuplicates: Boolean = false,
    private val typeAsPayload: Boolean = false,
) : Analyzer {
    /** Builds the configured pull [TokenStream] ready to consume [text] for [fieldName]. */
    public fun tokenStream(fieldName: String, text: String): TokenStream {
        val tokenizer = tokenizerFactory.create(TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY).apply { setReader(text) }
        var stream: TokenStream = tokenizer
        if (repeatKeywordBeforePos) stream = KeywordRepeatTokenStreamFilter(stream)
        posFactory?.let { stream = it.create(stream) }
        if (repeatKeywordAfterPos) stream = KeywordRepeatTokenStreamFilter(stream)
        chunkerFactory?.let { stream = it.create(stream) }
        lemmatizerFactory?.let { stream = it.create(stream) }
        if (removeDuplicates) stream = RemoveDuplicatesTokenStreamFilter(stream)
        if (typeAsPayload) stream = TypeAsPayloadTokenStreamFilter(stream)
        return stream
    }

    override fun tokenize(fieldName: String, text: String): List<Token> =
        tokenStream(fieldName, text).drainToTokens()

    /** Builder for [OpenNLPAnalyzer] pipelines loaded against a [ResourceLoader]. */
    public class Builder(
        private val loader: ResourceLoader,
    ) {
        private var tokenizerFactory: OpenNLPTokenizerFactory? = null
        private var posFactory: OpenNLPPOSFilterFactory? = null
        private var repeatKeywordBeforePos: Boolean = false
        private var repeatKeywordAfterPos: Boolean = false
        private var chunkerFactory: OpenNLPChunkerFilterFactory? = null
        private var lemmatizerFactory: OpenNLPLemmatizerFilterFactory? = null
        private var removeDuplicates: Boolean = false
        private var typeAsPayload: Boolean = false

        /** Configures [OpenNLPTokenizerFactory] using [sentenceModel] and [tokenizerModel]. */
        public fun withTokenizer(sentenceModel: String, tokenizerModel: String): Builder = apply {
            val f = OpenNLPTokenizerFactory(
                mapOf(
                    OpenNLPTokenizerFactory.SENTENCE_MODEL to sentenceModel,
                    OpenNLPTokenizerFactory.TOKENIZER_MODEL to tokenizerModel,
                ),
            )
            f.inform(loader)
            tokenizerFactory = f
        }

        /** Adds [OpenNLPPOSFilterFactory] using [posTaggerModel]. */
        public fun withPOSTagger(posTaggerModel: String): Builder = apply {
            val f = OpenNLPPOSFilterFactory(mapOf(OpenNLPPOSFilterFactory.POS_TAGGER_MODEL to posTaggerModel))
            f.inform(loader)
            posFactory = f
        }

        /** Inserts `KeywordRepeatTokenStreamFilter` at the current pipeline stage (before POS or lemmatizer). */
        public fun withKeywordRepeat(): Builder = apply {
            if (posFactory == null) repeatKeywordBeforePos = true else repeatKeywordAfterPos = true
        }

        /** Adds [OpenNLPChunkerFilterFactory] using [chunkerModel]. */
        public fun withChunker(chunkerModel: String): Builder = apply {
            val f = OpenNLPChunkerFilterFactory(mapOf(OpenNLPChunkerFilterFactory.CHUNKER_MODEL to chunkerModel))
            f.inform(loader)
            chunkerFactory = f
        }

        /** Adds [OpenNLPLemmatizerFilterFactory] using [dictionary] and/or [lemmatizerModel]. */
        public fun withLemmatizer(dictionary: String? = null, lemmatizerModel: String? = null): Builder = apply {
            val args = LinkedHashMap<String, String>()
            if (dictionary != null) args[OpenNLPLemmatizerFilterFactory.DICTIONARY] = dictionary
            if (lemmatizerModel != null) args[OpenNLPLemmatizerFilterFactory.LEMMATIZER_MODEL] = lemmatizerModel
            val f = OpenNLPLemmatizerFilterFactory(args)
            f.inform(loader)
            lemmatizerFactory = f
        }

        /** Inserts `RemoveDuplicatesTokenStreamFilter` after lemmatization. */
        public fun withRemoveDuplicates(): Builder = apply { removeDuplicates = true }

        /** Encodes final [TypeAttribute] strings as UTF-8 [PayloadAttribute] bytes. */
        public fun withTypeAsPayload(): Builder = apply { typeAsPayload = true }

        /** Builds the immutable [OpenNLPAnalyzer]. */
        public fun build(): OpenNLPAnalyzer = OpenNLPAnalyzer(
            tokenizerFactory = requireNotNull(tokenizerFactory) { "Tokenizer must be configured first" },
            posFactory = posFactory,
            repeatKeywordBeforePos = repeatKeywordBeforePos,
            repeatKeywordAfterPos = repeatKeywordAfterPos,
            chunkerFactory = chunkerFactory,
            lemmatizerFactory = lemmatizerFactory,
            removeDuplicates = removeDuplicates,
            typeAsPayload = typeAsPayload,
        )
    }

    public companion object {
        /** Starts building an [OpenNLPAnalyzer] resolving models from [loader]. */
        public fun builder(loader: ResourceLoader): Builder = Builder(loader)
    }
}
