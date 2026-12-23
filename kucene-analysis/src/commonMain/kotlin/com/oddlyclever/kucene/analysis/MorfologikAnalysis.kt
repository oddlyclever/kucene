package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Single morphological lemma and morphosyntactic tag entry returned by [MorfologikStemmer],
 * matching Morfologik's `WordData`.
 */
public data class MorfologikWordData(
    /** Normalized base/lemma form. */
    public val stem: String,
    /** Raw morphosyntactic tag string (fields separated by `+` or `|`), or `null` if untagged. */
    public val tag: String? = null,
)

/**
 * Pure Kotlin Multiplatform morphological lookup contract consumed by [MorfologikFilter], matching
 * Morfologik's `IStemmer`.
 */
public fun interface MorfologikStemmer {
    /** Returns all matching [MorfologikWordData] lemmas for surface [word]. */
    public fun lookup(word: CharSequence): List<MorfologikWordData>
}

/**
 * Pure Kotlin Multiplatform in-memory morphological dictionary implementing [MorfologikStemmer].
 */
public class InMemoryMorfologikDictionary private constructor(
    private val table: Map<String, List<MorfologikWordData>>,
) : MorfologikStemmer {
    override fun lookup(word: CharSequence): List<MorfologikWordData> =
        table[word.toString()] ?: emptyList()

    /** Mutable builder for [InMemoryMorfologikDictionary]. */
    public class Builder {
        private val entries = LinkedHashMap<String, MutableList<MorfologikWordData>>()

        /** Maps surface [inflected] form to lemma [stem] and optional morphosyntactic [tag]. */
        public fun add(
            inflected: String,
            stem: String,
            tag: String? = null,
        ): Builder = apply {
            require(inflected.isNotEmpty()) { "Inflected word must not be empty" }
            entries.getOrPut(inflected) { ArrayList(1) }.add(MorfologikWordData(stem, tag))
        }

        /** Builds an immutable [InMemoryMorfologikDictionary]. */
        public fun build(): InMemoryMorfologikDictionary = InMemoryMorfologikDictionary(
            entries.mapValues { (_, list) -> list.toList() },
        )
    }
}

/**
 * Analyzed token annotated with Morfologik morphosyntactic POS [tags] and optional [keyword]
 * marker, matching Apache Lucene's `MorphosyntacticTagsAttribute`.
 */
public data class MorphosyntacticToken(
    public val token: Token,
    public val tags: List<String> = emptyList(),
    public val keyword: Boolean = false,
)

/**
 * Morphological lemmatizer filter transforming inflected words into base forms produced by
 * [stemmer] and attaching split morphosyntactic POS tags (mirroring Lucene's
 * `MorphosyntacticTagsAttribute`), matching Apache Lucene's
 * `org.apache.lucene.analysis.morfologik.MorfologikFilter`.
 */
public class MorfologikFilter(
    private val stemmer: MorfologikStemmer,
) : TokenFilter {
    /**
     * Filters [tokens] preserving keyword-marked entries verbatim, looking up exact then
     * lowercased surface forms, and expanding multiple candidate lemmas at the same token
     * position (`posIncr = 0`).
     */
    public fun filterWithTags(tokens: List<MorphosyntacticToken>): List<MorphosyntacticToken> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<MorphosyntacticToken>(tokens.size)
        for (entry in tokens) {
            val tok = entry.token
            if (entry.keyword) {
                out.add(MorphosyntacticToken(token = tok, tags = emptyList(), keyword = true))
                continue
            }
            var lemmas = stemmer.lookup(tok.term)
            if (lemmas.isEmpty()) {
                lemmas = stemmer.lookup(lowercaseLikeLucene(tok.term))
            }
            if (lemmas.isEmpty()) {
                out.add(MorphosyntacticToken(token = tok, tags = emptyList(), keyword = false))
            } else {
                for (lemma in lemmas) {
                    out.add(
                        MorphosyntacticToken(
                            token = tok.copy(term = lemma.stem),
                            tags = splitTags(lemma.tag),
                            keyword = false,
                        ),
                    )
                }
            }
        }
        return out
    }

    /** Filters [tokens], skipping any entry with `keyword = true` and expanding lemmas in place. */
    public fun filterAttributed(tokens: List<AttributedToken>): List<AttributedToken> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<AttributedToken>(tokens.size)
        for (attr in tokens) {
            if (attr.keyword) {
                out.add(attr)
                continue
            }
            val tok = attr.token
            var lemmas = stemmer.lookup(tok.term)
            if (lemmas.isEmpty()) {
                lemmas = stemmer.lookup(lowercaseLikeLucene(tok.term))
            }
            if (lemmas.isEmpty()) {
                out.add(attr)
            } else {
                for (lemma in lemmas) {
                    out.add(attr.copy(token = tok.copy(term = lemma.stem)))
                }
            }
        }
        return out
    }

    /** Adapts this filter as a keyword-aware [AttributedTokenFilter]. */
    public fun asAttributedFilter(): AttributedTokenFilter = AttributedTokenFilter(::filterAttributed)

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        for (tok in tokens) {
            var lemmas = stemmer.lookup(tok.term)
            if (lemmas.isEmpty()) {
                lemmas = stemmer.lookup(lowercaseLikeLucene(tok.term))
            }
            if (lemmas.isEmpty()) {
                out.add(tok)
            } else {
                for (lemma in lemmas) {
                    out.add(tok.copy(term = lemma.stem))
                }
            }
        }
        return out
    }

    public companion object {
        private val LEMMA_SPLITTER = Regex("\\+|\\|")

        /** Splits a Morfologik tag string on `+` or `|` matching Java's `Pattern.split`. */
        internal fun splitTags(tag: String?): List<String> {
            if (tag == null) return emptyList()
            if (tag.isEmpty()) return listOf("")
            return tag.split(LEMMA_SPLITTER).dropLastWhile { it.isEmpty() }
        }
    }
}

/**
 * [Analyzer] combining [Uax29StandardTokenizer] with [MorfologikFilter], matching Apache Lucene's
 * `org.apache.lucene.analysis.morfologik.MorfologikAnalyzer`.
 */
public class MorfologikAnalyzer(
    private val stemmer: MorfologikStemmer,
) : Analyzer {
    private val standardTokenizer = Uax29StandardTokenizer()
    private val morfologikFilter = MorfologikFilter(stemmer)

    /** Tokenizes and lemmatizes [text], returning [MorphosyntacticToken] entries with POS tags. */
    public fun analyzeWithTags(text: String): List<MorphosyntacticToken> {
        if (text.isEmpty()) return emptyList()
        val raw = standardTokenizer.tokenize("field", text)
        return morfologikFilter.filterWithTags(raw.map { MorphosyntacticToken(it) })
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val raw = standardTokenizer.tokenize(fieldName, text)
        return morfologikFilter.filter(raw)
    }
}

/**
 * Ukrainian analyzer combining Lucene's character normalization map ([NORMALIZER_MAP] normalizing
 * Ukrainian apostrophe variants, combining acute accents `\u0301`, soft hyphens `\u00AD`, and
 * `ґ`/`Ґ` -> `г`/`Г`), [Uax29StandardTokenizer], [LowerCaseFilter], [StopFilter] (default
 * [UkrainianStopWords]), optional stem exclusions, and [MorfologikFilter], matching Apache Lucene's
 * `org.apache.lucene.analysis.uk.UkrainianMorfologikAnalyzer`.
 */
public class UkrainianMorfologikAnalyzer(
    private val stemmer: MorfologikStemmer,
    public val stopWords: Set<String> = UkrainianStopWords,
    public val stemExclusionSet: Set<String> = emptySet(),
) : Analyzer {
    private val charFilter = MappingCharFilter(NORMALIZER_MAP)
    private val standardTokenizer = Uax29StandardTokenizer()
    private val stopFilter = if (stopWords.isNotEmpty()) StopFilter(stopWords) else null
    private val morfologikFilter = MorfologikFilter(stemmer)

    /**
     * Analyzes [text] through Ukrainian normalization, stop-word removal, exclusion marking, and
     * Morfologik lemmatization, returning tokens with morphosyntactic tags and corrected original
     * character offsets.
     */
    public fun analyzeWithTags(text: String): List<MorphosyntacticToken> {
        if (text.isEmpty()) return emptyList()
        val filtered = charFilter.filter(text)
        var tokens = standardTokenizer.tokenize("field", filtered.text)
        tokens = LowerCaseFilter.filter(tokens)
        if (stopFilter != null) {
            tokens = stopFilter.filter(tokens)
        }
        val taggedInputs = tokens.map { tok ->
            MorphosyntacticToken(
                token = tok.copy(
                    startOffset = filtered.correctOffset(tok.startOffset),
                    endOffset = filtered.correctOffset(tok.endOffset),
                ),
                keyword = stemExclusionSet.isNotEmpty() && tok.term in stemExclusionSet,
            )
        }
        return morfologikFilter.filterWithTags(taggedInputs)
    }

    override fun tokenize(fieldName: String, text: String): List<Token> =
        analyzeWithTags(text).map { it.token }

    public companion object {
        /**
         * Ukrainian character normalization table converting apostrophe variants to `'`, stripping
         * `\u0301` and `\u00AD`, and mapping `ґ`/`Ґ` to `г`/`Г`.
         */
        public val NORMALIZER_MAP: NormalizeCharMap = NormalizeCharMap.Builder()
            .add("\u2019", "'")
            .add("\u2018", "'")
            .add("\u02BC", "'")
            .add("`", "'")
            .add("\u00B4", "'")
            .add("\u0301", "")
            .add("\u00AD", "")
            .add("ґ", "г")
            .add("Ґ", "Г")
            .build()

        /** Returns the default Ukrainian stop-word set, matching Lucene's `getDefaultStopwords()`. */
        public fun getDefaultStopwords(): Set<String> = UkrainianStopWords
    }
}

/**
 * Token attribute contract carrying Morfologik morphosyntactic POS tags, matching Apache Lucene's
 * `org.apache.lucene.analysis.morfologik.MorphosyntacticTagsAttribute`.
 */
public interface MorphosyntacticTagsAttribute {
    /** Replaces the tag list for the current token. */
    public fun setTags(tags: List<StringBuilder>?)

    /** Returns the tag list for the current token, or `null` if unset. */
    public fun getTags(): List<StringBuilder>?

    /** Clears all tags on this attribute. */
    public fun clear()
}

/**
 * Default implementation of [MorphosyntacticTagsAttribute], matching Apache Lucene's
 * `org.apache.lucene.analysis.morfologik.MorphosyntacticTagsAttributeImpl`.
 */
public class MorphosyntacticTagsAttributeImpl : MorphosyntacticTagsAttribute {
    private var tags: List<StringBuilder>? = null

    override fun setTags(tags: List<StringBuilder>?) {
        this.tags = tags
    }

    override fun getTags(): List<StringBuilder>? = tags

    override fun clear() {
        tags = null
    }

    /** Deep-copies this attribute's tags into [target]. */
    public fun copyTo(target: MorphosyntacticTagsAttribute) {
        val current = tags
        target.setTags(current?.map { StringBuilder(it.toString()) })
    }

    /** Returns a deep copy of this [MorphosyntacticTagsAttributeImpl]. */
    public fun clone(): MorphosyntacticTagsAttributeImpl =
        MorphosyntacticTagsAttributeImpl().also { copyTo(it) }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MorphosyntacticTagsAttributeImpl) return false
        val a = tags
        val b = other.tags
        if (a == null && b == null) return true
        if (a == null || b == null || a.size != b.size) return false
        for (i in a.indices) {
            if (a[i].toString() != b[i].toString()) return false
        }
        return true
    }

    override fun hashCode(): Int =
        tags?.fold(1) { acc, sb -> 31 * acc + sb.toString().hashCode() } ?: 0
}

/**
 * Factory creating [MorfologikFilter] instances from SPI-style parameters, matching Apache
 * Lucene's `org.apache.lucene.analysis.morfologik.MorfologikFilterFactory`.
 */
public class MorfologikFilterFactory(
    args: Map<String, String> = emptyMap(),
    private val stemmerProvider: ((String?) -> MorfologikStemmer)? = null,
) {
    /** Optional dictionary resource path configured via [DICTIONARY_ATTRIBUTE]. */
    public val resourceName: String?

    private var stemmer: MorfologikStemmer? = null

    init {
        val remaining = args.toMutableMap()
        resourceName = remaining.remove(DICTIONARY_ATTRIBUTE)
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Loads a dictionary using [loader] for [resourceName]. */
    public fun inform(loader: (String?) -> MorfologikStemmer) {
        stemmer = loader(resourceName)
    }

    /** Creates a [MorfologikFilter] using [overrideStemmer], the informed stemmer, or [stemmerProvider]. */
    public fun create(overrideStemmer: MorfologikStemmer? = null): MorfologikFilter {
        val resolved = overrideStemmer
            ?: stemmer
            ?: stemmerProvider?.invoke(resourceName)
            ?: throw IllegalStateException("MorfologikFilterFactory has not been informed with a dictionary stemmer")
        return MorfologikFilter(resolved)
    }

    public companion object {
        /** Factory SPI name (`"morfologik"`). */
        public const val NAME: String = "morfologik"

        /** Parameter name selecting the dictionary resource (`"dictionary"`). */
        public const val DICTIONARY_ATTRIBUTE: String = "dictionary"
    }
}
