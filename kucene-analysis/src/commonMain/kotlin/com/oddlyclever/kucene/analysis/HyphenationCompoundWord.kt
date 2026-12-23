package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Represents hyphenation break offsets within a word, matching Apache Lucene's `Hyphenation`.
 *
 * The array begins with `0`, lists internal hyphenation points in ascending order, and ends with
 * the normalized word length.
 */
public class Hyphenation(
    private val points: IntArray,
) {
    /** Number of boundary entries in [hyphenationPoints] (`splitPoints + 2`). */
    public val length: Int
        get() = points.size

    /** Returns a copy of the hyphenation boundary offsets (`[0, ..., wordLength]`). */
    public fun getHyphenationPoints(): IntArray = points.copyOf()

    override fun equals(other: Any?): Boolean =
        this === other || (other is Hyphenation && points.contentEquals(other.points))

    override fun hashCode(): Int = points.contentHashCode()

    override fun toString(): String = points.joinToString("-", prefix = "Hyphenation(", postfix = ")")
}

/**
 * Pure-Kotlin Liang/FOP pattern tree used by [HyphenationCompoundWordTokenFilter], matching Apache
 * Lucene's `HyphenationTree`.
 *
 * Supports character classes ([addClass]), hyphenation exceptions ([addException]), pattern/value
 * entries ([addPattern], [addRawPattern]), and `<hyphenation-info>` XML documents ([loadPatternsXml]).
 */
public class HyphenationTree {
    private val classMap = HashMap<Char, Char>()
    private val stoplist = HashMap<String, List<String>>()
    private val patterns = HashMap<String, ByteArray>()
    private val prefixes = HashSet<String>()
    private var maxPatternLength: Int = 0

    /** Registers a character equivalence class where every char in [charGroup] maps to `charGroup[0]`. */
    public fun addClass(charGroup: String) {
        if (charGroup.isEmpty()) return
        val equiv = charGroup[0]
        for (ch in charGroup) {
            classMap[ch] = equiv
        }
    }

    /** Registers a hyphenated exception word whose syllables join to form the normalized word. */
    public fun addException(word: String, parts: List<String>) {
        stoplist[word] = parts
    }

    /** Registers a letter-only [pattern] with interletter digit weights [ivalue] (`'0'..'9'`). */
    public fun addPattern(pattern: String, ivalue: String) {
        if (pattern.isEmpty()) return
        val bytes = ByteArray(ivalue.length) { i ->
            val d = ivalue[i] - '0'
            d.coerceIn(0, 9).toByte()
        }
        patterns[pattern] = bytes
        if (pattern.length > maxPatternLength) {
            maxPatternLength = pattern.length
        }
        for (len in 1..pattern.length) {
            prefixes.add(pattern.substring(0, len))
        }
    }

    /** Parses a raw TeX/FOP pattern such as `"1sch2"` or `".ab3c"` and registers it in this tree. */
    public fun addRawPattern(rawPattern: String) {
        if (rawPattern.isEmpty()) return
        val letters = extractPatternLetters(rawPattern)
        val values = extractInterletterValues(rawPattern)
        if (letters.isNotEmpty()) {
            addPattern(letters, values)
        }
    }

    /**
     * Parses a `<hyphenation-info>` XML document (supporting `<hyphen-char>`, `<classes>`,
     * `<exceptions>`, and `<patterns>` sections) into this tree.
     */
    public fun loadPatternsXml(xml: String) {
        val cleaned = stripXmlCommentsAndProlog(xml)
        var hyphenChar = '-'
        val hyphenAttrMatch = Regex("""<\s*hyphen-char\b[^>]*\bvalue\s*=\s*(['"])(.*?)\1[^>]*>""")
            .find(cleaned)
        if (hyphenAttrMatch != null && hyphenAttrMatch.groupValues[2].isNotEmpty()) {
            hyphenChar = hyphenAttrMatch.groupValues[2][0]
        }

        val classesBody = extractTagContent(cleaned, "classes")
        if (classesBody != null) {
            for (token in splitWhitespaceTokens(classesBody)) {
                addClass(token)
            }
        }

        val exceptionsBody = extractTagContent(cleaned, "exceptions")
        if (exceptionsBody != null) {
            // Normalize inline <hyphen .../> tags inside exception text into the configured hyphenChar.
            val normalizedExceptions = exceptionsBody.replace(
                Regex("""<\s*hyphen\b[^>]*/\s*>"""),
                hyphenChar.toString(),
            )
            for (entry in splitWhitespaceTokens(normalizedExceptions)) {
                val parts = entry.split(hyphenChar).filter { it.isNotEmpty() }
                if (parts.isNotEmpty()) {
                    addException(parts.joinToString(""), parts)
                }
            }
        }

        val patternsBody = extractTagContent(cleaned, "patterns")
        if (patternsBody != null) {
            for (raw in splitWhitespaceTokens(patternsBody)) {
                addRawPattern(raw)
            }
        }
    }

    /** Loads hyphenation patterns from a `<hyphenation-info>` XML document [xml]. */
    public fun loadPatterns(xml: String) {
        loadPatternsXml(xml)
    }

    /**
     * Looks up the stored hyphenation pattern digit weights for [pat], or `""` if not present,
     * matching Apache Lucene's `HyphenationTree.findPattern(String)`.
     */
    public fun findPattern(pat: String): String {
        val bytes = patterns[pat] ?: return ""
        return buildString(bytes.size) {
            for (b in bytes) {
                append(('0'.code + b.toInt()).toChar())
            }
        }
    }

    /** Returns diagnostic statistics describing registered patterns, classes, and exceptions. */
    public fun printStats(): String = buildString {
        appendLine("Value space size = ${patterns.size}")
        appendLine("Number of keys = ${patterns.size}")
        appendLine("Classes = ${classMap.size}")
        appendLine("Exceptions = ${stoplist.size}")
    }

    /**
     * Computes hyphenation points for `w[offset until offset + len]` honoring [remainCharCount]
     * leading and [pushCharCount] trailing minimums, matching Apache Lucene's
     * `HyphenationTree.hyphenate(char[], int, int, int, int)`.
     */
    public fun hyphenate(
        w: CharArray,
        offset: Int,
        len: Int,
        remainCharCount: Int,
        pushCharCount: Int,
    ): Hyphenation? {
        require(offset >= 0 && len >= 0 && offset + len <= w.size) {
            "offset=$offset len=$len out of bounds for size=${w.size}"
        }
        return hyphenate(w.concatToString(offset, offset + len), remainCharCount, pushCharCount)
    }

    /**
     * Computes hyphenation points for [word] honoring [remainCharCount] leading and [pushCharCount]
     * trailing minimums, or returns `null` if no valid hyphenation point exists.
     */
    public fun hyphenate(
        word: String,
        remainCharCount: Int = 1,
        pushCharCount: Int = 1,
    ): Hyphenation? {
        val origLen = word.length
        val normalized = CharArray(origLen + 3)
        var ignoreAtBeginning = 0
        var effLen = origLen
        var bEndOfLetters = false

        for (i in 1..origLen) {
            val ch = word[i - 1]
            val nc = classMap[ch]
            if (nc == null) {
                if (i == 1 + ignoreAtBeginning) {
                    ignoreAtBeginning++
                } else {
                    bEndOfLetters = true
                }
                effLen--
            } else {
                if (!bEndOfLetters) {
                    normalized[i - ignoreAtBeginning] = nc
                } else {
                    return null
                }
            }
        }

        if (effLen < remainCharCount + pushCharCount) {
            return null
        }

        val result = IntArray(effLen + 1)
        var k = 0

        val normWord = normalized.concatToString(1, 1 + effLen)
        val exceptionParts = stoplist[normWord]
        if (exceptionParts != null) {
            var j = 0
            for (part in exceptionParts) {
                j += part.length
                if (j >= remainCharCount && j < effLen - pushCharCount) {
                    result[k++] = j + ignoreAtBeginning
                }
            }
        } else {
            normalized[0] = '.'
            normalized[effLen + 1] = '.'
            val padded = normalized.concatToString(0, effLen + 2)
            val il = ByteArray(effLen + 3)
            for (start in 0..effLen) {
                searchPatterns(padded, start, il)
            }
            for (i in 0 until effLen) {
                if ((il[i + 1].toInt() and 1) == 1 && i >= remainCharCount && i <= effLen - pushCharCount) {
                    result[k++] = i + ignoreAtBeginning
                }
            }
        }

        if (k <= 0) return null
        val res = IntArray(k + 2)
        res[0] = 0
        for (idx in 0 until k) {
            res[idx + 1] = result[idx]
        }
        res[k + 1] = effLen
        return Hyphenation(res)
    }

    private fun searchPatterns(word: String, index: Int, il: ByteArray) {
        val maxEnd = minOf(word.length, index + maxPatternLength)
        for (end in (index + 1)..maxEnd) {
            val sub = word.substring(index, end)
            if (sub !in prefixes) break
            val values = patterns[sub] ?: continue
            var j = index
            for (v in values) {
                if (j < il.size && v > il[j]) {
                    il[j] = v
                }
                j++
            }
        }
    }

    private fun extractPatternLetters(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            if (ch !in '0'..'9') append(ch)
        }
    }

    private fun extractInterletterValues(raw: String): String = buildString(raw.length + 1) {
        val sentinel = raw + "a"
        var i = 0
        while (i < sentinel.length) {
            val c = sentinel[i]
            if (c in '0'..'9') {
                append(c)
                i += 2
            } else {
                append('0')
                i++
            }
        }
    }

    private fun stripXmlCommentsAndProlog(xml: String): String = xml
        .replace(Regex("""<!--[\s\S]*?-->"""), " ")
        .replace(Regex("""<\?[\s\S]*?\?>"""), " ")
        .replace(Regex("""<!DOCTYPE[\s\S]*?>"""), " ")

    private fun extractTagContent(xml: String, tagName: String): String? {
        val match = Regex("""<\s*$tagName\b[^>]*>([\s\S]*?)<\s*/\s*$tagName\s*>""").find(xml)
        return match?.groupValues?.get(1)
    }

    private fun splitWhitespaceTokens(text: String): List<String> =
        text.split(Regex("""\s+""")).filter { it.isNotEmpty() }

    public companion object {
        /** Builds and populates a [HyphenationTree] from `<hyphenation-info>` [xml]. */
        public fun fromXml(xml: String): HyphenationTree = HyphenationTree().apply {
            loadPatternsXml(xml)
        }
    }
}

/**
 * Decomposes compound words using a Liang/FOP [hyphenator] grammar and optional [dictionary],
 * emitting discovered subwords at the same token position as the original compound token, matching
 * Apache Lucene's `HyphenationCompoundWordTokenFilter`.
 */
public class HyphenationCompoundWordTokenFilter(
    public val hyphenator: HyphenationTree,
    public val dictionary: Set<String>? = null,
    public val minWordSize: Int = DEFAULT_MIN_WORD_SIZE,
    public val minSubwordSize: Int = DEFAULT_MIN_SUBWORD_SIZE,
    public val maxSubwordSize: Int = DEFAULT_MAX_SUBWORD_SIZE,
    public val onlyLongestMatch: Boolean = false,
    public val noSubMatches: Boolean = false,
    public val noOverlappingMatches: Boolean = false,
) : TokenFilter {
    private val calcSubMatches: Boolean = !onlyLongestMatch && !noSubMatches && !noOverlappingMatches

    init {
        require(minWordSize >= 0) { "minWordSize cannot be negative" }
        require(minSubwordSize >= 0) { "minSubwordSize cannot be negative" }
        require(maxSubwordSize >= 0) { "maxSubwordSize cannot be negative" }
    }

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        for (tok in tokens) {
            out.add(tok)
            if (tok.term.length >= minWordSize) {
                decompose(tok, out)
            }
        }
        return out
    }

    private fun decompose(tok: Token, out: MutableList<Token>) {
        val term = tok.term
        if (dictionary != null && !calcSubMatches) {
            if (term in dictionary || (term.length > 1 && term.substring(0, term.length - 1) in dictionary)) {
                return
            }
        }

        val hyphens = hyphenator.hyphenate(term, remainCharCount = 1, pushCharCount = 1) ?: return
        val maxSubLen = minOf(maxSubwordSize, term.length - 1)
        val hyp = hyphens.getHyphenationPoints()
        var consumed = -1

        var i = 0
        while (i < hyp.size) {
            if (noOverlappingMatches) {
                i = maxOf(i, consumed)
            }
            val start = hyp[i]
            val until = if (noSubMatches) maxOf(consumed, i) else i
            var j = hyp.size - 1
            while (j > until) {
                val partLength = hyp[j] - start
                if (partLength > maxSubLen) {
                    j--
                    continue
                }
                if (partLength < minSubwordSize) {
                    break
                }

                val sub = term.substring(start, start + partLength)
                if (dictionary == null || sub in dictionary) {
                    out.add(tok.copy(term = sub, positionLength = 1))
                    consumed = j
                    if (!calcSubMatches) break
                } else {
                    val trimmed = term.substring(start, start + partLength - 1)
                    if (trimmed in dictionary) {
                        out.add(tok.copy(term = trimmed, positionLength = 1))
                        consumed = j
                        if (!calcSubMatches) break
                    }
                }
                j--
            }
            i++
        }
    }

    public companion object {
        /** Default minimum input word length (`5`). */
        public const val DEFAULT_MIN_WORD_SIZE: Int = 5

        /** Default minimum subword length (`2`). */
        public const val DEFAULT_MIN_SUBWORD_SIZE: Int = 2

        /** Default maximum subword length (`15`). */
        public const val DEFAULT_MAX_SUBWORD_SIZE: Int = 15

        /** Parses a `<hyphenation-info>` [xml] document into a [HyphenationTree]. */
        public fun getHyphenationTree(xml: String): HyphenationTree = HyphenationTree.fromXml(xml)
    }
}
