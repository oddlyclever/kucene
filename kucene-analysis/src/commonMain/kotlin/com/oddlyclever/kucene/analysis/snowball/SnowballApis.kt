package com.oddlyclever.kucene.analysis.snowball

import com.oddlyclever.kucene.analysis.SnowballFilter
import com.oddlyclever.kucene.analysis.TokenFilter

/** Alias for [com.oddlyclever.kucene.analysis.Among] matching `org.tartarus.snowball.Among`. */
public typealias Among = com.oddlyclever.kucene.analysis.Among

/** Alias for [com.oddlyclever.kucene.analysis.SnowballProgram] matching `org.tartarus.snowball.SnowballProgram`. */
public typealias SnowballProgram = com.oddlyclever.kucene.analysis.SnowballProgram

/**
 * Pure-Kotlin Multiplatform base class for public Snowball stemmers, matching Apache Lucene's
 * `org.tartarus.snowball.SnowballStemmer`.
 */
public abstract class SnowballStemmer internal constructor(
    private val program: SnowballProgram,
) {
    private var currentBuffer: CharArray = CharArray(0)
    private var currentLength: Int = 0

    /** Sets the word buffer to [value]. */
    public fun setCurrent(value: String) {
        val chars = value.toCharArray()
        currentBuffer = chars
        currentLength = chars.size
    }

    /** Sets the word buffer from the first [length] characters of [value]. */
    public fun setCurrent(value: CharArray, length: Int) {
        require(length in 0..value.size) { "length ($length) out of bounds for array of size ${value.size}" }
        currentBuffer = value
        currentLength = length
    }

    /** Returns the current stemmed or unstemmed word as a string. */
    public fun getCurrent(): String = currentBuffer.concatToString(0, currentLength)

    /** Returns the underlying buffer holding the current word. */
    public fun getCurrentBuffer(): CharArray = currentBuffer

    /** Returns the active character count in [getCurrentBuffer]. */
    public fun getCurrentBufferLength(): Int = currentLength

    /**
     * Stems the current buffer in place, returning `true` when stemming executed cleanly.
     */
    public open fun stem(): Boolean {
        val stemmed = program.stemWord(getCurrent())
        val chars = stemmed.toCharArray()
        currentBuffer = chars
        currentLength = chars.size
        return true
    }

    /** Convenience helper stemming [word] and returning the stemmed form. */
    public fun stemWord(word: String): String {
        setCurrent(word)
        stem()
        return getCurrent()
    }

    override fun equals(other: Any?): Boolean =
        other != null && other::class == this::class

    override fun hashCode(): Int = this::class.hashCode()
}

/**
 * Factory creating [SnowballFilter] instances from SPI-style parameters, matching Apache Lucene's
 * `org.apache.lucene.analysis.snowball.SnowballPorterFilterFactory`.
 */
public class SnowballPorterFilterFactory(
    args: Map<String, String> = emptyMap(),
) {
    /** Configured Snowball language name (defaults to `"English"`). */
    public val language: String

    /** Optional set of protected words excluded from stemming. */
    public val protectedWords: Set<String>

    init {
        val remaining = args.toMutableMap()
        language = remaining.remove("language")?.trim()?.takeIf { it.isNotEmpty() } ?: "English"
        val rawProtected = remaining.remove("protected")
        protectedWords = rawProtected
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()
        require(remaining.isEmpty()) { "Unknown parameters: $remaining" }
    }

    /** Creates a [SnowballFilter] configured with [language] and [protectedWords]. */
    public fun create(): TokenFilter = SnowballFilter(name = language, exclusions = protectedWords)

    public companion object {
        /** Factory SPI name (`"snowballPorter"`). */
        public const val NAME: String = "snowballPorter"
    }
}
